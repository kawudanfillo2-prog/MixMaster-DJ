package com.mixmasterdj

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DecodedPcmPipelineTest {
    @Test fun convertsMonoPcm16ToOutputRateStereo() {
        val inputFrames = 441
        val source = ByteBuffer.allocate(inputFrames * 2).order(ByteOrder.LITTLE_ENDIAN)
        repeat(inputFrames) { source.putShort(16_384.toShort()) }
        source.flip()

        val pipeline = DecodedPcmPipeline(
            inputSampleRate = 44_100,
            outputSampleRate = 48_000,
            channelCount = 1,
            encoding = PcmConverter.Encoding.PCM_16_BIT
        )
        val output = pipeline.process(source) + pipeline.finish()
        assertEquals(480, output.size / 2)
        for (frame in 0 until output.size / 2) {
            assertEquals(0.5f, output[frame * 2], 1e-5f)
            assertEquals(0.5f, output[frame * 2 + 1], 1e-5f)
        }
        assertEquals(0, source.position())
    }

    @Test fun preservesStereoChannelsAtSameSampleRate() {
        val source = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(8_192).putShort((-8_192).toShort())
            .putShort(16_384).putShort((-16_384).toShort())
        source.flip()
        val pipeline = DecodedPcmPipeline(
            inputSampleRate = 48_000,
            outputSampleRate = 48_000,
            channelCount = 2,
            encoding = PcmConverter.Encoding.PCM_16_BIT
        )
        val output = pipeline.process(source) + pipeline.finish()
        assertArrayEquals(floatArrayOf(0.25f, -0.25f, 0.5f, -0.5f), output, 1e-6f)
    }

    @Test fun supportsFloatDecoderOutputAndByteOffsets() {
        val source = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0).putFloat(0.25f).putFloat(-0.5f)
        source.flip()
        val pipeline = DecodedPcmPipeline(
            inputSampleRate = 48_000,
            outputSampleRate = 48_000,
            channelCount = 2,
            encoding = PcmConverter.Encoding.PCM_FLOAT
        )
        val output = pipeline.process(source, offsetBytes = 4, sizeBytes = 8) + pipeline.finish()
        assertArrayEquals(floatArrayOf(0.25f, -0.5f), output, 1e-6f)
    }

    @Test fun finishIsIdempotentAndProcessAfterFinishFails() {
        val pipeline = DecodedPcmPipeline(
            48_000, 48_000, 1, PcmConverter.Encoding.PCM_16_BIT
        )
        assertEquals(0, pipeline.finish().size)
        assertEquals(0, pipeline.finish().size)
        assertThrows(IllegalStateException::class.java) {
            pipeline.process(ByteBuffer.allocate(2))
        }
    }

    @Test fun rejectsMultichannelUntilDownmixerExists() {
        assertThrows(IllegalArgumentException::class.java) {
            DecodedPcmPipeline(48_000, 48_000, 6, PcmConverter.Encoding.PCM_16_BIT)
        }
    }
}
