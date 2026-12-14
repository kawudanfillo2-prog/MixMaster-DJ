package com.mixmasterdj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BeatlockDriftControllerTest {
    @Test
    fun followerAheadGetsSlowed() {
        val result = BeatlockDriftController.correct(
            leader = deck(120.0, 12.0),
            follower = deck(120.0, 6.05),
            leaderGrid = grid(120.0),
            followerGrid = grid(120.0)
        )
        assertNotNull(result)
        assertEquals(0.1, result!!.phaseErrorBeats, 0.0001)
        assertEquals(0.9875, result.targetPlaybackRate, 0.0001)
    }

    @Test
    fun followerBehindGetsSpedUp() {
        val result = BeatlockDriftController.correct(
            leader = deck(120.0, 12.0),
            follower = deck(120.0, 5.95),
            leaderGrid = grid(120.0),
            followerGrid = grid(120.0)
        )
        assertNotNull(result)
        assertEquals(-0.1, result!!.phaseErrorBeats, 0.0001)
        assertEquals(1.0125, result.targetPlaybackRate, 0.0001)
    }

    @Test
    fun correctionIsBounded() {
        val result = BeatlockDriftController.correct(
            leader = deck(120.0, 12.0),
            follower = deck(120.0, 6.4),
            leaderGrid = grid(120.0),
            followerGrid = grid(120.0)
        )
        assertNotNull(result)
        // Follower is behind by 0.2 beats, so the bounded correction speeds it up.
        assertEquals(1.02, result!!.targetPlaybackRate, 0.0001)
    }

    @Test
    fun nearAlignedDecksStayInsidePhaseDeadband() {
        val result = BeatlockDriftController.correct(
            leader = deck(120.0, 10.0),
            follower = deck(120.0, 10.005),
            leaderGrid = grid(120.0),
            followerGrid = grid(120.0)
        )
        assertNotNull(result)
        assertEquals(0.0, result!!.correctionFraction, 0.0000001)
        assertEquals(1.0, result.targetPlaybackRate, 0.0000001)
    }

    @Test
    fun stoppedDeckDoesNotReceiveContinuousCorrection() {
        assertNull(
            BeatlockDriftController.correct(
                leader = deck(120.0, 10.0),
                follower = deck(120.0, 10.1, playing = false),
                leaderGrid = grid(120.0),
                followerGrid = grid(120.0)
            )
        )
    }

    @Test
    fun missingReliableGridDoesNotPretendToCorrectPhase() {
        assertNull(
            BeatlockDriftController.correct(
                leader = deck(120.0, 12.0),
                follower = deck(120.0, 6.1),
                leaderGrid = grid(120.0, confidence = 0.3),
                followerGrid = grid(120.0)
            )
        )
    }

    @Test
    fun staleBeatGridIsRejectedInsteadOfSteeringAgainstBpmMatch() {
        assertNull(
            BeatlockDriftController.correct(
                leader = deck(120.0, 12.0),
                follower = deck(120.0, 6.1),
                leaderGrid = grid(118.0),
                followerGrid = grid(120.0)
            )
        )
    }

    @Test
    fun smallBeatGridCalibrationDifferenceIsStillAccepted() {
        val result = BeatlockDriftController.correct(
            leader = deck(120.0, 12.0),
            follower = deck(120.0, 6.1),
            leaderGrid = grid(119.0),
            followerGrid = grid(120.0)
        )
        assertNotNull(result)
    }

    @Test
    fun invalidPlaybackPositionIsRejected() {
        assertNull(
            BeatlockDriftController.correct(
                leader = deck(120.0, Double.NaN),
                follower = deck(120.0, 6.1),
                leaderGrid = grid(120.0),
                followerGrid = grid(120.0)
            )
        )
    }

    private fun deck(bpm: Double, position: Double, playing: Boolean = true) =
        DeckSyncSnapshot(
            sourceBpm = bpm,
            positionSeconds = position,
            durationSeconds = 300.0,
            isLoaded = true,
            isPlaying = playing
        )

    private fun grid(bpm: Double, confidence: Double = 0.98) = BeatGrid(
        bpm = bpm,
        firstDownbeatSeconds = 0.0,
        beatsPerBar = 4,
        confidence = confidence
    )
}
