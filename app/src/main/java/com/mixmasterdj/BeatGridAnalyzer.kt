package com.mixmasterdj

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Multi-feature offline BPM and beat-grid analysis.
 *
 * The analyzer keeps low-frequency kick/bass onsets separate from broadband
 * spectral transients. This prevents loud hi-hats and subdivisions from
 * automatically winning over the underlying kick pulse. Tempo candidates are
 * ranked using normalized autocorrelation from both features, and the beat
 * phase is fitted primarily against the low-frequency pulse.
 */
object BeatGridAnalyzer {
    data class Result(
        val bpm: Double,
        val grid: BeatGrid,
        val confidence: Double,
        val pulsePeriodFrames: Int,
        val waveformPeaks: List<Float>,
        val analyzedDurationSeconds: Double
    )

    private data class OnsetFeatures(
        val lowFrequency: DoubleArray,
        val spectralFlux: DoubleArray,
        val combined: DoubleArray,
        val hasLowFrequency: Boolean,
        val hasSpectralFlux: Boolean
    )

    fun analyze(
        monoPcm: FloatArray,
        sampleRate: Int,
        minBpm: Double = 40.0,
        maxBpm: Double = 240.0,
        beatsPerBar: Int = 4
    ): Result? {
        if (sampleRate < 4_000 || monoPcm.size < sampleRate * 8) return null
        if (minBpm <= 0.0 || maxBpm <= minBpm || beatsPerBar !in 1..12) return null

        val hopSize = (sampleRate / 100).coerceAtLeast(1)
        val frameCount = monoPcm.size / hopSize
        if (frameCount < 400) return null

        val features = buildOnsetFeatures(monoPcm, sampleRate, hopSize, frameCount)
        val minLag = ((60.0 * 100.0 / maxBpm).toInt()).coerceAtLeast(1)
        val maxLag = ((60.0 * 100.0 / minBpm).toInt()).coerceAtMost(frameCount / 3)
        if (maxLag <= minLag) return null

        val lowScores = autocorrelation(features.lowFrequency, minLag, maxLag)
        val fluxScores = autocorrelation(features.spectralFlux, minLag, maxLag)
        val combinedScores = autocorrelation(features.combined, minLag, maxLag)
        val scores = DoubleArray(maxLag + 1)
        var bestScore = Double.NEGATIVE_INFINITY

        for (lag in minLag..maxLag) {
            val score = when {
                features.hasLowFrequency && features.hasSpectralFlux ->
                    0.78 * lowScores[lag] + 0.17 * fluxScores[lag] + 0.05 * combinedScores[lag]
                features.hasLowFrequency -> lowScores[lag]
                features.hasSpectralFlux -> fluxScores[lag]
                else -> combinedScores[lag]
            }
            scores[lag] = score
            if (score > bestScore) bestScore = score
        }
        // Flat/noisy material can produce small accidental autocorrelation
        // peaks. Require a clear rhythmic pattern before returning a tempo.
        if (!bestScore.isFinite() || bestScore < 0.30) return null

        val candidateFloor = max(0.14, bestScore * 0.38)
        val peakCandidates = (minLag..maxLag).filter { lag ->
            val left = if (lag == minLag) Double.NEGATIVE_INFINITY else scores[lag - 1]
            val right = if (lag == maxLag) Double.NEGATIVE_INFINITY else scores[lag + 1]
            scores[lag] >= candidateFloor && scores[lag] >= left && scores[lag] >= right
        }
        if (peakCandidates.isEmpty()) return null

        // Autocorrelation also creates strong peaks at multiples of a beat
        // period (half-time and bar-time aliases). Choose the shortest credible
        // pulse in the supported range, but only after low-frequency kick/bass
        // features have suppressed broadband hi-hat subdivisions.
        val selectedLag = peakCandidates.minOrNull() ?: return null
        val selectedScore = scores[selectedLag]
        if (!selectedScore.isFinite() || selectedScore <= 0.0) return null

        val interpolation = if (selectedLag == minLag || selectedLag == maxLag) {
            0.0
        } else {
            val leftScore = scores[selectedLag - 1]
            val rightScore = scores[selectedLag + 1]
            val curvature = leftScore - 2.0 * selectedScore + rightScore
            if (abs(curvature) > 1e-9) {
                (0.5 * (leftScore - rightScore) / curvature).coerceIn(-0.5, 0.5)
            } else 0.0
        }
        val refinedLag = selectedLag + interpolation
        val bpm = 6000.0 / refinedLag
        if (bpm !in minBpm..maxBpm) return null

        // Prefer the kick/bass pulse for beat phase. Broadband hats often sit
        // between beats and should not move the downbeat to an eighth note.
        val phaseEnvelope = if (features.hasLowFrequency) {
            features.lowFrequency
        } else {
            features.combined
        }
        var bestPhase = 0
        var bestPhaseEnergy = Double.NEGATIVE_INFINITY
        for (phase in 0 until selectedLag) {
            var laneEnergy = 0.0
            var index = phase
            while (index < frameCount) {
                laneEnergy += max(0.0, phaseEnvelope[index])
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
            barLaneEnergy[beatIndex % beatsPerBar] += max(0.0, phaseEnvelope[frame])
            beatIndex++
            frame += selectedLag
        }
        val downbeatLane = barLaneEnergy.indices.maxByOrNull { barLaneEnergy[it] } ?: 0
        val firstDownbeatFrame = bestPhase + downbeatLane * selectedLag
        val firstDownbeatSeconds = firstDownbeatFrame * (hopSize.toDouble() / sampleRate)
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

    private fun buildOnsetFeatures(
        pcm: FloatArray,
        sampleRate: Int,
        hopSize: Int,
        frameCount: Int
    ): OnsetFeatures {
        val lowPass = FloatArray(pcm.size)
        val alpha = (1.0 - kotlin.math.exp(-2.0 * PI * 170.0 / sampleRate)).toFloat()
        var low = 0f
        for (i in pcm.indices) {
            val input = pcm[i].takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
            low += alpha * (input - low)
            lowPass[i] = low
        }

        val lowRms = DoubleArray(frameCount)
        for (frame in 0 until frameCount) {
            val start = frame * hopSize
            val end = min(start + hopSize, pcm.size)
            var energy = 0.0
            for (i in start until end) {
                val value = lowPass[i].toDouble()
                energy += value * value
            }
            lowRms[frame] = sqrt(energy / (end - start).coerceAtLeast(1))
        }
        val lowOnset = DoubleArray(frameCount)
        for (i in 1 until frameCount) {
            lowOnset[i] = max(0.0, lowRms[i] - lowRms[i - 1])
        }

        val spectralFlux = spectralFluxEnvelope(pcm, sampleRate, hopSize, frameCount)
        val lowActive = normalizeEnvelope(lowOnset)
        val fluxActive = normalizeEnvelope(spectralFlux)
        val combined = DoubleArray(frameCount) { i ->
            when {
                lowActive && fluxActive -> 0.78 * lowOnset[i] + 0.22 * spectralFlux[i]
                lowActive -> lowOnset[i]
                fluxActive -> spectralFlux[i]
                else -> 0.0
            }
        }
        normalizeEnvelope(combined)
        return OnsetFeatures(lowOnset, spectralFlux, combined, lowActive, fluxActive)
    }

    private fun normalizeEnvelope(values: DoubleArray): Boolean {
        if (values.isEmpty()) return false
        val mean = values.average()
        var energy = 0.0
        for (i in values.indices) {
            values[i] = max(0.0, values[i] - mean)
            energy += values[i] * values[i]
        }
        val rms = sqrt(energy / values.size.coerceAtLeast(1))
        if (rms <= 1e-12 || !rms.isFinite()) return false
        for (i in values.indices) values[i] /= rms
        return true
    }

    private fun autocorrelation(
        envelope: DoubleArray,
        minLag: Int,
        maxLag: Int
    ): DoubleArray {
        val frameCount = envelope.size
        val scores = DoubleArray(maxLag + 1)
        for (lag in minLag..maxLag) {
            var cross = 0.0
            var leftEnergy = 0.0
            var rightEnergy = 0.0
            for (i in lag until frameCount) {
                val a = envelope[i]
                val b = envelope[i - lag]
                cross += a * b
                leftEnergy += a * a
                rightEnergy += b * b
            }
            val denominator = sqrt(leftEnergy * rightEnergy)
            scores[lag] = if (denominator > 1e-12) cross / denominator else 0.0
        }
        return scores
    }

    private fun spectralFluxEnvelope(
        pcm: FloatArray,
        sampleRate: Int,
        hopSize: Int,
        frameCount: Int
    ): DoubleArray {
        val fftSize = 1024
        val half = fftSize / 2
        val window = DoubleArray(fftSize) { i ->
            0.5 - 0.5 * cos(2.0 * PI * i / (fftSize - 1))
        }
        val real = DoubleArray(fftSize)
        val imaginary = DoubleArray(fftSize)
        val previous = DoubleArray(half + 1)
        val flux = DoubleArray(frameCount)
        val halfWindow = fftSize / 2

        for (frame in 0 until frameCount) {
            val center = frame * hopSize
            val start = center - halfWindow
            for (i in 0 until fftSize) {
                val sourceIndex = start + i
                val sample = if (sourceIndex in pcm.indices) {
                    pcm[sourceIndex].takeIf { it.isFinite() }?.toDouble()?.coerceIn(-1.0, 1.0) ?: 0.0
                } else 0.0
                real[i] = sample * window[i]
                imaginary[i] = 0.0
            }
            fft(real, imaginary)
            var sum = 0.0
            for (bin in 2..half) {
                val magnitude = ln(1.0 + sqrt(real[bin] * real[bin] + imaginary[bin] * imaginary[bin]))
                val increase = max(0.0, magnitude - previous[bin])
                sum += increase / sqrt(bin.toDouble())
                previous[bin] = magnitude
            }
            flux[frame] = sum
        }
        return flux
    }

    private fun fft(real: DoubleArray, imaginary: DoubleArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val r = real[i]; real[i] = real[j]; real[j] = r
                val im = imaginary[i]; imaginary[i] = imaginary[j]; imaginary[j] = im
            }
        }
        var length = 2
        while (length <= n) {
            val angle = -2.0 * PI / length
            val rootR = cos(angle)
            val rootI = sin(angle)
            var offset = 0
            while (offset < n) {
                var wr = 1.0
                var wi = 0.0
                for (k in 0 until length / 2) {
                    val even = offset + k
                    val odd = even + length / 2
                    val tr = wr * real[odd] - wi * imaginary[odd]
                    val ti = wr * imaginary[odd] + wi * real[odd]
                    real[odd] = real[even] - tr
                    imaginary[odd] = imaginary[even] - ti
                    real[even] += tr
                    imaginary[even] += ti
                    val nextWr = wr * rootR - wi * rootI
                    wi = wr * rootI + wi * rootR
                    wr = nextWr
                }
                offset += length
            }
            length = length shl 1
        }
    }

    private fun createWaveformPeaks(pcm: FloatArray, bins: Int = 128): List<Float> {
        if (pcm.isEmpty()) return emptyList()
        val peaks = FloatArray(bins)
        for (bin in 0 until bins) {
            val start = bin * pcm.size / bins
            val end = ((bin + 1) * pcm.size / bins).coerceAtMost(pcm.size)
            var peak = 0f
            for (index in start until end) {
                val sample = pcm[index].takeIf { it.isFinite() } ?: 0f
                peak = max(peak, abs(sample))
            }
            peaks[bin] = peak
        }
        val normalization = peaks.maxOrNull()?.coerceAtLeast(1e-6f) ?: 1f
        return peaks.map { (it / normalization).coerceIn(0f, 1f) }
    }
}
