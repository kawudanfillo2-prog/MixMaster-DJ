package com.mixmasterdj

import android.content.Context
import android.net.Uri

/** Immutable source descriptor used by the native deck session. */
data class NativeDeckSource(
    val uri: Uri,
    val startPositionMs: Long = 0L
) {
    init { require(startPositionMs >= 0L) }
}

/**
 * Application-facing owner for the two MediaCodec -> PCM -> Oboe deck paths.
 *
 * load(), seek(), stop() and close() can wait for decoder joins/queue flushes;
 * call them from Dispatchers.IO or another worker dispatcher, never the UI
 * thread. play() and pause() only update deck playback state.
 *
 * This session is the native playback integration boundary. The UI must use
 * this owner instead of ExoPlayer before native playback is considered live.
 */
class NativeDeckPlayback(
    context: Context,
    private val engine: NativeAudioEngine,
    private val onEvent: (deck: Int, event: DeckDecoderEvent) -> Unit = { _, _ -> }
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val sources = arrayOfNulls<NativeDeckSource>(2)
    private val controller = DualDeckDecoderController { deck, source ->
        val track = source as NativeDeckSource
        MediaCodecDeckDecoder(
            context = appContext,
            uri = track.uri,
            deck = deck,
            engine = engine,
            startPositionMs = track.startPositionMs,
            onEvent = { event -> onEvent(deck, event) }
        )
    }

    /** Replaces only the selected deck; the other deck continues uninterrupted. */
    @Synchronized
    fun load(deck: Int, uri: Uri, startPositionMs: Long = 0L, autoplay: Boolean = false): Boolean {
        require(deck in 0..1)
        val source = NativeDeckSource(uri, startPositionMs)
        val loaded = controller.load(deck, source, startImmediately = autoplay)
        if (loaded) sources[deck] = source
        return loaded
    }

    fun play(deck: Int): Boolean = controller.play(deck)
    fun pause(deck: Int): Boolean = controller.pause(deck)

    /** Seeking restarts only this deck's decoder at the requested media position. */
    @Synchronized
    fun seek(deck: Int, positionMs: Long, resumeAfterSeek: Boolean = true): Boolean {
        require(deck in 0..1)
        val source = sources[deck] ?: return false
        return load(deck, source.uri, positionMs, autoplay = resumeAfterSeek)
    }

    fun isLoaded(deck: Int): Boolean = controller.isLoaded(deck)

    /**
     * Position derived from frames actually consumed by Oboe, not frames
     * decoded ahead into the queue. Returns null until the native stream has
     * a valid output sample rate or the deck has no loaded source.
     */
    @Synchronized
    fun positionMs(deck: Int): Long? {
        require(deck in 0..1)
        val source = sources[deck] ?: return null
        val sampleRate = engine.nativeSampleRate()
        if (sampleRate <= 0) return null
        val elapsedMs = engine.consumedFrames(deck) * 1_000L / sampleRate
        return source.startPositionMs + elapsedMs
    }

    @Synchronized
    fun stop(deck: Int, timeoutMs: Long = 2_000L): Boolean {
        require(deck in 0..1)
        val stopped = controller.stop(deck, timeoutMs)
        if (stopped) sources[deck] = null
        return stopped
    }

    @Synchronized
    override fun close() {
        check(controller.stopAll()) { "Timed out stopping native deck decoder workers" }
        engine.nativeStop()
        sources[0] = null
        sources[1] = null
    }
}
