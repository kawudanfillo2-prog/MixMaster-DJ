package com.mixmasterdj

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PcmConverterTest {
    @Test fun monoPcm16IsDuplicatedToStereo() {
        val input = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(16384).putShort((-16384).toShort()).flip() as ByteBuffer
        val output = PcmConverter.toStereoFloat(
            input, PcmConverter.Encoding.PCM_16_BIT, channelCount = 1
        )
        assertArrayEquals(floatArrayOf(0.5f, 0.5f, -0.5f, -0.5f), output, 1e-6f)
        assertEquals(0, input.position())
    }

    @Test fun stereoPcm16PreservesLeftAndRight() {
        val input = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(8192).putShort((-8192).toShort()).flip() as ByteBuffer
        val output = PcmConverter.toStereoFloat(
            input, PcmConverter.Encoding.PCM_16_BIT, channelCount = 2
        )
        assertArrayEquals(floatArrayOf(0.25f, -0.25f), output, 1e-6f)
    }

    @Test fun floatPcmIsClampedAndHonorsOffset() {
        val input = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0).putFloat(1.25f).putFloat(-1.25f).flip() as ByteBuffer
        val output = PcmConverter.toStereoFloat(
            input, PcmConverter.Encoding.PCM_FLOAT, channelCount = 2,
            offsetBytes = 4, sizeBytes = 8
        )
        assertArrayEquals(floatArrayOf(1f, -1f), output, 1e-6f)
        assertEquals(0, input.position())
    }

    @Test fun rejectsUnsupportedChannelLayouts() {
        val input = ByteBuffer.allocate(8)
        assertThrows(IllegalArgumentException::class.java) {
            PcmConverter.toStereoFloat(input, PcmConverter.Encoding.PCM_16_BIT, 6)
        }
    }

    @Test fun rejectsPartialSampleFrames() {
        val input = ByteBuffer.allocate(3)
        assertThrows(IllegalArgumentException::class.java) {
            PcmConverter.toStereoFloat(input, PcmConverter.Encoding.PCM_16_BIT, 2)
        }
    }
}
