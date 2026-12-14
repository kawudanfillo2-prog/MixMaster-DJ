package com.mixmasterdj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DualDeckDecoderControllerStartOrderTest {
    private class OrderedWorker(
        private val events: MutableList<String>,
        private val deck: Int
    ) : DeckPlaybackWorker {
        private var paused = false
        override fun pause() {
            paused = true
            events += "pause:$deck"
        }
        override fun start() {
            events += "start:$deck:paused=$paused"
        }
        override fun resume() {
            paused = false
            events += "resume:$deck"
        }
        override fun stopAndJoin(timeoutMs: Long): Boolean {
            events += "stop:$deck"
            return true
        }
    }

    @Test fun newlyLoadedDeckIsPausedBeforeDecoderThreadStarts() {
        val events = mutableListOf<String>()
        val controller = DualDeckDecoderController { deck, _ -> OrderedWorker(events, deck) }

        assertTrue(controller.load(0, "track-a", startImmediately = false))
        assertEquals(listOf("pause:0", "start:0:paused=true"), events)
    }

    @Test fun autoplayDeckStartsWithoutPrePause() {
        val events = mutableListOf<String>()
        val controller = DualDeckDecoderController { deck, _ -> OrderedWorker(events, deck) }

        assertTrue(controller.load(1, "track-b", startImmediately = true))
        assertEquals(listOf("start:1:paused=false"), events)
        assertFalse(events.any { it == "pause:1" })
    }
}
