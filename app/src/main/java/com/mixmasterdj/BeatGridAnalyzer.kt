package com.mixmasterdj

import kotlin.math.max
import kotlin.math.sqrt

/**
 * Lightweight offline beat-grid estimator operating on mono Float PCM.
 *
 * First BEATLOCK analysis stage: a 10 ms onset-strength envelope, normalized
 * autocorrelation and a harmonic-aware tempo candidate selector.
 *
 * This remains a baseline analyzer. A confidence score belongs to the chosen
 * tempo candidate (not simply the strongest half/double-time autocorrelation),
 * so uncertain material can still expose a BPM estimate without being allowed
 * to claim a full beat lock.
 */
object BeatGridAnalyzer {
    data class Result(
        val bpm: Double,
        val grid: BeatGrid,
        val confidence: Double,
        val pulsePeriodFrames: Int,
        /** Normalized 128-bin waveform preview from the analyzed PCM window. */
        val waveformPeaks: List<Float>,
        val analyzedDurationSeconds: Double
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

        /*
         * Half/double-time handling: consider local autocorrelation peaks that
         * retain at least 35% of the strongest peak, then prefer the shortest
         * credible periodic pulse. This promotes a faster pulse only when there
         * is measurable onset evidence at that interval.
         */
        val candidateFloor = max(0.22, bestScore * 0.35)
        val peakCandidates = (minLag..maxLag).filter { lag ->
            val left = if (lag == minLag) Double.NEGATIVE_INFINITY else scores[lag - 1]
            val right = if (lag == maxLag) Double.NEGATIVE_INFINITY else scores[lag + 1]
            scores[lag] >= candidateFloor &&
                scores[lag] >= left &&
                scores[lag] >= right
        }
        val selectedLag = peakCandidates.minOrNull()
            ?: (minLag..maxLag).maxByOrNull { scores[it] }
            ?: return null
        val selectedScore = scores[selectedLag]
        if (!selectedScore.isFinite() || selectedScore <= 0.0) return null

        // Parabolic interpolation is only safe when the peak has neighbors on
        // both sides. At a configured BPM-range boundary, keep the boundary
        // period exactly; extrapolating past it caused 60 BPM to be rejected.
        val interpolation = if (selectedLag == minLag || selectedLag == maxLag) {
            0.0
        } else {
            val leftScore = scores[selectedLag - 1]
            val rightScore = scores[selectedLag + 1]
            val curvature = leftScore - 2.0 * selectedScore + rightScore
            if (kotlin.math.abs(curvature) > 1e-9) {
                (0.5 * (leftScore - rightScore) / curvature).coerceIn(-0.5, 0.5)
            } else {
                0.0
            }
        }
        val refinedLag = selectedLag + interpolation
        val bpm = 6000.0 / refinedLag
        if (bpm !in minBpm..maxBpm) return null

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

        val confidence = selectedScore.coerceIn(0.0, 1.0)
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
            pulsePeriodFrames = selectedLag,
            waveformPeaks = createWaveformPeaks(monoPcm),
            analyzedDurationSeconds = monoPcm.size.toDouble() / sampleRate
        )
    }

    private fun createWaveformPeaks(pcm: FloatArray, bins: Int = 128): List<Float> {
        if (pcm.isEmpty()) return emptyList()
        val peaks = FloatArray(bins)
        for (bin in 0 until bins) {
            val start = bin * pcm.size / bins
            val end = ((bin + 1) * pcm.size / bins).coerceAtMost(pcm.size)
            var peak = 0f
            for (index in start until end) {
                peak = max(peak, kotlin.math.abs(pcm[index]))
            }
            peaks[bin] = peak
        }
        val normalization = peaks.maxOrNull()?.coerceAtLeast(1e-6f) ?: 1f
        return peaks.map { (it / normalization).coerceIn(0f, 1f) }
    }
}
