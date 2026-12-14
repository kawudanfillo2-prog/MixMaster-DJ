package com.mixmasterdj

import kotlin.math.floor

/**
 * Streaming linear interpolator for interleaved stereo Float32 PCM.
 *
 * Runs on a decoder/worker thread, never inside the Oboe audio callback.
 * Source position is represented with integer frame counters and the two
 * sample rates, avoiding cumulative floating-point clock drift across chunks.
 *
 * This is a rate converter only. It does not perform pitch-preserving
 * time-stretch; BEATLOCK tempo processing remains a separate DSP stage.
 */
class StreamingStereoResampler(
    val inputSampleRate: Int,
    val outputSampleRate: Int
) {
    private var pending = FloatArray(0)
    private var pendingStartFrame = 0L
    private var totalInputFrames = 0L
    private var outputFramesEmitted = 0L

    init {
        require(inputSampleRate in 8_000..192_000) { "Input sample rate is outside the supported range" }
        require(outputSampleRate in 8_000..192_000) { "Output sample rate is outside the supported range" }
    }

    /**
     * Converts one interleaved L/R block. It may return an empty block while
     * waiting for the next source frame needed for interpolation.
     */
    fun process(input: FloatArray): FloatArray {
        require(input.size % 2 == 0) { "Stereo PCM must contain complete L/R pairs" }
        if (input.isEmpty()) return FloatArray(0)

        val previousTotalFrames = totalInputFrames
        val combinedStartFrame = if (pending.isNotEmpty()) pendingStartFrame else previousTotalFrames
        val combined = FloatArray(pending.size + input.size)
        pending.copyInto(combined)
        input.copyInto(combined, destinationOffset = pending.size)
        totalInputFrames += (input.size / 2).toLong()

        // Emit output timestamps strictly before the last source frame. The
        // final endpoint is handled by finish(), where edge extension is safe.
        val readyOutputFrames = if (totalInputFrames <= 1L) 0L else {
            ceilDiv((totalInputFrames - 1L) * outputSampleRate, inputSampleRate.toLong())
        }
        val count = (readyOutputFrames - outputFramesEmitted).coerceAtLeast(0L)
        require(count <= Int.MAX_VALUE / 2) { "PCM chunk is too large" }
        val output = FloatArray(count.toInt() * 2)

        for (localOutput in 0 until count.toInt()) {
            val outputIndex = outputFramesEmitted + localOutput
            interpolateFrom(
                sourceNumerator = outputIndex * inputSampleRate,
                sourceDenominator = outputSampleRate.toLong(),
                sourceStartFrame = combinedStartFrame,
                source = combined,
                sourceFrameCount = combined.size / 2,
                output = output,
                outputFrame = localOutput,
                allowEdgeExtension = false
            )
        }
        outputFramesEmitted = readyOutputFrames

        // Keep the next output frame's lower interpolation anchor. A large
        // downsampling step may move that anchor beyond the input just seen.
        val nextSourceFrame = (outputFramesEmitted * inputSampleRate) / outputSampleRate
        val dropBefore = nextSourceFrame.coerceAtMost(totalInputFrames)
        val dropFrames = (dropBefore - combinedStartFrame)
            .coerceIn(0L, (combined.size / 2).toLong()).toInt()
        pending = combined.copyOfRange(dropFrames * 2, combined.size)
        pendingStartFrame = combinedStartFrame + dropFrames
        return output
    }

    /**
     * Flushes the exact duration-derived output frame count at end-of-stream.
     * The final source value is held for the last fractional interpolation
     * interval when the next source sample would lie beyond EOS.
     */
    fun finish(): FloatArray {
        if (totalInputFrames == 0L) {
            reset()
            return FloatArray(0)
        }
        val targetOutputFrames = ceilDiv(totalInputFrames * outputSampleRate, inputSampleRate.toLong())
        val count = (targetOutputFrames - outputFramesEmitted).coerceAtLeast(0L)
        require(count <= Int.MAX_VALUE / 2) { "PCM tail is too large" }
        val output = FloatArray(count.toInt() * 2)
        val sourceFrames = pending.size / 2

        for (localOutput in 0 until count.toInt()) {
            val outputIndex = outputFramesEmitted + localOutput
            interpolateFrom(
                sourceNumerator = outputIndex * inputSampleRate,
                sourceDenominator = outputSampleRate.toLong(),
                sourceStartFrame = pendingStartFrame,
                source = pending,
                sourceFrameCount = sourceFrames,
                output = output,
                outputFrame = localOutput,
                allowEdgeExtension = true
            )
        }
        reset()
        return output
    }

    fun reset() {
        pending = FloatArray(0)
        pendingStartFrame = 0L
        totalInputFrames = 0L
        outputFramesEmitted = 0L
    }

    private fun interpolateFrom(
        sourceNumerator: Long,
        sourceDenominator: Long,
        sourceStartFrame: Long,
        source: FloatArray,
        sourceFrameCount: Int,
        output: FloatArray,
        outputFrame: Int,
        allowEdgeExtension: Boolean
    ) {
        require(sourceFrameCount > 0) { "Missing source frames for resampling" }
        val absoluteIndex = sourceNumerator / sourceDenominator
        val remainder = sourceNumerator % sourceDenominator
        val lastAbsoluteIndex = sourceStartFrame + sourceFrameCount - 1L
        val index = if (allowEdgeExtension) absoluteIndex.coerceAtMost(lastAbsoluteIndex) else absoluteIndex
        val localIndex = (index - sourceStartFrame).toInt()
        require(localIndex in 0 until sourceFrameCount) { "Required source frame was discarded too early" }
        val nextLocalIndex = (localIndex + 1).coerceAtMost(sourceFrameCount - 1)
        val fraction = if (allowEdgeExtension && absoluteIndex >= lastAbsoluteIndex) {
            0f
        } else {
            remainder.toDouble().div(sourceDenominator.toDouble()).toFloat()
        }

        val left0 = safeSample(source[localIndex * 2])
        val right0 = safeSample(source[localIndex * 2 + 1])
        val left1 = safeSample(source[nextLocalIndex * 2])
        val right1 = safeSample(source[nextLocalIndex * 2 + 1])
        output[outputFrame * 2] = left0 + (left1 - left0) * fraction
        output[outputFrame * 2 + 1] = right0 + (right1 - right0) * fraction
    }

    private fun ceilDiv(numerator: Long, denominator: Long): Long {
        if (numerator <= 0L) return 0L
        return numerator / denominator + if (numerator % denominator == 0L) 0L else 1L
    }

    private fun safeSample(value: Float): Float =
        if (value.isFinite()) value.coerceIn(-1.0f, 1.0f) else 0.0f
}
