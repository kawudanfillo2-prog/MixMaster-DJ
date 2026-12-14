#include "audio_mixer_dsp.h"
#include <array>
#include <atomic>
#include <cassert>
#include <cmath>
#include <cstdint>
#include <iostream>
#include <thread>
#include <vector>

using mixmaster::PcmRing;
static bool near(float a, float b, float eps = 1e-5f) { return std::fabs(a - b) <= eps; }

void testAtomicBlockAndCapacity() {
    PcmRing ring;
    std::vector<float> input(mixmaster::kQueueFrames * 2u, 0.25f);
    assert(ring.push(input.data(), mixmaster::kQueueFrames));
    assert(ring.availableFrames() == mixmaster::kQueueFrames);
    const float oneFrame[2] = {0.9f, 0.9f};
    assert(!ring.push(oneFrame, 1));
    std::array<float, 2> output{};
    assert(ring.pop(output.data(), 1) == 1);
    assert(near(output[0], 0.25f) && near(output[1], 0.25f));
    assert(ring.push(oneFrame, 1));
    std::vector<float> rest(mixmaster::kQueueFrames * 2u);
    assert(ring.pop(rest.data(), mixmaster::kQueueFrames) == mixmaster::kQueueFrames);
    assert(near(rest[(mixmaster::kQueueFrames - 1u) * 2u], 0.9f));
    assert(ring.availableFrames() == 0);
}

void testConsumerOwnedDeckQueueFlush() {
    PcmRing ring;
    const float oldFrames[] = {0.1f, -0.1f, 0.2f, -0.2f, 0.3f, -0.3f};
    assert(ring.push(oldFrames, 3));
    assert(ring.availableFrames() == 3);

    // The consumer owns discardQueued(), matching the Oboe callback contract.
    ring.discardQueued();
    assert(ring.availableFrames() == 0);

    const float newFrames[] = {0.7f, -0.7f, 0.8f, -0.8f};
    assert(ring.push(newFrames, 2));
    float output[4]{};
    assert(ring.pop(output, 2) == 2);
    assert(near(output[0], 0.7f) && near(output[1], -0.7f));
    assert(near(output[2], 0.8f) && near(output[3], -0.8f));
}

void testRingWraparoundOrder() {
    PcmRing ring;
    constexpr uint32_t first = 60000, discard = 50000, second = 50000;
    std::vector<float> a(first * 2u), b(second * 2u), out(discard * 2u);
    for (uint32_t i = 0; i < first; ++i) a[i * 2u] = a[i * 2u + 1u] = static_cast<float>(i);
    for (uint32_t i = 0; i < second; ++i) b[i * 2u] = b[i * 2u + 1u] = static_cast<float>(first + i);
    assert(ring.push(a.data(), first));
    assert(ring.pop(out.data(), discard) == discard);
    assert(ring.push(b.data(), second));
    std::vector<float> tail((first - discard + second) * 2u);
    assert(ring.pop(tail.data(), first - discard + second) == first - discard + second);
    for (uint32_t i = 0; i < first - discard + second; ++i) {
        const float expected = static_cast<float>(discard + i);
        assert(near(tail[i * 2u], expected) && near(tail[i * 2u + 1u], expected));
    }
}

void testSpscConcurrentOrder() {
    PcmRing ring;
    constexpr uint32_t totalFrames = 250000;
    std::atomic<bool> producerDone{false}, consumerOk{true};
    std::thread producer([&] {
        std::array<float, 512> block{};
        uint32_t produced = 0;
        while (produced < totalFrames) {
            const uint32_t frames = std::min<uint32_t>(256, totalFrames - produced);
            for (uint32_t i = 0; i < frames; ++i) {
                const float value = static_cast<float>(produced + i);
                block[i * 2u] = value; block[i * 2u + 1u] = -value;
            }
            if (ring.push(block.data(), frames)) produced += frames;
            else std::this_thread::yield();
        }
        producerDone.store(true, std::memory_order_release);
    });
    std::thread consumer([&] {
        std::array<float, 194> block{};
        uint32_t consumed = 0;
        while (consumed < totalFrames) {
            const uint32_t got = ring.pop(block.data(), 97);
            if (got == 0) { std::this_thread::yield(); continue; }
            for (uint32_t i = 0; i < got; ++i) {
                const float expected = static_cast<float>(consumed + i);
                if (!near(block[i * 2u], expected) || !near(block[i * 2u + 1u], -expected))
                    consumerOk.store(false, std::memory_order_relaxed);
            }
            consumed += got;
        }
    });
    producer.join(); consumer.join();
    assert(producerDone.load(std::memory_order_acquire));
    assert(consumerOk.load(std::memory_order_relaxed));
}

void testMixerCrossfaderEndpointsAndNeutralEq() {
    const float a[] = {0.2f, -0.3f, 0.4f, -0.5f};
    const float b[] = {-0.6f, 0.7f, -0.8f, 0.9f};
    float out[4]{};
    std::array<mixmaster::EqDeckState, 2> state{};
    const std::array<float, 3> flat{1.0f, 1.0f, 1.0f};
    mixmaster::mixStereoBlock(a, 2, b, 2, out, 2, 1.0f, 1.0f, 0.0f, flat, flat, 0.02f, 0.1f, state);
    assert(near(out[0], a[0]) && near(out[1], a[1]) && near(out[2], a[2]) && near(out[3], a[3]));
    state = {};
    mixmaster::mixStereoBlock(a, 2, b, 2, out, 2, 1.0f, 1.0f, 1.0f, flat, flat, 0.02f, 0.1f, state);
    assert(near(out[0], b[0]) && near(out[1], b[1]) && near(out[2], b[2]) && near(out[3], b[3]));
}

void testMixerUnderflowSilenceAndClipping() {
    const float loudA[] = {2.0f, -2.0f}, loudB[] = {2.0f, -2.0f};
    float out[4]{};
    std::array<mixmaster::EqDeckState, 2> state{};
    const std::array<float, 3> flat{1.0f, 1.0f, 1.0f};
    mixmaster::mixStereoBlock(loudA, 1, loudB, 0, out, 2, 1.0f, 0.0f, 0.0f, flat, flat, 0.02f, 0.1f, state);
    assert(out[0] <= 1.0f && out[0] >= -1.0f && out[1] <= 1.0f && out[1] >= -1.0f);
    assert(near(out[2], 0.0f) && near(out[3], 0.0f));
}

void testEqNeutralAndBandGains() {
    mixmaster::EqChannelState state{};
    const float neutral = mixmaster::processEqSample(0.75f, 1.0f, 1.0f, 1.0f, 0.2f, 0.3f, state);
    assert(near(neutral, 0.75f));
    state = {};
    const float lowCut = mixmaster::processEqSample(1.0f, 0.0f, 1.0f, 1.0f, 1.0f, 1.0f, state);
    assert(std::isfinite(lowCut) && near(lowCut, 0.0f));
}

int main() {
    testAtomicBlockAndCapacity();
    testRingWraparoundOrder();
    testConsumerOwnedDeckQueueFlush();
    testSpscConcurrentOrder();
    testMixerCrossfaderEndpointsAndNeutralEq();
    testMixerUnderflowSilenceAndClipping();
    testEqNeutralAndBandGains();
    std::cout << "PASS: native PCM queue and mixer DSP regression tests\n";
    return 0;
}
