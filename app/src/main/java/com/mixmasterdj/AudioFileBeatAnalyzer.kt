package com.mixmasterdj

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.min

/**
 * Decodes the audio stream of a selected local media URI to mono Float PCM,
 * then passes it to the BEATLOCK beat-grid analyzer.
 *
 * Decoding runs on Dispatchers.IO and is limited to the first 75 seconds so
 * track import remains responsive and memory use is bounded.
 */
object AudioFileBeatAnalyzer {
    private const val MAX_ANALYSIS_SECONDS = 75

    suspend fun analyze(context: Context, uri: Uri): BeatGridAnalyzer.Result? =
        withContext(Dispatchers.IO) {
            decodeAndAnalyze(context, uri)
        }

    private fun decodeAndAnalyze(
        context: Context,
        uri: Uri
    ): BeatGridAnalyzer.Result? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var codecStarted = false

        return try {
            extractor.setDataSource(context, uri, null)
            var audioTrack = -1
            var audioFormat: MediaFormat? = null

            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrack = index
                    audioFormat = format
                    break
                }
            }
            if (audioTrack < 0 || audioFormat == null) return null

            extractor.selectTrack(audioTrack)
            val mime = audioFormat.getString(MediaFormat.KEY_MIME) ?: return null
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(audioFormat, null, null, 0)
            codec.start()
            codecStarted = true

            val bufferInfo = MediaCodec.BufferInfo()
            var outputChannels = audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var outputSampleRate = audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val maxFrames = outputSampleRate * MAX_ANALYSIS_SECONDS
            val monoSamples = FloatArray(maxFrames)
            var sampleCount = 0
            var inputEnded = false
            var outputEnded = false
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            while (!outputEnded && sampleCount < maxFrames) {
                if (!inputEnded) {
                    val inputIndex = codec.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex)
                            ?: throw IllegalStateException("Decoder input buffer unavailable")
                        inputBuffer.clear()
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(
                                inputIndex, 0, 0, 0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputEnded = true
                        } else {
                            val presentationTime = extractor.sampleTime.coerceAtLeast(0L)
                            codec.queueInputBuffer(
                                inputIndex, 0, sampleSize, presentationTime, 0
                            )
                            extractor.advance()
                        }
                    }
                }

                when (val outputIndex = codec.dequeueOutputBuffer(bufferInfo, 10_000)) {
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outputFormat = codec.outputFormat
                        outputChannels = outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        outputSampleRate = outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        pcmEncoding = if (outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        } else {
                            AudioFormat.ENCODING_PCM_16BIT
                        }
                    }
                    MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> Unit
                    else -> if (outputIndex >= 0) {
                        val outputBuffer = codec.getOutputBuffer(outputIndex)
                        if (outputBuffer != null && bufferInfo.size > 0) {
                            outputBuffer.position(bufferInfo.offset)
                            outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            val littleEndian = outputBuffer.slice().order(ByteOrder.LITTLE_ENDIAN)
                            when (pcmEncoding) {
                                AudioFormat.ENCODING_PCM_16BIT -> {
                                    val pcm = littleEndian.asShortBuffer()
                                    val frames = min(
                                        pcm.remaining() / outputChannels.coerceAtLeast(1),
                                        maxFrames - sampleCount
                                    )
                                    repeat(frames) {
                                        var strongestChannel = 0.0
                                        repeat(outputChannels) {
                                            val channelSample = pcm.get().toDouble() / 32768.0
                                            // A simple L+R average can cancel a bass/kick
                                            // when stereo channels are out of phase. For BPM
                                            // analysis, retain the strongest channel sample.
                                            if (abs(channelSample) > abs(strongestChannel)) {
                                                strongestChannel = channelSample
                                            }
                                        }
                                        monoSamples[sampleCount++] = strongestChannel.toFloat()
                                    }
                                }
                                AudioFormat.ENCODING_PCM_FLOAT -> {
                                    val pcm = littleEndian.asFloatBuffer()
                                    val frames = min(
                                        pcm.remaining() / outputChannels.coerceAtLeast(1),
                                        maxFrames - sampleCount
                                    )
                                    repeat(frames) {
                                        var strongestChannel = 0.0
                                        repeat(outputChannels) {
                                            val channelSample = pcm.get().toDouble().coerceIn(-1.0, 1.0)
                                            if (abs(channelSample) > abs(strongestChannel)) {
                                                strongestChannel = channelSample
                                            }
                                        }
                                        monoSamples[sampleCount++] = strongestChannel.toFloat()
                                    }
                                }
                                else -> throw IllegalArgumentException(
                                    "Unsupported decoded PCM encoding: $pcmEncoding"
                                )
                            }
                        }
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputEnded = true
                        }
                        codec.releaseOutputBuffer(outputIndex, false)
                    }
                }
            }

            if (sampleCount == 0 || outputSampleRate <= 0) {
                null
            } else {
                val decoded = monoSamples.copyOf(sampleCount)
                // Analyze multiple separated portions instead of assuming the
                // song intro contains the strongest, most representative beat.
                // A 24-second window is long enough for a stable tempo estimate
                // while keeping the FFT/autocorrelation workload bounded.
                val windowFrames = min(sampleCount, outputSampleRate * 24)
                val lastStart = (sampleCount - windowFrames).coerceAtLeast(0)
                val starts = listOf(0, lastStart / 2, lastStart).distinct()
                val candidates = starts.mapNotNull { start ->
                    val end = start + windowFrames
                    val result = BeatGridAnalyzer.analyze(
                        monoPcm = decoded.copyOfRange(start, end),
                        sampleRate = outputSampleRate
                    ) ?: return@mapNotNull null
                    val offsetSeconds = start.toDouble() / outputSampleRate
                    result.copy(
                        grid = result.grid.copy(
                            firstDownbeatSeconds = result.grid.firstDownbeatSeconds + offsetSeconds
                        )
                    )
                }
                // Prefer tempo estimates that recur in more than one portion;
                // otherwise use the clearest confidence result. This helps avoid
                // one-off intro fills and unusual breakdowns dominating BPM.
                candidates.maxByOrNull { candidate ->
                    val agreement = candidates.count { abs(it.bpm - candidate.bpm) <= 1.5 }
                    candidate.confidence + agreement * 0.045
                }
            }
        } catch (_: Exception) {
            null
        } finally {
            if (codecStarted) runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }
}
