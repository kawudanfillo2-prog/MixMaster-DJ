package com.mixmasterdj

import java.nio.ByteBuffer

/**
 * Worker-side bridge from decoded PCM formats to the native Oboe input format.
 *
 * Input buffers may be reused by MediaCodec after conversion returns, so this
 * class immediately converts the requested byte range into owned Float32 data.
 * The resulting samples are interleaved stereo at [outputSampleRate].
 *
 * This class is intentionally not thread-safe; use one instance per decoder
 * worker/deck and never call it from the Oboe real-time callback.
 */
class DecodedPcmPipeline(
    val inputSampleRate: Int,
    val outputSampleRate: Int,
    val channelCount: Int,
    private val encoding: PcmConverter.Encoding
) {
    private val resampler = StreamingStereoResampler(inputSampleRate, outputSampleRate)
    private var finished = false

    init {
        require(channelCount == 1 || channelCount == 2) {
            "Decoder must provide mono or stereo PCM until a multichannel downmixer is added"
        }
    }

    /**
     * Converts a decoded PCM byte range into zero or more output-rate stereo
     * frames. The input buffer position is never changed.
     */
    fun process(
        input: ByteBuffer,
        offsetBytes: Int = input.position(),
        sizeBytes: Int = input.remaining()
    ): FloatArray {
        check(!finished) { "Decoder PCM pipeline has already been finished" }
        val stereo = PcmConverter.toStereoFloat(
            input = input,
            encoding = encoding,
            channelCount = channelCount,
            offsetBytes = offsetBytes,
            sizeBytes = sizeBytes
        )
        return resampler.process(stereo)
    }

    /**
     * Flushes the remaining source tail once at decoder EOS.
     */
    fun finish(): FloatArray {
        if (finished) return FloatArray(0)
        finished = true
        return resampler.finish()
    }
}
