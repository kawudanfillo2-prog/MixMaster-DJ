package com.mixmasterdj

import kotlin.math.abs

data class BeatlockDriftCorrection(
    val targetPlaybackRate: Double,
    /** Signed fractional-beat error; positive means follower is ahead. */
    val phaseErrorBeats: Double,
    val correctionFraction: Double
)

/**
 * Bounded outer phase loop for the current Media3 prototype.
 *
 * The follower alone receives a temporary rate trim. A small deadband avoids
 * constantly changing speed when the decks are already close enough. The
 * production shared-clock/low-latency engine should replace this 500 ms
 * Media3-playhead loop with higher-resolution native time-stretch control.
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
        maxCorrectionFraction: Double = 0.02,
        phaseDeadbandBeats: Double = 0.015
    ): BeatlockDriftCorrection? {
        if (!leader.isLoaded || !follower.isLoaded) return null
        if (!leader.isPlaying || !follower.isPlaying) return null
        if (!leaderGrid.isUsable() || !followerGrid.isUsable()) return null
        if (horizonBeats <= 0.0 || !horizonBeats.isFinite() ||
            maxCorrectionFraction <= 0.0 || !maxCorrectionFraction.isFinite() ||
            phaseDeadbandBeats < 0.0 || !phaseDeadbandBeats.isFinite()) return null
        if (!leader.positionSeconds.isFinite() || !follower.positionSeconds.isFinite() ||
            leader.positionSeconds < 0.0 || follower.positionSeconds < 0.0) return null

        val leaderBpm = leader.sourceBpm?.takeIf { it.isFinite() && it in 40.0..240.0 } ?: return null
        val followerBpm = follower.sourceBpm?.takeIf { it.isFinite() && it in 40.0..240.0 } ?: return null
        // Reject stale grids so phase math cannot steer against the BPM match.
        if (abs(leaderGrid.bpm - leaderBpm) / leaderBpm > 0.02 ||
            abs(followerGrid.bpm - followerBpm) / followerBpm > 0.02) return null

        val leaderRate = leader.playbackRate.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
        if (leaderRate !in minPlaybackRate..maxPlaybackRate) return null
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
        val correction = if (abs(phaseError) <= phaseDeadbandBeats) {
            0.0
        } else {
            (-phaseError / horizonBeats).coerceIn(-maxCorrectionFraction, maxCorrectionFraction)
        }
        val targetRate = (baseRate * (1.0 + correction))
            .coerceIn(minPlaybackRate, maxPlaybackRate)
        if (!targetRate.isFinite()) return null

        return BeatlockDriftCorrection(
            targetPlaybackRate = targetRate,
            phaseErrorBeats = phaseError,
            correctionFraction = correction
        )
    }
}
