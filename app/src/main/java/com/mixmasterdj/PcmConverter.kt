package com.mixmasterdj

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Converts decoder output into the native mixer's interleaved stereo Float32
 * format. This is a pure format conversion stage; sample-rate conversion and
 * pitch-preserving time-stretch are deliberately handled by later DSP stages.
 */
object PcmConverter {
    enum class Encoding { PCM_16_BIT, PCM_FLOAT }

    /**
     * Reads [sizeBytes] beginning at [offsetBytes] without changing the caller's
     * ByteBuffer position. Mono is duplicated to L/R; stereo is preserved.
     * Multichannel input is rejected until an explicit channel-layout downmixer
     * is implemented, rather than silently producing incorrect audio.
     */
    fun toStereoFloat(
        input: ByteBuffer,
        encoding: Encoding,
        channelCount: Int,
        offsetBytes: Int = input.position(),
        sizeBytes: Int = input.remaining()
    ): FloatArray {
        require(channelCount == 1 || channelCount == 2) {
            "Only mono and stereo decoder output is currently supported"
        }
        require(offsetBytes >= 0 && sizeBytes >= 0 &&
            offsetBytes <= input.limit() && sizeBytes <= input.limit() - offsetBytes) {
            "PCM range is outside the input buffer"
        }

        val bytesPerSample = when (encoding) {
            Encoding.PCM_16_BIT -> 2
            Encoding.PCM_FLOAT -> 4
        }
        val bytesPerFrame = bytesPerSample * channelCount
        require(sizeBytes % bytesPerFrame == 0) {
            "PCM byte count must contain complete sample frames"
        }

        val frames = sizeBytes / bytesPerFrame
        val output = FloatArray(frames * 2)
        val source = input.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        source.position(offsetBytes)
        source.limit(offsetBytes + sizeBytes)

        for (frame in 0 until frames) {
            val left: Float
            val right: Float
            when (encoding) {
                Encoding.PCM_16_BIT -> {
                    left = source.getShort().toFloat() / 32768.0f
                    right = if (channelCount == 1) left else source.getShort().toFloat() / 32768.0f
                }
                Encoding.PCM_FLOAT -> {
                    left = source.getFloat().coerceIn(-1.0f, 1.0f)
                    right = if (channelCount == 1) left else source.getFloat().coerceIn(-1.0f, 1.0f)
                }
            }
            output[frame * 2] = left
            output[frame * 2 + 1] = right
        }
        return output
    }
}
