package com.mixmasterdj

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class StreamingStereoResamplerTest {
    @Test fun sameRatePreservesSamplesAcrossChunkBoundaries() {
        val input = floatArrayOf(
            0.0f, 0.1f, 0.2f, 0.3f, 0.4f, 0.5f,
            0.6f, 0.7f, 0.8f, 0.9f
        )
        val resampler = StreamingStereoResampler(48_000, 48_000)
        val output = resampler.process(input.copyOfRange(0, 4)) +
            resampler.process(input.copyOfRange(4, 10)) + resampler.finish()
        assertArrayEquals(input, output, 1e-6f)
    }

    @Test fun converts44100To48000AtExactDurationFrameCount() {
        val input = sineFrames(4_410, 44_100)
        val resampler = StreamingStereoResampler(44_100, 48_000)
        val output = resampler.process(input) + resampler.finish()
        assertEquals(4_800, output.size / 2)
    }

    @Test fun converts48000To44100AtExactDurationFrameCount() {
        val input = sineFrames(4_800, 48_000)
        val resampler = StreamingStereoResampler(48_000, 44_100)
        val output = resampler.process(input) + resampler.finish()
        assertEquals(4_410, output.size / 2)
    }

    @Test fun chunkedAndSingleBlockConversionMatch() {
        val input = sineFrames(2_000, 44_100)
        val single = StreamingStereoResampler(44_100, 48_000).let {
            it.process(input) + it.finish()
        }
        val chunked = StreamingStereoResampler(44_100, 48_000).let { resampler ->
            val pieces = ArrayList<FloatArray>()
            var offsetFrames = 0
            val chunkSizes = intArrayOf(17, 128, 3, 512, 79, 640, 621)
            for (frames in chunkSizes) {
                if (offsetFrames >= 2_000) break
                val end = (offsetFrames + frames).coerceAtMost(2_000)
                pieces += resampler.process(input.copyOfRange(offsetFrames * 2, end * 2))
                offsetFrames = end
            }
            if (offsetFrames < 2_000) {
                pieces += resampler.process(input.copyOfRange(offsetFrames * 2, input.size))
            }
            pieces += resampler.finish()
            pieces.fold(FloatArray(0)) { acc, part -> acc + part }
        }
        assertEquals(single.size, chunked.size)
        for (index in single.indices) assertEquals(single[index], chunked[index], 1e-6f)
    }

    @Test fun preservesStereoChannelsAndClampsInvalidSamples() {
        val resampler = StreamingStereoResampler(48_000, 48_000)
        val input = floatArrayOf(1.5f, -1.5f, Float.NaN, Float.POSITIVE_INFINITY)
        val output = resampler.process(input) + resampler.finish()
        assertArrayEquals(floatArrayOf(1f, -1f, 0f, 0f), output, 1e-6f)
    }

    @Test fun handlesLargeDownsamplingAndSingleFrameInput() {
        val largeStep = StreamingStereoResampler(192_000, 8_000)
        val downsampled = largeStep.process(sineFrames(50, 192_000)) + largeStep.finish()
        assertEquals(3, downsampled.size / 2)

        val single = StreamingStereoResampler(44_100, 48_000)
        val last = floatArrayOf(0.25f, -0.25f)
        val singleFrameOutput = single.process(last) + single.finish()
        assertEquals(2, singleFrameOutput.size / 2)
        assertArrayEquals(floatArrayOf(0.25f, -0.25f, 0.25f, -0.25f), singleFrameOutput, 1e-6f)
    }

    @Test fun rejectsOddSampleCountAndInvalidRates() {
        assertThrows(IllegalArgumentException::class.java) {
            StreamingStereoResampler(44_100, 48_000).process(floatArrayOf(0.1f))
        }
        assertThrows(IllegalArgumentException::class.java) {
            StreamingStereoResampler(7_999, 48_000)
        }
    }

    private fun sineFrames(frameCount: Int, sampleRate: Int): FloatArray {
        val result = FloatArray(frameCount * 2)
        for (frame in 0 until frameCount) {
            val sample = (0.5 * kotlin.math.sin(2.0 * Math.PI * 440.0 * frame / sampleRate)).toFloat()
            result[frame * 2] = sample
            result[frame * 2 + 1] = -sample
        }
        return result
    }
}
