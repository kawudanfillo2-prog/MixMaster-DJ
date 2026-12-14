package com.mixmasterdj

import kotlin.math.ceil
import kotlin.math.floor

/**
 * Streaming linear interpolator for interleaved stereo Float32 PCM.
 *
 * Run this on a decoder/worker thread, never inside the Oboe audio callback.
 * The processor preserves fractional source position across chunks, so chunk
 * boundaries do not reset timing or introduce repeated/skipped samples.
 *
 * This is a rate converter only. It does not perform pitch-preserving
 * time-stretch; BEATLOCK tempo processing remains a separate DSP stage.
 */
class StreamingStereoResampler(
    val inputSampleRate: Int,
    val outputSampleRate: Int
) {
    private val step = inputSampleRate.toDouble() / outputSampleRate.toDouble()
    private var pending = FloatArray(0)
    private var nextSourcePosition = 0.0

    init {
        require(inputSampleRate in 8_000..192_000) { "Input sample rate is outside the supported range" }
        require(outputSampleRate in 8_000..192_000) { "Output sample rate is outside the supported range" }
    }

    /**
     * Converts one interleaved L/R block. The returned block may be empty while
     * the processor waits for the next source frame needed for interpolation.
     */
    fun process(input: FloatArray): FloatArray {
        require(input.size % 2 == 0) { "Stereo PCM must contain complete L/R pairs" }
        if (input.isEmpty()) return FloatArray(0)

        val totalSamples = pending.size + input.size
        val combined = FloatArray(totalSamples)
        pending.copyInto(combined)
        input.copyInto(combined, destinationOffset = pending.size)
        val totalFrames = totalSamples / 2

        val distanceToLastFrame = totalFrames - 1.0 - nextSourcePosition
        val outputFrames = if (distanceToLastFrame > 0.0) {
            ceil(distanceToLastFrame / step).toInt().coerceAtLeast(0)
        } else {
            0
        }
        val output = FloatArray(outputFrames * 2)
        var position = nextSourcePosition

        for (frame in 0 until outputFrames) {
            val sourceIndex = floor(position).toInt()
            val fraction = (position - sourceIndex).toFloat()
            val nextIndex = sourceIndex + 1
            val left0 = safeSample(combined[sourceIndex * 2])
            val right0 = safeSample(combined[sourceIndex * 2 + 1])
            val left1 = safeSample(combined[nextIndex * 2])
            val right1 = safeSample(combined[nextIndex * 2 + 1])
            output[frame * 2] = left0 + (left1 - left0) * fraction
            output[frame * 2 + 1] = right0 + (right1 - right0) * fraction
            position += step
        }

        // Keep the source frame at floor(position) as the next interpolation
        // anchor. For large downsampling ratios position can skip past this
        // block entirely; in that case the next block starts at a positive
        // fractional offset and no stale frames need to be retained.
        val consumedFrames = floor(position).toInt().coerceIn(0, totalFrames)
        val consumedSamples = consumedFrames * 2
        pending = combined.copyOfRange(consumedSamples, combined.size)
        nextSourcePosition = position - consumedFrames
        return output
    }

    /**
     * Flushes the final source endpoint once. Call when the decoder reaches EOS.
     * A source position beyond the final input frame correctly emits no sample.
     */
    fun finish(): FloatArray {
        val frames = pending.size / 2
        if (frames == 0 || nextSourcePosition > frames - 1.0) {
            reset()
            return FloatArray(0)
        }

        val lastPosition = frames - 1.0
        val outputFrames = floor((lastPosition - nextSourcePosition) / step).toInt() + 1
        val output = FloatArray(outputFrames * 2)
        var position = nextSourcePosition
        for (frame in 0 until outputFrames) {
            val index = floor(position).toInt().coerceIn(0, frames - 1)
            val nextIndex = (index + 1).coerceAtMost(frames - 1)
            val fraction = (position - index).toFloat()
            val left0 = safeSample(pending[index * 2])
            val right0 = safeSample(pending[index * 2 + 1])
            val left1 = safeSample(pending[nextIndex * 2])
            val right1 = safeSample(pending[nextIndex * 2 + 1])
            output[frame * 2] = left0 + (left1 - left0) * fraction
            output[frame * 2 + 1] = right0 + (right1 - right0) * fraction
            position += step
        }
        reset()
        return output
    }

    fun reset() {
        pending = FloatArray(0)
        nextSourcePosition = 0.0
    }

    private fun safeSample(value: Float): Float =
        if (value.isFinite()) value.coerceIn(-1.0f, 1.0f) else 0.0f
}
