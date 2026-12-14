package com.mixmasterdj

import kotlin.math.max
import kotlin.math.sqrt

/**
 * Lightweight offline beat-grid estimator operating on mono Float PCM.
 *
 * This is the first BEATLOCK analysis stage. It uses a 10 ms energy-onset
 * envelope and normalized autocorrelation to estimate a stable pulse period,
 * then estimates the grid phase and a provisional bar-one offset.
 *
 * It is intentionally independent from Android decoding: a MediaExtractor /
 * MediaCodec adapter can decode the selected track to mono PCM and pass it in.
 */
object BeatGridAnalyzer {
    data class Result(
        val bpm: Double,
        val grid: BeatGrid,
        val confidence: Double,
        val pulsePeriodFrames: Int
    )

    fun analyze(
        monoPcm: FloatArray,
        sampleRate: Int,
        minBpm: Double = 60.0,
        maxBpm: Double = 180.0,
        beatsPerBar: Int = 4
    ): Result? {
        if (sampleRate < 4_000 || monoPcm.size < sampleRate * 8) return null
        if (minBpm <= 0.0 || maxBpm <= minBpm || beatsPerBar !in 1..12) return null

        val hopSize = (sampleRate / 100).coerceAtLeast(1)
        val frameCount = monoPcm.size / hopSize
        if (frameCount < 400) return null

        val rms = DoubleArray(frameCount)
        for (frame in 0 until frameCount) {
            val start = frame * hopSize
            val end = (start + hopSize).coerceAtMost(monoPcm.size)
            var energy = 0.0
            for (i in start until end) {
                val sample = monoPcm[i].toDouble()
                energy += sample * sample
            }
            rms[frame] = sqrt(energy / (end - start).coerceAtLeast(1))
        }

        // Positive spectral-energy change is a simple onset-strength proxy.
        // It is suitable for this first baseline, not a replacement for a
        // full spectral-flux/ML beat tracker.
        val onset = DoubleArray(frameCount)
        var previous = rms[0]
        for (i in 1 until frameCount) {
            onset[i] = max(0.0, rms[i] - previous)
            previous = rms[i]
        }

        val mean = onset.average()
        var totalEnergy = 0.0
        for (i in onset.indices) {
            onset[i] -= mean
            totalEnergy += onset[i] * onset[i]
        }
        if (totalEnergy < 1e-8) return null

        val minLag = ((60.0 * 100.0 / maxBpm).toInt()).coerceAtLeast(1)
        val maxLag = ((60.0 * 100.0 / minBpm).toInt()).coerceAtMost(frameCount / 3)
        if (maxLag <= minLag) return null

        val scores = DoubleArray(maxLag + 1)
        var bestScore = Double.NEGATIVE_INFINITY
        for (lag in minLag..maxLag) {
            var cross = 0.0
            var leftEnergy = 0.0
            var rightEnergy = 0.0
            for (i in lag until frameCount) {
                val a = onset[i]
                val b = onset[i - lag]
                cross += a * b
                leftEnergy += a * a
                rightEnergy += b * b
            }
            val denominator = sqrt(leftEnergy * rightEnergy)
            val score = if (denominator > 1e-12) cross / denominator else 0.0
            scores[lag] = score
            if (score > bestScore) bestScore = score
        }

        if (!bestScore.isFinite() || bestScore < 0.12) return null

        // When a tempo and its double-tempo harmonic are equally plausible,
        // prefer the shorter period (higher BPM) only when its score is close
        // to the global best. A true half-time track will not have this peak.
        val selectedLag = (minLag..maxLag)
            .filter { scores[it] >= bestScore * 0.97 }
            .minOrNull() ?: return null

        val bpm = 6000.0 / selectedLag
        if (bpm !in minBpm..maxBpm) return null

        // Estimate beat phase by choosing the strongest repeating onset lane.
        var bestPhase = 0
        var bestPhaseEnergy = Double.NEGATIVE_INFINITY
        for (phase in 0 until selectedLag) {
            var laneEnergy = 0.0
            var index = phase
            while (index < frameCount) {
                laneEnergy += max(0.0, onset[index])
                index += selectedLag
            }
            if (laneEnergy > bestPhaseEnergy) {
                bestPhaseEnergy = laneEnergy
                bestPhase = phase
            }
        }

        // Pick the strongest of the four repeating beat lanes as a provisional
        // bar-one marker. DJ can later edit this in the Beat Grid editor.
        val barLaneEnergy = DoubleArray(beatsPerBar)
        var beatIndex = 0
        var frame = bestPhase
        while (frame < frameCount) {
            barLaneEnergy[beatIndex % beatsPerBar] += max(0.0, onset[frame])
            beatIndex++
            frame += selectedLag
        }
        val downbeatLane = barLaneEnergy.indices.maxByOrNull { barLaneEnergy[it] } ?: 0
        val firstDownbeatFrame = bestPhase + downbeatLane * selectedLag
        val hopSeconds = hopSize.toDouble() / sampleRate
        val firstDownbeatSeconds = firstDownbeatFrame * hopSeconds

        val confidence = bestScore.coerceIn(0.0, 1.0)
        val grid = BeatGrid(
            bpm = bpm,
            firstDownbeatSeconds = firstDownbeatSeconds,
            beatsPerBar = beatsPerBar,
            confidence = confidence
        )
        return Result(
            bpm = bpm,
            grid = grid,
            confidence = confidence,
            pulsePeriodFrames = selectedLag
        )
    }
}
