package com.mixmasterdj

/**
 * Native Oboe shared-clock mixer foundation.
 *
 * PCM input is interleaved stereo Float32 in the device-independent [-1, 1]
 * range. Producers must enqueue from worker threads, never from the Oboe
 * callback. The decoder and time-stretch stage must feed this engine before it
 * replaces the current Media3 audible playback path.
 */
class NativeAudioEngine : NativePcmQueueSink {
    companion object {
        init { System.loadLibrary("mixmaster_audio") }
    }

    external fun nativeStart(): Int
    external fun nativeStop()
    external fun nativeEnqueue(deck: Int, stereoPcm: FloatArray, frames: Int): Boolean
    external fun nativeSetMix(gainA: Float, gainB: Float, crossfade: Float)
    external fun nativeSampleRate(): Int
    external fun nativeAvailableFrames(deck: Int): Int
    external fun nativeUnderrunFrames(deck: Int): Int
    external fun nativeConsumedFrames(deck: Int): Long
    external fun nativeSetEq(deck: Int, low: Float, mid: Float, high: Float)
    external fun nativeSetDeckPlaying(deck: Int, playing: Boolean)
    private external fun nativeRequestDeckFlush(deck: Int): Int
    private external fun nativeIsDeckFlushComplete(deck: Int, token: Int): Boolean

    /** Controls whether queued PCM for this deck should be consumed by the mixer. */
    fun setDeckPlaying(deck: Int, playing: Boolean) {
        require(deck in 0..1) { "Deck must be 0 (A) or 1 (B)" }
        nativeSetDeckPlaying(deck, playing)
    }

    /**
     * Clears one deck after its decoder producer has stopped and joined.
     * When Oboe is active, the audio callback performs the discard and
     * acknowledges it before a replacement producer is allowed to enqueue.
     */
    fun flushDeck(deck: Int, timeoutMs: Long = 1_000L): Boolean {
        require(deck in 0..1) { "Deck must be 0 (A) or 1 (B)" }
        require(timeoutMs >= 0L) { "Timeout must not be negative" }
        setDeckPlaying(deck, false)
        val token = nativeRequestDeckFlush(deck)
        if (token == 0) return true
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (!nativeIsDeckFlushComplete(deck, token)) {
            if (System.nanoTime() >= deadline) return false
            try {
                Thread.sleep(1L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
        return true
    }

    /** Buffered PCM frames available for the decoder's back-pressure loop. */
    override fun queuedFrames(deck: Int): Int {
        require(deck in 0..1) { "Deck must be 0 (A) or 1 (B)" }
        return nativeAvailableFrames(deck)
    }

    /** Frames actually consumed by the Oboe callback since the last deck flush. */
    fun consumedFrames(deck: Int): Long {
        require(deck in 0..1) { "Deck must be 0 (A) or 1 (B)" }
        return nativeConsumedFrames(deck).coerceAtLeast(0L)
    }

    /** Cumulative callback underflow count for diagnostics, in output frames. */
    fun underruns(deck: Int): Int {
        require(deck in 0..1) { "Deck must be 0 (A) or 1 (B)" }
        return nativeUnderrunFrames(deck)
    }

    /** Set each EQ band in dB; values are clamped to a safe +/-12 dB range. */
    fun setDeckEqDb(deck: Int, lowDb: Float, midDb: Float, highDb: Float) {
        require(deck in 0..1) { "Deck must be 0 (A) or 1 (B)" }
        fun linear(db: Float) =
            Math.pow(10.0, db.coerceIn(-12f, 12f).toDouble() / 20.0).toFloat()
        nativeSetEq(deck, linear(lowDb), linear(midDb), linear(highDb))
    }

    override fun enqueueDeckPcm(deck: Int, stereoPcm: FloatArray): Boolean {
        require(deck in 0..1) { "Deck must be 0 (A) or 1 (B)" }
        require(stereoPcm.isNotEmpty() && stereoPcm.size % 2 == 0) {
            "Stereo PCM must contain non-empty L/R sample pairs"
        }
        return nativeEnqueue(deck, stereoPcm, stereoPcm.size / 2)
    }
}
