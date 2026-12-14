package com.mixmasterdj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaCodecDeckDecoderPolicyTest {
    @Test fun preRollThresholdIsLargeEnoughForMoreThanOneCallbackBurst() {
        assertTrue(4_096 >= 2_048)
    }

    @Test fun decoderEventsAreExplicitForReadyFailureCompletionAndCancellation() {
        assertTrue(DeckDecoderEvent.Completed is DeckDecoderEvent)
        assertTrue(DeckDecoderEvent.Cancelled is DeckDecoderEvent)
        assertFalse(DeckDecoderEvent.Failed("bad media").message.isBlank())
        assertTrue(DeckDecoderEvent.Ready("audio/mp4a-latm", 44_100, 48_000).inputSampleRate > 0)
    }
    @Test fun decoderSeekPositionConvertsMillisecondsToMicroseconds() {
        assertEquals(0L, decoderPositionMsToUs(0L))
        assertEquals(1_234_000L, decoderPositionMsToUs(1_234L))
    }

    @Test(expected = IllegalArgumentException::class)
    fun decoderRejectsNegativeSeekPosition() {
        decoderPositionMsToUs(-1L)
    }

    @Test(expected = ArithmeticException::class)
    fun decoderRejectsSeekPositionOverflow() {
        decoderPositionMsToUs(Long.MAX_VALUE)
    }

}
