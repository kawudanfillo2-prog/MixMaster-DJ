#include <jni.h>
#include <oboe/Oboe.h>
#include "audio_mixer_dsp.h"

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <memory>
#include <mutex>

namespace {
constexpr int kDecks = 2;
using mixmaster::PcmRing;

class MixMasterAudio final : public oboe::AudioStreamDataCallback,
                             public oboe::AudioStreamErrorCallback {
public:
    MixMasterAudio() {
        for (int deck = 0; deck < kDecks; ++deck) {
            eqLow_[deck].store(1.0f, std::memory_order_relaxed);
            eqMid_[deck].store(1.0f, std::memory_order_relaxed);
            eqHigh_[deck].store(1.0f, std::memory_order_relaxed);
            deckPlaying_[deck].store(false, std::memory_order_relaxed);
            underrunFrames_[deck].store(0, std::memory_order_relaxed);
            consumedFrames_[deck].store(0, std::memory_order_relaxed);
            flushRequested_[deck].store(0, std::memory_order_relaxed);
            flushCompleted_[deck].store(0, std::memory_order_relaxed);
        }
    }

    oboe::Result start() {
        std::lock_guard<std::mutex> lock(streamMutex_);
        if (stream_ && !streamError_.load(std::memory_order_acquire)) return oboe::Result::OK;
        // The previous stream may have closed asynchronously after an audio-route error.
        if (stream_) stream_.reset();
        streamError_.store(false, std::memory_order_release);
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
        result = stream_->requestStart();
        if (result != oboe::Result::OK) {
            stream_->close();
            stream_.reset();
            sampleRate_.store(0, std::memory_order_release);
        }
        return result;
    }

    void stop() {
        std::lock_guard<std::mutex> lock(streamMutex_);
        if (stream_) {
            stream_->requestStop();
            stream_->close();
            stream_.reset();
        }
        sampleRate_.store(0, std::memory_order_release);
        streamError_.store(false, std::memory_order_release);
        for (int deck = 0; deck < kDecks; ++deck) {
            decks_[deck].clear();
            consumedFrames_[deck].store(0, std::memory_order_release);
        }
    }

    bool enqueue(int deck, const float* samples, uint32_t frames) {
        if (deck < 0 || deck >= kDecks || samples == nullptr) return false;
        return decks_[deck].push(samples, frames);
    }

    uint32_t availableFrames(int deck) const {
        if (deck < 0 || deck >= kDecks) return 0;
        return decks_[deck].availableFrames();
    }

    uint64_t consumedFrames(int deck) const {
        if (deck < 0 || deck >= kDecks) return 0;
        return consumedFrames_[deck].load(std::memory_order_acquire);
    }

    uint32_t underrunFrames(int deck) const {
        if (deck < 0 || deck >= kDecks) return 0;
        return underrunFrames_[deck].load(std::memory_order_relaxed);
    }

    void setDeckPlaying(int deck, bool playing) {
        if (deck < 0 || deck >= kDecks) return;
        deckPlaying_[deck].store(playing, std::memory_order_release);
    }

    // Caller must stop and join the deck's producer before requesting a flush.
    // When the stream is live, the callback owns the queue read index and
    // acknowledges the flush before the caller starts a new producer.
    uint32_t requestDeckFlush(int deck) {
        if (deck < 0 || deck >= kDecks) return 0;
        if (sampleRate_.load(std::memory_order_acquire) == 0) {
            decks_[deck].clear();
            consumedFrames_[deck].store(0, std::memory_order_release);
            return 0;
        }
        uint32_t token = flushRequested_[deck].fetch_add(1, std::memory_order_acq_rel) + 1;
        if (token == 0) token = flushRequested_[deck].fetch_add(1, std::memory_order_acq_rel) + 1;
        return token;
    }

    bool isDeckFlushComplete(int deck, uint32_t token) const {
        if (deck < 0 || deck >= kDecks) return false;
        return token == 0 ||
            flushCompleted_[deck].load(std::memory_order_acquire) == token;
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

    int32_t sampleRate() const {
        return sampleRate_.load(std::memory_order_acquire);
    }

    oboe::DataCallbackResult onAudioReady(
        oboe::AudioStream*, void* audioData, int32_t numFrames) override {
        auto* output = static_cast<float*>(audioData);
        const auto frames = static_cast<uint32_t>(std::max(0, numFrames));
        static thread_local std::array<float, 4096 * 2> a{};
        static thread_local std::array<float, 4096 * 2> b{};
        uint32_t offset = 0;
        while (offset < frames) {
            const uint32_t block = std::min<uint32_t>(4096, frames - offset);
            for (int deck = 0; deck < kDecks; ++deck) {
                const uint32_t requested = flushRequested_[deck].load(std::memory_order_acquire);
                const uint32_t completed = flushCompleted_[deck].load(std::memory_order_relaxed);
                if (requested != completed) {
                    decks_[deck].discardQueued();
                    consumedFrames_[deck].store(0, std::memory_order_release);
                    flushCompleted_[deck].store(requested, std::memory_order_release);
                }
            }
            const bool playingA = deckPlaying_[0].load(std::memory_order_acquire);
            const bool playingB = deckPlaying_[1].load(std::memory_order_acquire);
            const uint32_t gotA = playingA ? decks_[0].pop(a.data(), block) : 0;
            const uint32_t gotB = playingB ? decks_[1].pop(b.data(), block) : 0;
            if (gotA > 0) consumedFrames_[0].fetch_add(gotA, std::memory_order_relaxed);
            if (gotB > 0) consumedFrames_[1].fetch_add(gotB, std::memory_order_relaxed);
            if (playingA && gotA < block)
                underrunFrames_[0].fetch_add(block - gotA, std::memory_order_relaxed);
            if (playingB && gotB < block)
                underrunFrames_[1].fetch_add(block - gotB, std::memory_order_relaxed);

            const float sr = static_cast<float>(std::max(sampleRate_.load(std::memory_order_relaxed), 8000));
            const float alphaLow = 1.0f - std::exp(-6.28318530718f * 250.0f / sr);
            const float alphaHigh = 1.0f - std::exp(-6.28318530718f * 2500.0f / sr);
            const std::array<float, 3> eqA{
                eqLow_[0].load(std::memory_order_relaxed),
                eqMid_[0].load(std::memory_order_relaxed),
                eqHigh_[0].load(std::memory_order_relaxed)};
            const std::array<float, 3> eqB{
                eqLow_[1].load(std::memory_order_relaxed),
                eqMid_[1].load(std::memory_order_relaxed),
                eqHigh_[1].load(std::memory_order_relaxed)};

            mixmaster::mixStereoBlock(
                a.data(), gotA, b.data(), gotB, output + offset * 2u, block,
                gainA_.load(std::memory_order_relaxed),
                gainB_.load(std::memory_order_relaxed),
                crossfade_.load(std::memory_order_relaxed),
                eqA, eqB, alphaLow, alphaHigh, eqState_);
            offset += block;
        }
        return oboe::DataCallbackResult::Continue;
    }

    void onErrorBeforeClose(oboe::AudioStream*, oboe::Result) override {}
    void onErrorAfterClose(oboe::AudioStream*, oboe::Result) override {
        // Do not touch the shared_ptr in the real-time/error callback; the next
        // serialized start() call will retire this already-closed stream.
        streamError_.store(true, std::memory_order_release);
        sampleRate_.store(0, std::memory_order_release);
    }

private:
    std::mutex streamMutex_;
    std::shared_ptr<oboe::AudioStream> stream_;
    std::atomic<bool> streamError_{false};
    std::array<PcmRing, kDecks> decks_{};
    std::array<mixmaster::EqDeckState, kDecks> eqState_{};
    std::array<std::atomic<float>, kDecks> eqLow_{};
    std::array<std::atomic<float>, kDecks> eqMid_{};
    std::array<std::atomic<float>, kDecks> eqHigh_{};
    std::array<std::atomic<uint32_t>, kDecks> underrunFrames_{};
    std::array<std::atomic<uint64_t>, kDecks> consumedFrames_{};
    std::array<std::atomic<bool>, kDecks> deckPlaying_{};
    std::array<std::atomic<uint32_t>, kDecks> flushRequested_{};
    std::array<std::atomic<uint32_t>, kDecks> flushCompleted_{};
    std::atomic<float> gainA_{1.0f}, gainB_{1.0f}, crossfade_{0.5f};
    std::atomic<int32_t> sampleRate_{0};
};

MixMasterAudio gEngine;
} // namespace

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
    if (pcm == nullptr || frames <= 0 ||
        frames > static_cast<jint>(mixmaster::kQueueFrames)) return JNI_FALSE;
    const jsize length = env->GetArrayLength(pcm);
    if (length < frames * 2) return JNI_FALSE;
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
Java_com_mixmasterdj_NativeAudioEngine_nativeSetDeckPlaying(JNIEnv*, jobject, jint deck, jboolean playing) {
    gEngine.setDeckPlaying(deck, playing == JNI_TRUE);
}
extern "C" JNIEXPORT jint JNICALL
Java_com_mixmasterdj_NativeAudioEngine_nativeAvailableFrames(JNIEnv*, jobject, jint deck) {
    return static_cast<jint>(gEngine.availableFrames(deck));
}
extern "C" JNIEXPORT jint JNICALL
Java_com_mixmasterdj_NativeAudioEngine_nativeUnderrunFrames(JNIEnv*, jobject, jint deck) {
    return static_cast<jint>(gEngine.underrunFrames(deck));
}
extern "C" JNIEXPORT jint JNICALL
Java_com_mixmasterdj_NativeAudioEngine_nativeRequestDeckFlush(JNIEnv*, jobject, jint deck) {
    return static_cast<jint>(gEngine.requestDeckFlush(deck));
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_mixmasterdj_NativeAudioEngine_nativeIsDeckFlushComplete(JNIEnv*, jobject, jint deck, jint token) {
    return gEngine.isDeckFlushComplete(deck, static_cast<uint32_t>(token)) ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT void JNICALL
Java_com_mixmasterdj_NativeAudioEngine_nativeSetEq(
    JNIEnv*, jobject, jint deck, jfloat low, jfloat mid, jfloat high) {
    gEngine.setEq(deck, low, mid, high);
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_mixmasterdj_NativeAudioEngine_nativeConsumedFrames(JNIEnv*, jobject, jint deck) {
    return static_cast<jlong>(gEngine.consumedFrames(deck));
}
