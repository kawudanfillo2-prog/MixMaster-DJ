package com.mixmasterdj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BeatlockSyncEngineTest {
    @Test
    fun pressingDeckASyncMakesAFollowB() {
        val result = BeatlockSyncEngine.synchronize(
            requestedFollower = DeckSide.A,
            deckA = deck(100.0),
            deckB = deck(120.0)
        )
        assertEquals(BeatlockStatus.TEMPO_ONLY, result.status)
        assertEquals(DeckSide.A, result.follower)
        assertEquals(DeckSide.B, result.leader)
        assertEquals(1.2, result.playbackRate!!, 0.0001)
        assertEquals(120.0, result.leaderEffectiveBpm!!, 0.0001)
    }

    @Test
    fun pressingDeckBSyncMakesBFollowA() {
        val result = BeatlockSyncEngine.synchronize(
            requestedFollower = DeckSide.B,
            deckA = deck(100.0),
            deckB = deck(120.0)
        )
        assertEquals(DeckSide.B, result.follower)
        assertEquals(DeckSide.A, result.leader)
        assertEquals(100.0 / 120.0, result.playbackRate!!, 0.0001)
    }

    @Test
    fun syncUsesEachTrackOwnDetectedTempoInEitherDirection() {
        val deckASourceBpm = 87.5
        val deckBSourceBpm = 137.25

        val aFollowsB = BeatlockSyncEngine.synchronize(
            requestedFollower = DeckSide.A,
            deckA = deck(deckASourceBpm),
            deckB = deck(deckBSourceBpm)
        )
        assertEquals(deckBSourceBpm, aFollowsB.leaderEffectiveBpm!!, 0.0001)
        assertEquals(deckASourceBpm, aFollowsB.followerSourceBpm!!, 0.0001)
        assertEquals(deckBSourceBpm / deckASourceBpm, aFollowsB.playbackRate!!, 0.0001)

        val bFollowsA = BeatlockSyncEngine.synchronize(
            requestedFollower = DeckSide.B,
            deckA = deck(deckASourceBpm),
            deckB = deck(deckBSourceBpm)
        )
        assertEquals(deckASourceBpm / deckBSourceBpm, bFollowsA.playbackRate!!, 0.0001)
    }

    @Test
    fun highConfidenceGridsProducePhaseAlignedBeatLock() {
        val result = BeatlockSyncEngine.synchronize(
            requestedFollower = DeckSide.A,
            deckA = deck(100.0, position = 10.2, grid = grid(100.0)),
            deckB = deck(120.0, position = 12.125, grid = grid(120.0))
        )
        assertEquals(BeatlockStatus.BEAT_LOCKED, result.status)
        assertEquals(12.15, result.seekToSeconds!!, 0.0001)
    }

    @Test
    fun lowConfidenceGridFallsBackToTempoOnly() {
        val result = BeatlockSyncEngine.synchronize(
            requestedFollower = DeckSide.A,
            deckA = deck(100.0, grid = grid(100.0, confidence = 0.3)),
            deckB = deck(120.0, grid = grid(120.0))
        )
        assertEquals(BeatlockStatus.TEMPO_ONLY, result.status)
        assertNull(result.seekToSeconds)
    }

    @Test
    fun staleGridIsNotUsedForPhaseSync() {
        val result = BeatlockSyncEngine.synchronize(
            requestedFollower = DeckSide.A,
            deckA = deck(105.0, grid = grid(100.0)),
            deckB = deck(120.0, grid = grid(120.0))
        )
        assertEquals(BeatlockStatus.TEMPO_ONLY, result.status)
        assertNull(result.seekToSeconds)
    }

    @Test
    fun missingReferenceDeckDoesNotGuess() {
        val result = BeatlockSyncEngine.synchronize(
            requestedFollower = DeckSide.A,
            deckA = deck(100.0),
            deckB = DeckSyncSnapshot(
                sourceBpm = null,
                isLoaded = false,
                isPlaying = false
            )
        )
        assertEquals(BeatlockStatus.REFERENCE_NOT_LOADED, result.status)
        assertNull(result.playbackRate)
    }

    @Test
    fun impossibleTempoRatioIsReportedInsteadOfSilentlyClamped() {
        val result = BeatlockSyncEngine.synchronize(
            requestedFollower = DeckSide.A,
            deckA = deck(70.0),
            deckB = deck(180.0),
            minPlaybackRate = 0.8,
            maxPlaybackRate = 1.2
        )
        assertEquals(BeatlockStatus.RATE_OUT_OF_RANGE, result.status)
        assertNull(result.playbackRate)
    }

    @Test
    fun pausedReferenceCanStillBeTheTempoMaster() {
        val result = BeatlockSyncEngine.synchronize(
            requestedFollower = DeckSide.A,
            deckA = deck(100.0),
            deckB = deck(120.0, playing = false)
        )
        assertTrue(result.canApply)
        assertEquals(1.2, result.playbackRate!!, 0.0001)
    }

    private fun deck(
        bpm: Double,
        position: Double = 0.0,
        grid: BeatGrid? = null,
        playing: Boolean = true
    ) = DeckSyncSnapshot(
        sourceBpm = bpm,
        positionSeconds = position,
        durationSeconds = 300.0,
        isLoaded = true,
        isPlaying = playing,
        beatGrid = grid
    )

    private fun grid(bpm: Double, confidence: Double = 0.98) = BeatGrid(
        bpm = bpm,
        firstDownbeatSeconds = 0.0,
        beatsPerBar = 4,
        confidence = confidence
    )
}
