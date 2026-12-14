package com.mixmasterdj

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class BeatlockDriftCorrection(
    val targetPlaybackRate: Double,
    /** Signed fractional-beat error; positive means follower is ahead. */
    val phaseErrorBeats: Double,
    val correctionFraction: Double
)

/**
 * Gentle follower-rate controller. It never changes the leader.
 *
 * It measures the fractional-beat phase difference and makes a bounded
 * temporary rate trim to reduce drift. This is an outer control loop; a
 * professional native audio backend should run it against a shared output
 * clock and apply smoother, higher-resolution time-stretch control.
 */
object BeatlockDriftController {
    fun correct(
        leader: DeckSyncSnapshot,
        follower: DeckSyncSnapshot,
        leaderGrid: BeatGrid,
        followerGrid: BeatGrid,
        minPlaybackRate: Double = BeatlockSyncEngine.DEFAULT_MIN_RATE,
        maxPlaybackRate: Double = BeatlockSyncEngine.DEFAULT_MAX_RATE,
        horizonBeats: Double = 8.0,
        maxCorrectionFraction: Double = 0.02
    ): BeatlockDriftCorrection? {
        if (!leader.isLoaded || !follower.isLoaded) return null
        if (!leaderGrid.isUsable() || !followerGrid.isUsable()) return null
        if (horizonBeats <= 0.0 || maxCorrectionFraction <= 0.0) return null

        val leaderBpm = leader.sourceBpm?.takeIf { it.isFinite() && it in 40.0..240.0 } ?: return null
        val followerBpm = follower.sourceBpm?.takeIf { it.isFinite() && it in 40.0..240.0 } ?: return null
        val leaderRate = leader.playbackRate.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
        val baseRate = (leaderBpm * leaderRate) / followerBpm
        if (!baseRate.isFinite() || baseRate !in minPlaybackRate..maxPlaybackRate) return null

        val leaderBeat = (leader.positionSeconds - leaderGrid.firstDownbeatSeconds) *
            leaderGrid.bpm / 60.0
        val followerBeat = (follower.positionSeconds - followerGrid.firstDownbeatSeconds) *
            followerGrid.bpm / 60.0
        if (!leaderBeat.isFinite() || !followerBeat.isFinite()) return null

        var phaseError = (followerBeat - leaderBeat) % 1.0
        if (phaseError > 0.5) phaseError -= 1.0
        if (phaseError < -0.5) phaseError += 1.0

        // Follower ahead => slow slightly. Follower behind => speed slightly.
        val correction = (-phaseError / horizonBeats)
            .coerceIn(-maxCorrectionFraction, maxCorrectionFraction)
        val targetRate = (baseRate * (1.0 + correction))
            .coerceIn(minPlaybackRate, maxPlaybackRate)

        return BeatlockDriftCorrection(
            targetPlaybackRate = targetRate,
            phaseErrorBeats = phaseError,
            correctionFraction = correction
        )
    }
}
