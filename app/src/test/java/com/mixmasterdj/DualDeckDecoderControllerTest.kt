package com.mixmasterdj

import org.junit.Assert.*
import org.junit.Test

class DualDeckDecoderControllerTest {
    private class FakeWorker : DeckPlaybackWorker {
        var started = false
        var paused = false
        var stopped = false
        var allowStop = true
        override fun start() { started = true }
        override fun pause() { paused = true }
        override fun resume() { paused = false }
        override fun stopAndJoin(timeoutMs: Long): Boolean {
            if (allowStop) stopped = true
            return allowStop
        }
    }

    @Test fun managesDecksIndependently() {
        val made = mutableMapOf<Int, FakeWorker>()
        val controller = DualDeckDecoderController { deck, _ ->
            FakeWorker().also { made[deck] = it }
        }
        assertTrue(controller.load(0, "a"))
        assertTrue(controller.load(1, "b"))
        assertTrue(controller.isLoaded(0))
        assertTrue(controller.isLoaded(1))
        assertTrue(controller.pause(0))
        assertTrue(made.getValue(0).paused)
        assertFalse(made.getValue(1).paused)
        assertTrue(controller.play(1))
        assertFalse(made.getValue(1).paused)
    }

    @Test fun replacementStopsOldWorkerBeforeStartingNewOne() {
        val workers = mutableListOf<FakeWorker>()
        val controller = DualDeckDecoderController { _, _ ->
            FakeWorker().also { workers += it }
        }
        assertTrue(controller.load(0, "first"))
        assertTrue(controller.load(0, "second"))
        assertEquals(2, workers.size)
        assertTrue(workers[0].stopped)
        assertTrue(workers[1].started)
    }

    @Test fun failedStopPreventsReplacement() {
        val workers = mutableListOf<FakeWorker>()
        val controller = DualDeckDecoderController { _, _ ->
            FakeWorker().also { workers += it }
        }
        assertTrue(controller.load(0, "first"))
        workers[0].allowStop = false
        assertFalse(controller.load(0, "second"))
        assertEquals(1, workers.size)
        assertTrue(controller.isLoaded(0))
    }

    @Test fun stopAllDoesNotClearDeckWhoseWorkerFailedToStop() {
        val workers = mutableListOf<FakeWorker>()
        val controller = DualDeckDecoderController { deck, _ ->
            FakeWorker().also { workers += it; if (deck == 1) it.allowStop = false }
        }
        assertTrue(controller.load(0, "a"))
        assertTrue(controller.load(1, "b"))
        assertFalse(controller.stopAll())
        assertFalse(controller.isLoaded(0))
        assertTrue(controller.isLoaded(1))
    }

    @Test fun playAndPauseReturnFalseWhenNoTrackIsLoaded() {
        val controller = DualDeckDecoderController { _, _ -> FakeWorker() }
        assertFalse(controller.play(0))
        assertFalse(controller.pause(1))
    }
}
