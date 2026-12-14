package com.mixmasterdj

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Beat-grid metadata in media-time seconds.
 *
 * firstDownbeatSeconds is the time in the source file at which beat 1 of a bar
 * occurs. bpm is the analyzed source tempo before playback-rate/time-stretch.
 */
data class BeatGrid(
    val bpm: Double,
    val firstDownbeatSeconds: Double,
    val beatsPerBar: Int = 4,
    val confidence: Double
) {
    fun isUsable(): Boolean =
        bpm.isFinite() && bpm in 40.0..240.0 &&
            firstDownbeatSeconds.isFinite() &&
            beatsPerBar in 1..12 &&
            confidence >= BeatlockSyncEngine.MIN_GRID_CONFIDENCE
}

enum class DeckSide { A, B;
    fun opposite(): DeckSide = if (this == A) B else A
}

data class DeckSyncSnapshot(
    /** Analyzed source BPM, before playback-rate/time-stretch. */
    val sourceBpm: Double?,
    /** Current playback-rate multiplier. 1.0 means original speed. */
    val playbackRate: Double = 1.0,
    /** Current media position in seconds, not wall-clock time. */
    val positionSeconds: Double = 0.0,
    val durationSeconds: Double = Double.POSITIVE_INFINITY,
    val isLoaded: Boolean,
    val isPlaying: Boolean,
    val beatGrid: BeatGrid? = null
)

enum class BeatlockStatus {
    BEAT_LOCKED,
    TEMPO_ONLY,
    REFERENCE_NOT_LOADED,
    BPM_NOT_AVAILABLE,
    RATE_OUT_OF_RANGE
}

data class BeatlockDecision(
    val status: BeatlockStatus,
    /** The deck whose SYNC button was pressed. */
    val follower: DeckSide,
    /** The opposite deck, which remains the tempo/phase master. */
    val leader: DeckSide,
    val leaderEffectiveBpm: Double? = null,
    val followerSourceBpm: Double? = null,
    val playbackRate: Double? = null,
    /** If available, seek the follower here to align beat and bar phase. */
    val seekToSeconds: Double? = null,
    val message: String
) {
    val canApply: Boolean
        get() = status == BeatlockStatus.BEAT_LOCKED ||
            status == BeatlockStatus.TEMPO_ONLY
}

/**
 * BEATLOCK's deterministic two-deck sync coordinator.
 *
 * Pressing SYNC on A makes A follow B; pressing SYNC on B makes B follow A.
 * A valid beat grid upgrades the operation from tempo-only matching to
 * beat/bar phase alignment. The audio backend applies the returned rate and
 * optional seek; this class deliberately has no Android/Media3 dependency.
 */
object BeatlockSyncEngine {
    // The threshold is a conservative baseline from synthetic fixture calibration.
    // Real-track validation may require a higher confidence for particular genres.
    const val MIN_GRID_CONFIDENCE = 0.40
    const val DEFAULT_MIN_RATE = 0.50
    const val DEFAULT_MAX_RATE = 2.00

    fun synchronize(
        requestedFollower: DeckSide,
        deckA: DeckSyncSnapshot,
        deckB: DeckSyncSnapshot,
        minPlaybackRate: Double = DEFAULT_MIN_RATE,
        maxPlaybackRate: Double = DEFAULT_MAX_RATE
    ): BeatlockDecision {
        require(minPlaybackRate > 0.0 && maxPlaybackRate >= minPlaybackRate)

        val follower = if (requestedFollower == DeckSide.A) deckA else deckB
        val leader = if (requestedFollower == DeckSide.A) deckB else deckA
        val leaderSide = requestedFollower.opposite()

        if (!leader.isLoaded) {
            return decision(
                BeatlockStatus.REFERENCE_NOT_LOADED, requestedFollower, leaderSide,
                "Load a track on Deck ${leaderSide.name} first. The selected deck will follow it."
            )
        }

        val leaderBpm = validBpm(leader.sourceBpm)
        val followerBpm = validBpm(follower.sourceBpm)
        if (leaderBpm == null || followerBpm == null) {
            return decision(
                BeatlockStatus.BPM_NOT_AVAILABLE, requestedFollower, leaderSide,
                "A reliable BPM is needed on both decks before BEATLOCK can synchronize them."
            )
        }

        val leaderRate = leader.playbackRate.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
        val targetBpm = leaderBpm * leaderRate
        val requestedRate = targetBpm / followerBpm
        if (!requestedRate.isFinite() ||
            requestedRate < minPlaybackRate ||
            requestedRate > maxPlaybackRate
        ) {
            return BeatlockDecision(
                status = BeatlockStatus.RATE_OUT_OF_RANGE,
                follower = requestedFollower,
                leader = leaderSide,
                leaderEffectiveBpm = targetBpm,
                followerSourceBpm = followerBpm,
                message = "Required tempo change is outside the configured pitch range. Change the pitch range or choose another sync target."
            )
        }

        val phaseSeek = calculatePhaseAlignedSeek(
            leader = leader,
            follower = follower,
            leaderBpm = leaderBpm,
            followerBpm = followerBpm
        )

        return if (phaseSeek != null) {
            BeatlockDecision(
                status = BeatlockStatus.BEAT_LOCKED,
                follower = requestedFollower,
                leader = leaderSide,
                leaderEffectiveBpm = targetBpm,
                followerSourceBpm = followerBpm,
                playbackRate = requestedRate,
                seekToSeconds = phaseSeek,
                message = "BEATLOCK active: Deck ${requestedFollower.name} follows Deck ${leaderSide.name}; tempo and beat/bar phase are aligned."
            )
        } else {
            BeatlockDecision(
                status = BeatlockStatus.TEMPO_ONLY,
                follower = requestedFollower,
                leader = leaderSide,
                leaderEffectiveBpm = targetBpm,
                followerSourceBpm = followerBpm,
                playbackRate = requestedRate,
                message = "Tempo matched: Deck ${requestedFollower.name} follows Deck ${leaderSide.name}. Accurate beat locking requires analyzed, high-confidence beat grids."
            )
        }
    }

    private fun calculatePhaseAlignedSeek(
        leader: DeckSyncSnapshot,
        follower: DeckSyncSnapshot,
        leaderBpm: Double,
        followerBpm: Double
    ): Double? {
        val leaderGrid = leader.beatGrid?.takeIf { it.isUsable() } ?: return null
        val followerGrid = follower.beatGrid?.takeIf { it.isUsable() } ?: return null
        if (leader.positionSeconds < 0.0 || follower.positionSeconds < 0.0) return null

        // Do not trust stale beat grids when a user correction or re-analysis
        // has moved the BPM materially away from the source grid's BPM.
        if (abs(leaderGrid.bpm - leaderBpm) / leaderBpm > 0.02) return null
        if (abs(followerGrid.bpm - followerBpm) / followerBpm > 0.02) return null

        // A beat coordinate of 12.25 means 12 completed beats plus 25% into
        // the current beat. Media positions naturally include active rate.
        val leaderBeatPosition =
            (leader.positionSeconds - leaderGrid.firstDownbeatSeconds) *
                leaderBpm / 60.0
        val followerBeatPosition =
            (follower.positionSeconds - followerGrid.firstDownbeatSeconds) *
                followerBpm / 60.0
        if (!leaderBeatPosition.isFinite() || !followerBeatPosition.isFinite()) return null

        val leaderBeatIndex = floor(leaderBeatPosition).toLong()
        val leaderFraction = leaderBeatPosition - leaderBeatIndex
        val desiredBarBeat = Math.floorMod(leaderBeatIndex, leaderGrid.beatsPerBar.toLong()).toInt()

        // If time signatures differ, align the beat phase but do not force a
        // misleading bar-number match. For equal meters, match beat-in-bar too.
        var followerBeatIndex = ceil(followerBeatPosition).toLong()
        if (leaderGrid.beatsPerBar == followerGrid.beatsPerBar) {
            var attempts = 0
            while (
                Math.floorMod(followerBeatIndex, followerGrid.beatsPerBar.toLong()).toInt() != desiredBarBeat &&
                attempts < followerGrid.beatsPerBar * 2
            ) {
                followerBeatIndex++
                attempts++
            }
            if (attempts >= followerGrid.beatsPerBar * 2) return null
        }

        val alignedBeatPosition = followerBeatIndex + leaderFraction
        val targetSeconds = followerGrid.firstDownbeatSeconds +
            alignedBeatPosition * 60.0 / followerBpm

        if (!targetSeconds.isFinite() || targetSeconds < 0.0) return null
        if (follower.durationSeconds.isFinite() && targetSeconds >= follower.durationSeconds) return null
        return targetSeconds
    }

    private fun validBpm(value: Double?): Double? =
        value?.takeIf { it.isFinite() && it in 40.0..240.0 }

    private fun decision(
        status: BeatlockStatus,
        follower: DeckSide,
        leader: DeckSide,
        message: String
    ) = BeatlockDecision(status, follower, leader, message = message)
}
