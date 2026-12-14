package com.mixmasterdj

/**
 * Minimal boundary implemented by the native Oboe engine and by queue fakes
 * in tests. Each deck must have exactly one producer at a time (SPSC contract).
 */
interface NativePcmQueueSink {
    fun queuedFrames(deck: Int): Int
    fun enqueueDeckPcm(deck: Int, stereoPcm: FloatArray): Boolean
}

/**
 * Worker-thread writer that splits decoded PCM into bounded blocks and applies
 * back-pressure when the native ring is full. It never waits in the Oboe
 * callback and never drops a block merely because the ring is temporarily full.
 */
class NativePcmQueueWriter(
    private val sink: NativePcmQueueSink,
    private val deck: Int,
    private val queueCapacityFrames: Int = 65_536,
    private val maxBlockFrames: Int = 2_048,
    private val retryDelayMs: Long = 2L
) {
    init {
        require(deck in 0..1) { "Deck must be 0 (A) or 1 (B)" }
        require(queueCapacityFrames > 0) { "Queue capacity must be positive" }
        require(maxBlockFrames in 1..queueCapacityFrames) { "Block size must fit in the queue" }
        require(retryDelayMs >= 0L) { "Retry delay cannot be negative" }
    }

    /**
     * Writes a complete interleaved stereo PCM block. Returns false only when
     * the caller cancels or the worker is interrupted; rejected queue writes
     * are retried after observing queue depth.
     */
    fun write(stereoPcm: FloatArray, isActive: () -> Boolean = { true }): Boolean {
        require(stereoPcm.size % 2 == 0) { "Stereo PCM must contain complete L/R pairs" }
        var offsetFrames = 0
        val totalFrames = stereoPcm.size / 2

        while (offsetFrames < totalFrames) {
            if (!isActive()) return false
            val frames = minOf(maxBlockFrames, totalFrames - offsetFrames)
            val start = offsetFrames * 2
            val end = start + frames * 2
            val block = stereoPcm.copyOfRange(start, end)
            var accepted = false

            while (isActive()) {
                val queued = sink.queuedFrames(deck).coerceIn(0, queueCapacityFrames)
                val free = queueCapacityFrames - queued
                if (free >= frames && sink.enqueueDeckPcm(deck, block)) {
                    accepted = true
                    break
                }
                try {
                    if (retryDelayMs > 0L) Thread.sleep(retryDelayMs)
                    else Thread.yield()
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return false
                }
            }

            if (!accepted) return false
            offsetFrames += frames
        }
        return true
    }
}
