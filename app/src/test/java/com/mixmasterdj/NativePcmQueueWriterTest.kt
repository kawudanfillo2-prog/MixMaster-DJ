package com.mixmasterdj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class NativePcmQueueWriterTest {
    @Test fun splitsLargePcmIntoBoundedStereoBlocks() {
        val sink = RecordingSink()
        val writer = NativePcmQueueWriter(
            sink = sink,
            deck = 1,
            queueCapacityFrames = 8_192,
            maxBlockFrames = 2_048
        )
        assertTrue(writer.write(FloatArray(5_000 * 2)))
        assertEquals(listOf(2_048, 2_048, 904), sink.blockFrames)
        assertTrue(sink.deckIds.all { it == 1 })
    }

    @Test fun retriesTemporaryQueueRejectionWithoutDroppingPcm() {
        val sink = RecordingSink(rejectFirstWrites = 2)
        val writer = NativePcmQueueWriter(sink, deck = 0, queueCapacityFrames = 4_096, maxBlockFrames = 1_024)
        assertTrue(writer.write(FloatArray(1_024 * 2)))
        assertEquals(3, sink.attempts)
        assertEquals(listOf(1_024), sink.blockFrames)
    }

    @Test fun stopsWhenDecoderWorkerIsCancelledWhileQueueIsFull() {
        val sink = RecordingSink(queuedFrames = 4_096)
        val writer = NativePcmQueueWriter(sink, deck = 0, queueCapacityFrames = 4_096, maxBlockFrames = 1_024, retryDelayMs = 1)
        var checks = 0
        val result = writer.write(FloatArray(1_024 * 2)) {
            checks++
            checks < 4
        }
        assertFalse(result)
        assertEquals(0, sink.attempts)
    }

    @Test fun rejectsInvalidDeckAndIncompleteStereoFrames() {
        assertThrows(IllegalArgumentException::class.java) {
            NativePcmQueueWriter(RecordingSink(), deck = 2)
        }
        val writer = NativePcmQueueWriter(RecordingSink(), deck = 0)
        assertThrows(IllegalArgumentException::class.java) {
            writer.write(floatArrayOf(0.1f))
        }
    }

    private class RecordingSink(
        private var queuedFrames: Int = 0,
        private val rejectFirstWrites: Int = 0
    ) : NativePcmQueueSink {
        val blockFrames = ArrayList<Int>()
        val deckIds = ArrayList<Int>()
        var attempts = 0
            private set

        override fun queuedFrames(deck: Int): Int = queuedFrames

        override fun enqueueDeckPcm(deck: Int, stereoPcm: FloatArray): Boolean {
            attempts++
            if (attempts <= rejectFirstWrites) return false
            blockFrames += stereoPcm.size / 2
            deckIds += deck
            return true
        }
    }
}
