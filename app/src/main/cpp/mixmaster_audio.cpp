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
        const uint32_t count = std::min(frames, kQueueFrames - std::min(used, kQueueFrames));
        for (uint32_t i = 0; i < count * 2; ++i) {
            data_[((write * 2u) + i) % (kQueueFrames * 2u)] = input[i];
        }
        write_.store(write + count, std::memory_order_release);
        return count == frames;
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
            for (uint32_t i = 0; i < block; ++i) {
                const float leftA = i < gotA ? a[i * 2] : 0.0f;
                const float rightA = i < gotA ? a[i * 2 + 1] : 0.0f;
                const float leftB = i < gotB ? b[i * 2] : 0.0f;
                const float rightB = i < gotB ? b[i * 2 + 1] : 0.0f;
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
    std::shared_ptr<oboe::AudioStream> stream_;
    std::array<PcmRing, kDecks> decks_{};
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
    std::vector<float> copy(static_cast<size_t>(frames) * 2u);
    env->GetFloatArrayRegion(pcm, 0, frames * 2, copy.data());
    if (env->ExceptionCheck()) return JNI_FALSE;
    return gEngine.enqueue(deck, copy.data(), static_cast<uint32_t>(frames)) ? JNI_TRUE : JNI_FALSE;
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
