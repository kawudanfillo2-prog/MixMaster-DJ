#include <jni.h>
#include <oboe/Oboe.h>
#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <memory>
#include <vector>

namespace {
constexpr int kDecks = 2;
constexpr uint32_t kQueueFrames = 1u << 16; // 65,536 stereo frames per deck.

class PcmRing {
public:
    bool push(const float* input, uint32_t frames) {
        const uint32_t write = write_.load(std::memory_order_relaxed);
        const uint32_t read = read_.load(std::memory_order_acquire);
        const uint32_t used = write - read;
        // Enqueue is atomic at the PCM-block level: never accept a partial block,
        // which would truncate a decoded audio chunk and create a discontinuity.
        if (frames > kQueueFrames || used > kQueueFrames ||
            frames > kQueueFrames - used) return false;
        for (uint32_t i = 0; i < frames * 2; ++i) {
            data_[((write * 2u) + i) % (kQueueFrames * 2u)] = input[i];
        }
        write_.store(write + frames, std::memory_order_release);
        return true;
    }

    uint32_t pop(float* output, uint32_t frames) {
        const uint32_t read = read_.load(std::memory_order_relaxed);
        const uint32_t write = write_.load(std::memory_order_acquire);
        const uint32_t count = std::min(frames, write - read);
        for (uint32_t i = 0; i < count * 2; ++i) {
            output[i] = data_[((read * 2u) + i) % (kQueueFrames * 2u)];
        }
        read_.store(read + count, std::memory_order_release);
        return count;
    }

    void clear() {
        read_.store(0, std::memory_order_release);
        write_.store(0, std::memory_order_release);
    }

private:
    alignas(64) std::atomic<uint32_t> read_{0};
    alignas(64) std::atomic<uint32_t> write_{0};
    std::array<float, kQueueFrames * 2u> data_{};
};

class MixMasterAudio final : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
public:
    MixMasterAudio() {
        for (int deck = 0; deck < kDecks; ++deck) {
            eqLow_[deck].store(1.0f, std::memory_order_relaxed);
            eqMid_[deck].store(1.0f, std::memory_order_relaxed);
            eqHigh_[deck].store(1.0f, std::memory_order_relaxed);
        }
    }

    oboe::Result start() {
        if (stream_) return oboe::Result::OK;
        oboe::AudioStreamBuilder builder;
        builder.setDirection(oboe::Direction::Output)
            ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
            ->setSharingMode(oboe::SharingMode::Shared)
            ->setFormat(oboe::AudioFormat::Float)
            ->setChannelCount(oboe::ChannelCount::Stereo)
            ->setDataCallback(this)
            ->setErrorCallback(this);
        auto result = builder.openStream(stream_);
        if (result != oboe::Result::OK || !stream_) return result;
        sampleRate_.store(stream_->getSampleRate(), std::memory_order_release);
        return stream_->requestStart();
    }

    void stop() {
        if (stream_) {
            stream_->requestStop();
            stream_->close();
            stream_.reset();
        }
        sampleRate_.store(0, std::memory_order_release);
        for (auto& deck : decks_) deck.clear();
    }

    bool enqueue(int deck, const float* samples, uint32_t frames) {
        if (deck < 0 || deck >= kDecks || samples == nullptr) return false;
        return decks_[deck].push(samples, frames);
    }

    void setMix(float gainA, float gainB, float crossfade) {
        gainA_.store(std::clamp(gainA, 0.0f, 1.0f), std::memory_order_relaxed);
        gainB_.store(std::clamp(gainB, 0.0f, 1.0f), std::memory_order_relaxed);
        crossfade_.store(std::clamp(crossfade, 0.0f, 1.0f), std::memory_order_relaxed);
    }

    void setEq(int deck, float low, float mid, float high) {
        if (deck < 0 || deck >= kDecks) return;
        eqLow_[deck].store(std::clamp(low, 0.0f, 4.0f), std::memory_order_relaxed);
        eqMid_[deck].store(std::clamp(mid, 0.0f, 4.0f), std::memory_order_relaxed);
        eqHigh_[deck].store(std::clamp(high, 0.0f, 4.0f), std::memory_order_relaxed);
    }

    int32_t sampleRate() const { return sampleRate_.load(std::memory_order_acquire); }

    oboe::DataCallbackResult onAudioReady(
        oboe::AudioStream*, void* audioData, int32_t numFrames) override {
        auto* output = static_cast<float*>(audioData);
        const auto frames = static_cast<uint32_t>(std::max(0, numFrames));
        // Preallocated scratch buffers: no allocation, locks, decoding or I/O in callback.
        static thread_local std::array<float, 4096 * 2> a{};
        static thread_local std::array<float, 4096 * 2> b{};
        uint32_t offset = 0;
        while (offset < frames) {
            const uint32_t block = std::min<uint32_t>(4096, frames - offset);
            const uint32_t gotA = decks_[0].pop(a.data(), block);
            const uint32_t gotB = decks_[1].pop(b.data(), block);
            const float x = crossfade_.load(std::memory_order_relaxed);
            const float ga = gainA_.load(std::memory_order_relaxed) * std::cos(x * 1.57079632679f);
            const float gb = gainB_.load(std::memory_order_relaxed) * std::sin(x * 1.57079632679f);
            const float lowA = eqLow_[0].load(std::memory_order_relaxed);
            const float midA = eqMid_[0].load(std::memory_order_relaxed);
            const float highA = eqHigh_[0].load(std::memory_order_relaxed);
            const float lowB = eqLow_[1].load(std::memory_order_relaxed);
            const float midB = eqMid_[1].load(std::memory_order_relaxed);
            const float highB = eqHigh_[1].load(std::memory_order_relaxed);
            const float sr = static_cast<float>(std::max(sampleRate_.load(std::memory_order_relaxed), 8000));
            const float alphaLow = 1.0f - std::exp(-6.28318530718f * 250.0f / sr);
            const float alphaHigh = 1.0f - std::exp(-6.28318530718f * 2500.0f / sr);
            for (uint32_t i = 0; i < block; ++i) {
                const float rawAL = i < gotA ? a[i * 2] : 0.0f;
                const float rawAR = i < gotA ? a[i * 2 + 1] : 0.0f;
                const float rawBL = i < gotB ? b[i * 2] : 0.0f;
                const float rawBR = i < gotB ? b[i * 2 + 1] : 0.0f;
                const float leftA = applyEq(0, 0, rawAL, lowA, midA, highA, alphaLow, alphaHigh);
                const float rightA = applyEq(0, 1, rawAR, lowA, midA, highA, alphaLow, alphaHigh);
                const float leftB = applyEq(1, 0, rawBL, lowB, midB, highB, alphaLow, alphaHigh);
                const float rightB = applyEq(1, 1, rawBR, lowB, midB, highB, alphaLow, alphaHigh);
                output[(offset + i) * 2] = std::clamp(leftA * ga + leftB * gb, -1.0f, 1.0f);
                output[(offset + i) * 2 + 1] = std::clamp(rightA * ga + rightB * gb, -1.0f, 1.0f);
            }
            offset += block;
        }
        return oboe::DataCallbackResult::Continue;
    }

    void onErrorBeforeClose(oboe::AudioStream*, oboe::Result) override {}

    void onErrorAfterClose(oboe::AudioStream*, oboe::Result) override {
        stream_.reset();
        sampleRate_.store(0, std::memory_order_release);
    }

private:
    float applyEq(int deck, int channel, float input, float lowGain, float midGain,
                  float highGain, float alphaLow, float alphaHigh) {
        auto& state = eqState_[deck][channel];
        state.low += alphaLow * (input - state.low);
        state.high += alphaHigh * (input - state.high);
        const float lowBand = state.low;
        const float midBand = state.high - state.low;
        const float highBand = input - state.high;
        return lowBand * lowGain + midBand * midGain + highBand * highGain;
    }

    struct EqFilterState { float low = 0.0f; float high = 0.0f; };
    std::shared_ptr<oboe::AudioStream> stream_;
    std::array<PcmRing, kDecks> decks_{};
    std::array<std::array<EqFilterState, 2>, kDecks> eqState_{};
    std::array<std::atomic<float>, kDecks> eqLow_{};
    std::array<std::atomic<float>, kDecks> eqMid_{};
    std::array<std::atomic<float>, kDecks> eqHigh_{};
    std::atomic<float> gainA_{1.0f}, gainB_{1.0f}, crossfade_{0.5f};
    std::atomic<int32_t> sampleRate_{0};
};

MixMasterAudio gEngine;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_mixmasterdj_NativeAudioEngine_nativeStart(JNIEnv*, jobject) {
    return static_cast<jint>(gEngine.start());
}

extern "C" JNIEXPORT void JNICALL
Java_com_mixmasterdj_NativeAudioEngine_nativeStop(JNIEnv*, jobject) {
    gEngine.stop();
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_mixmasterdj_NativeAudioEngine_nativeEnqueue(
    JNIEnv* env, jobject, jint deck, jfloatArray pcm, jint frames) {
    if (pcm == nullptr || frames <= 0 || frames > static_cast<jint>(kQueueFrames)) return JNI_FALSE;
    const jsize length = env->GetArrayLength(pcm);
    if (length < frames * 2) return JNI_FALSE;
    // JNI runs on the decoder/producer thread, never on the real-time Oboe
    // callback. Avoid an extra heap allocation/copy buffer for every PCM block.
    jboolean isCopy = JNI_FALSE;
    jfloat* samples = env->GetFloatArrayElements(pcm, &isCopy);
    if (samples == nullptr) return JNI_FALSE;
    const bool accepted = gEngine.enqueue(deck, samples, static_cast<uint32_t>(frames));
    env->ReleaseFloatArrayElements(pcm, samples, JNI_ABORT);
    return accepted ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_mixmasterdj_NativeAudioEngine_nativeSetMix(
    JNIEnv*, jobject, jfloat gainA, jfloat gainB, jfloat crossfade) {
    gEngine.setMix(gainA, gainB, crossfade);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_mixmasterdj_NativeAudioEngine_nativeSampleRate(JNIEnv*, jobject) {
    return gEngine.sampleRate();
}

extern "C" JNIEXPORT void JNICALL
Java_com_mixmasterdj_NativeAudioEngine_nativeSetEq(
    JNIEnv*, jobject, jint deck, jfloat low, jfloat mid, jfloat high) {
    gEngine.setEq(deck, low, mid, high);
}
