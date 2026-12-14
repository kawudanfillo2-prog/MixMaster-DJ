package com.mixmasterdj

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.Closeable
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

internal fun decoderPositionMsToUs(positionMs: Long): Long {
    require(positionMs >= 0L) { "Position must not be negative" }
    return Math.multiplyExact(positionMs, 1_000L)
}

sealed class DeckDecoderEvent {
    data class Ready(val mime: String, val inputSampleRate: Int, val outputSampleRate: Int) : DeckDecoderEvent()
    data class FormatChanged(val sampleRate: Int, val channels: Int, val encoding: String) : DeckDecoderEvent()
    data class Failed(val message: String) : DeckDecoderEvent()
    object Completed : DeckDecoderEvent()
    object Cancelled : DeckDecoderEvent()
}

/**
 * MediaExtractor/MediaCodec audio decoder for one deck.
 *
 * It supports audio files and video containers with an audio track. Decoding,
 * PCM conversion, resampling and queue writes all run on this deck's worker
 * thread. The Oboe callback only consumes the bounded PCM queue.
 *
 * Exactly one decoder worker may produce for each deck (the queue is SPSC).
 * Stop and join the previous worker before creating a replacement; this class
 * flushes that deck's old queued PCM through the callback-owned flush protocol.
 *
 * Event callbacks run on the worker thread. Dispatch to the UI thread before
 * updating Compose state.
 */
class MediaCodecDeckDecoder(
    context: Context,
    private val uri: Uri,
    private val deck: Int,
    private val engine: NativeAudioEngine,
    private val startPositionMs: Long = 0L,
    private val onEvent: (DeckDecoderEvent) -> Unit = {}
) : Closeable, DeckPlaybackWorker {
    private val appContext = context.applicationContext
    private val stopRequested = AtomicBoolean(false)
    @Volatile private var playbackRequested = true
    @Volatile private var worker: Thread? = null
    @Volatile private var startedPlayback = false

    init {
        require(deck in 0..1) { "Deck must be 0 (A) or 1 (B)" }
        require(startPositionMs >= 0L) { "Start position must not be negative" }
    }

    @Synchronized
    override fun start() {
        check(worker == null) { "Decoder worker has already been started" }
        stopRequested.set(false)
        val thread = Thread({ decodeLoop() }, "MixMaster-Deck-${deck}-Decoder")
        thread.isDaemon = true
        worker = thread
        thread.start()
    }

    override fun pause() {
        playbackRequested = false
        engine.setDeckPlaying(deck, false)
    }

    override fun resume() {
        playbackRequested = true
        if (engine.queuedFrames(deck) > 0) {
            engine.setDeckPlaying(deck, true)
            startedPlayback = true
        }
    }

    /**
     * Requests cancellation, waits for the producer to exit, then flushes only
     * this deck. Never call this on the UI thread; it performs a bounded join.
     */
    override fun stopAndJoin(timeoutMs: Long): Boolean {
        require(timeoutMs >= 0L) { "Timeout must not be negative" }
        stopRequested.set(true)
        playbackRequested = false
        engine.setDeckPlaying(deck, false)
        val current = worker ?: return engine.flushDeck(deck)
        current.interrupt()
        try {
            current.join(timeoutMs)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return false
        }
        if (current.isAlive) return false
        synchronized(this) {
            if (worker === current) worker = null
        }
        return engine.flushDeck(deck)
    }

    override fun close() {
        stopAndJoin()
    }

    private fun decodeLoop() {
        var extractor: MediaExtractor? = null
        var codec: MediaCodec? = null
        var outputFormat: MediaFormat? = null
        var pipeline: DecodedPcmPipeline? = null
        var inputEnded = false
        var outputEnded = false

        try {
            check(engine.nativeStart() == 0) { "Unable to start the native Oboe audio output" }
            val nativeSampleRate = engine.nativeSampleRate()
            check(nativeSampleRate in 8_000..192_000) { "Native output sample rate is unavailable" }
            check(engine.flushDeck(deck)) { "Timed out clearing the previous deck audio" }

            extractor = MediaExtractor()
            extractor.setDataSource(appContext, uri, null)
            var audioTrack = -1
            var selectedFormat: MediaFormat? = null
            for (track in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(track)
                val mime = candidate.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrack = track
                    selectedFormat = candidate
                    break
                }
            }
            check(audioTrack >= 0 && selectedFormat != null) {
                "No audio track was found in the selected file"
            }

            val trackFormat = selectedFormat
            val mime = requireNotNull(trackFormat.getString(MediaFormat.KEY_MIME))
            extractor.selectTrack(audioTrack)
            if (startPositionMs > 0L) {
                extractor.seekTo(decoderPositionMsToUs(startPositionMs), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(trackFormat, null, null, 0)
            codec.start()
            emit(DeckDecoderEvent.Ready(mime, trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE), nativeSampleRate))

            val info = MediaCodec.BufferInfo()
            while (!stopRequested.get() && !outputEnded) {
                if (!inputEnded) {
                    val inputIndex = codec.dequeueInputBuffer(10_000L)
                    if (inputIndex >= 0) {
                        val inputBuffer = requireNotNull(codec.getInputBuffer(inputIndex))
                        inputBuffer.clear()
                        val size = extractor.readSampleData(inputBuffer, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(
                                inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputEnded = true
                        } else {
                            val presentationTime = extractor.sampleTime.coerceAtLeast(0L)
                            codec.queueInputBuffer(inputIndex, 0, size, presentationTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outputIndex = codec.dequeueOutputBuffer(info, 10_000L)
                when {
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val nextFormat = codec.outputFormat
                        val oldPipeline = pipeline
                        if (oldPipeline != null) {
                            val tail = oldPipeline.finish()
                            enqueueDecodedPcm(tail)
                        }
                        outputFormat = nextFormat
                        pipeline = createPipeline(nextFormat, nativeSampleRate)
                    }

                    outputIndex >= 0 -> {
                        var converted = FloatArray(0)
                        val isEos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        try {
                            if (info.size > 0) {
                                val decodedBuffer = requireNotNull(codec.getOutputBuffer(outputIndex)) {
                                    "Decoder returned a null output buffer"
                                }
                                val end = Math.addExact(info.offset, info.size)
                                require(info.offset >= 0 && end <= decodedBuffer.limit()) {
                                    "Decoder returned an invalid PCM buffer range"
                                }
                                val view = decodedBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                                view.position(info.offset)
                                view.limit(end)
                                val activePipeline = pipeline ?: createPipeline(
                                    outputFormat ?: trackFormat, nativeSampleRate
                                ).also { pipeline = it }
                                converted = activePipeline.process(
                                    view.slice().order(ByteOrder.LITTLE_ENDIAN),
                                    offsetBytes = 0,
                                    sizeBytes = info.size
                                )
                            }
                        } finally {
                            // Return the MediaCodec buffer before any possible queue back-pressure wait.
                            codec.releaseOutputBuffer(outputIndex, false)
                        }

                        enqueueDecodedPcm(converted)
                        maybeStartPlayback()
                        if (isEos) {
                            enqueueDecodedPcm(pipeline?.finish() ?: FloatArray(0))
                            maybeStartPlayback(force = true)
                            outputEnded = true
                        }
                    }
                }
            }

            if (stopRequested.get()) {
                emit(DeckDecoderEvent.Cancelled)
            } else if (outputEnded) {
                // Let the callback drain the last queued frames before declaring EOS.
                while (!stopRequested.get() && engine.queuedFrames(deck) > 0) {
                    maybeStartPlayback(force = true)
                    Thread.sleep(5L)
                }
                engine.setDeckPlaying(deck, false)
                if (!stopRequested.get()) emit(DeckDecoderEvent.Completed)
            }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            emit(if (stopRequested.get()) DeckDecoderEvent.Cancelled else DeckDecoderEvent.Failed(error.message ?: "Decoder interrupted"))
        } catch (error: Exception) {
            if (stopRequested.get()) emit(DeckDecoderEvent.Cancelled)
            else emit(DeckDecoderEvent.Failed(error.message ?: error.javaClass.simpleName))
        } finally {
            engine.setDeckPlaying(deck, false)
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor?.release() }
            synchronized(this) {
                if (worker === Thread.currentThread()) worker = null
            }
        }
    }

    private fun createPipeline(format: MediaFormat, outputSampleRate: Int): DecodedPcmPipeline {
        val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val encodingValue = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            format.getInteger(MediaFormat.KEY_PCM_ENCODING)
        } else {
            AudioFormat.ENCODING_PCM_16BIT
        }
        val encoding = when (encodingValue) {
            AudioFormat.ENCODING_PCM_FLOAT -> PcmConverter.Encoding.PCM_FLOAT
            AudioFormat.ENCODING_PCM_16BIT -> PcmConverter.Encoding.PCM_16_BIT
            else -> throw IllegalArgumentException("Unsupported decoded PCM encoding: $encodingValue")
        }
        emit(DeckDecoderEvent.FormatChanged(sampleRate, channels, encoding.name))
        return DecodedPcmPipeline(sampleRate, outputSampleRate, channels, encoding)
    }

    private fun enqueueDecodedPcm(pcm: FloatArray) {
        if (pcm.isEmpty()) return
        val accepted = NativePcmQueueWriter(engine, deck).write(pcm) { !stopRequested.get() }
        if (!accepted && !stopRequested.get()) {
            throw IllegalStateException("Native PCM queue write was cancelled unexpectedly")
        }
    }

    private fun maybeStartPlayback(force: Boolean = false) {
        if (!playbackRequested || stopRequested.get()) {
            engine.setDeckPlaying(deck, false)
            return
        }
        val buffered = engine.queuedFrames(deck)
        if (force && buffered > 0 || buffered >= kPreRollFrames) {
            engine.setDeckPlaying(deck, true)
            startedPlayback = true
        }
    }

    private fun emit(event: DeckDecoderEvent) {
        runCatching { onEvent(event) }
    }

    private companion object {
        const val kPreRollFrames = 4_096
    }
}
