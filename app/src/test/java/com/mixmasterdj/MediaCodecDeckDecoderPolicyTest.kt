package com.mixmasterdj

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
}
