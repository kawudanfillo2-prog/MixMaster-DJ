package com.mixmasterdj

/**
 * Narrow lifecycle contract shared by a deck's compressed-media worker.
 * Implementations must keep decoding and queue writes off the UI/audio threads.
 */
interface DeckPlaybackWorker {
    fun start()
    fun pause()
    fun resume()
    fun stopAndJoin(timeoutMs: Long = 2_000L): Boolean
}

/**
 * Owns exactly one decoder worker per deck and makes replacement ordering
 * explicit: old producer stops and joins before a new producer is started.
 *
 * Call load/play/pause/stop from a background dispatcher. In particular,
 * load() may wait for a decoder thread and the native callback's queue-flush
 * acknowledgement; it must never run on the Compose main thread.
 */
class DualDeckDecoderController(
    private val workerFactory: (deck: Int, source: Any) -> DeckPlaybackWorker
) {
    private val workers = arrayOfNulls<DeckPlaybackWorker>(2)

    @Synchronized
    fun load(deck: Int, source: Any, startImmediately: Boolean = false): Boolean {
        require(deck in 0..1) { "Deck must be 0 (A) or 1 (B)" }
        val previous = workers[deck]
        if (previous != null && !previous.stopAndJoin()) return false
        workers[deck] = null

        val next = workerFactory(deck, source)
        return try {
            // Arm pause before starting the decoder thread so it cannot briefly
            // become audible while a newly loaded deck is still in PREPARED state.
            if (!startImmediately) next.pause()
            next.start()
            workers[deck] = next
            true
        } catch (error: Exception) {
            runCatching { next.stopAndJoin() }
            false
        }
    }

    @Synchronized
    fun play(deck: Int): Boolean {
        require(deck in 0..1)
        val worker = workers[deck] ?: return false
        worker.resume()
        return true
    }

    @Synchronized
    fun pause(deck: Int): Boolean {
        require(deck in 0..1)
        val worker = workers[deck] ?: return false
        worker.pause()
        return true
    }

    @Synchronized
    fun stop(deck: Int, timeoutMs: Long = 2_000L): Boolean {
        require(deck in 0..1)
        val worker = workers[deck] ?: return true
        if (!worker.stopAndJoin(timeoutMs)) return false
        workers[deck] = null
        return true
    }

    @Synchronized
    fun stopAll(timeoutMs: Long = 2_000L): Boolean {
        var success = true
        for (deck in 0..1) {
            val worker = workers[deck] ?: continue
            if (worker.stopAndJoin(timeoutMs)) workers[deck] = null
            else success = false
        }
        return success
    }

    @Synchronized
    fun isLoaded(deck: Int): Boolean {
        require(deck in 0..1)
        return workers[deck] != null
    }
}
