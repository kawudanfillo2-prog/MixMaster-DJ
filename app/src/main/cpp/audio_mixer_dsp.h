#pragma once
#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <cstdint>

namespace mixmaster {
constexpr uint32_t kQueueFrames = 1u << 16;

// Single-producer/single-consumer stereo Float32 ring. A producer publishes
// an entire block or rejects it; the callback never observes a partial block.
class PcmRing {
public:
    bool push(const float* input, uint32_t frames) noexcept {
        if (input == nullptr || frames == 0 || frames > kQueueFrames) return false;
        const uint32_t write = write_.load(std::memory_order_relaxed);
        const uint32_t read = read_.load(std::memory_order_acquire);
        const uint32_t used = write - read;
        if (used > kQueueFrames || frames > kQueueFrames - used) return false;
        for (uint32_t i = 0; i < frames * 2u; ++i)
            data_[((write * 2u) + i) % (kQueueFrames * 2u)] = input[i];
        write_.store(write + frames, std::memory_order_release);
        return true;
    }

    uint32_t pop(float* output, uint32_t frames) noexcept {
        if (output == nullptr || frames == 0) return 0;
        const uint32_t read = read_.load(std::memory_order_relaxed);
        const uint32_t write = write_.load(std::memory_order_acquire);
        const uint32_t count = std::min(frames, write - read);
        for (uint32_t i = 0; i < count * 2u; ++i)
            output[i] = data_[((read * 2u) + i) % (kQueueFrames * 2u)];
        read_.store(read + count, std::memory_order_release);
        return count;
    }

    uint32_t availableFrames() const noexcept {
        const uint32_t write = write_.load(std::memory_order_acquire);
        const uint32_t read = read_.load(std::memory_order_acquire);
        return std::min(write - read, kQueueFrames);
    }

    // Call only from the consumer (audio callback) after the producer has
    // stopped. This preserves monotonic counters and discards only queued frames.
    void discardQueued() noexcept {
        const uint32_t write = write_.load(std::memory_order_acquire);
        read_.store(write, std::memory_order_release);
    }

    // Call only after the Oboe stream has stopped and the producer is quiescent.
    void clear() noexcept {
        read_.store(0, std::memory_order_release);
        write_.store(0, std::memory_order_release);
    }

private:
    alignas(64) std::atomic<uint32_t> read_{0};
    alignas(64) std::atomic<uint32_t> write_{0};
    std::array<float, kQueueFrames * 2u> data_{};
};

struct EqChannelState { float low = 0.0f; float upper = 0.0f; };
struct EqDeckState { std::array<EqChannelState, 2> channel{}; };

inline float processEqSample(float input, float lowGain, float midGain,
                             float highGain, float alphaLow, float alphaHigh,
                             EqChannelState& state) noexcept {
    state.low += alphaLow * (input - state.low);
    state.upper += alphaHigh * (input - state.upper);
    const float lowBand = state.low;
    const float midBand = state.upper - state.low;
    const float highBand = input - state.upper;
    return lowBand * lowGain + midBand * midGain + highBand * highGain;
}

// Allocation-free stereo block mixer shared by Oboe and host regression tests.
// Missing queue frames are represented as silence.
inline void mixStereoBlock(
    const float* deckA, uint32_t availableA,
    const float* deckB, uint32_t availableB,
    float* output, uint32_t frames,
    float gainA, float gainB, float crossfade,
    const std::array<float, 3>& eqA,
    const std::array<float, 3>& eqB,
    float alphaLow, float alphaHigh,
    std::array<EqDeckState, 2>& state) noexcept {
    if (output == nullptr) return;
    const float x = std::clamp(crossfade, 0.0f, 1.0f);
    const float outA = std::clamp(gainA, 0.0f, 1.0f) * std::cos(x * 1.57079632679f);
    const float outB = std::clamp(gainB, 0.0f, 1.0f) * std::sin(x * 1.57079632679f);
    for (uint32_t i = 0; i < frames; ++i) {
        const bool hasA = i < availableA && deckA != nullptr;
        const bool hasB = i < availableB && deckB != nullptr;
        const float rawAL = hasA ? deckA[i * 2u] : 0.0f;
        const float rawAR = hasA ? deckA[i * 2u + 1u] : 0.0f;
        const float rawBL = hasB ? deckB[i * 2u] : 0.0f;
        const float rawBR = hasB ? deckB[i * 2u + 1u] : 0.0f;
        const float leftA = processEqSample(rawAL, eqA[0], eqA[1], eqA[2], alphaLow, alphaHigh, state[0].channel[0]);
        const float rightA = processEqSample(rawAR, eqA[0], eqA[1], eqA[2], alphaLow, alphaHigh, state[0].channel[1]);
        const float leftB = processEqSample(rawBL, eqB[0], eqB[1], eqB[2], alphaLow, alphaHigh, state[1].channel[0]);
        const float rightB = processEqSample(rawBR, eqB[0], eqB[1], eqB[2], alphaLow, alphaHigh, state[1].channel[1]);
        output[i * 2u] = std::clamp(leftA * outA + leftB * outB, -1.0f, 1.0f);
        output[i * 2u + 1u] = std::clamp(rightA * outA + rightB * outB, -1.0f, 1.0f);
    }
}
} // namespace mixmaster
