package com.mixmasterdj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.exp

class BeatGridAnalyzerTest {
    @Test
    fun detects120BpmClickTrack() {
        val result = analyzeClicks(bpm = 120.0, phaseSeconds = 0.17)
        assertNotNull(result)
        assertEquals(120.0, result!!.bpm, 1.5)
        assertEquals(0.17, result.grid.firstDownbeatSeconds, 0.06)
        assertEquals(4, result.grid.beatsPerBar)
    }

    @Test
    fun detects100BpmClickTrack() {
        val result = analyzeClicks(bpm = 100.0, phaseSeconds = 0.23)
        assertNotNull(result)
        assertEquals(100.0, result!!.bpm, 1.5)
    }

    @Test
    fun distinguishes60BpmFrom120BpmDoubleTempo() {
        val result = analyzeClicks(bpm = 60.0, phaseSeconds = 0.11)
        assertNotNull(result)
        assertEquals(60.0, result!!.bpm, 1.5)
    }

    @Test
    fun detectsTrackSpecificTemposAcrossTheSupportedRange() {
        listOf(45.0, 75.0, 128.0, 200.0).forEach { expectedBpm ->
            val result = analyzeClicks(bpm = expectedBpm, phaseSeconds = 0.21)
            assertNotNull("Expected a BPM result for $expectedBpm BPM", result)
            assertEquals(expectedBpm, result!!.bpm, 1.5)
        }
    }

    @Test
    fun detectsKickTempoWithoutCountingEveryHiHatSubdivision() {
        val sampleRate = 10_000
        val bpm = 100.0
        val durationSeconds = 20.0
        val samples = FloatArray((sampleRate * durationSeconds).toInt())
        val beatPeriod = 60.0 / bpm
        var beatTime = 0.13
        var beat = 0
        while (beatTime < durationSeconds) {
            val kickStart = (beatTime * sampleRate).toInt()
            for (i in 0 until sampleRate / 12) {
                val index = kickStart + i
                if (index < samples.size) {
                    val envelope = kotlin.math.exp(-i / 95.0)
                    samples[index] += (0.85 * envelope * kotlin.math.sin(2.0 * Math.PI * 58.0 * i / sampleRate)).toFloat()
                }
            }
            if (beat % 2 == 1) {
                val snareStart = kickStart
                for (i in 0 until sampleRate / 30) {
                    val index = snareStart + i
                    if (index < samples.size) {
                        samples[index] += (0.20 * kotlin.math.exp(-i / 24.0) *
                            kotlin.math.sin(2.0 * Math.PI * 190.0 * i / sampleRate)).toFloat()
                    }
                }
            }
            // Quiet eighth-note hi-hats should not turn a 100 BPM track into 200 BPM.
            val hatTime = beatTime + beatPeriod / 2.0
            val hatStart = (hatTime * sampleRate).toInt()
            for (i in 0 until sampleRate / 250) {
                val index = hatStart + i
                if (index < samples.size) {
                    val noise = if ((i * 17 + beat * 13) % 7 < 3) 1.0 else -1.0
                    samples[index] += (0.045 * noise * kotlin.math.exp(-i / 8.0)).toFloat()
                }
            }
            beatTime += beatPeriod
            beat++
        }
        val result = BeatGridAnalyzer.analyze(samples, sampleRate)
        assertNotNull("Expected BPM for kick/snare/hi-hat test track", result)
        assertEquals(100.0, result!!.bpm, 3.0)
    }

    @Test
    fun waveformPreviewContainsNormalizedPeaks() {
        val result = analyzeClicks(bpm = 120.0, phaseSeconds = 0.17)
        assertNotNull(result)
        assertEquals(128, result!!.waveformPeaks.size)
        assertEquals(1.0f, result.waveformPeaks.maxOrNull()!!, 0.0001f)
        result.waveformPeaks.forEach { peak ->
            assertTrue(peak in 0f..1f)
        }
    }

    @Test
    fun rejectsSilenceInsteadOfInventingTempo() {
        val silence = FloatArray(10_000 * 12)
        assertNull(BeatGridAnalyzer.analyze(silence, 10_000))
    }

    private fun analyzeClicks(bpm: Double, phaseSeconds: Double): BeatGridAnalyzer.Result? {
        val sampleRate = 10_000
        val durationSeconds = 16.0
        val samples = FloatArray((sampleRate * durationSeconds).toInt())
        val beatPeriod = 60.0 / bpm
        var beatTime = phaseSeconds
        while (beatTime < durationSeconds) {
            val start = (beatTime * sampleRate).toInt()
            for (i in 0 until 350) {
                val index = start + i
                if (index < samples.size) {
                    samples[index] += (0.9 * exp(-i / 45.0)).toFloat()
                }
            }
            beatTime += beatPeriod
        }
        return BeatGridAnalyzer.analyze(samples, sampleRate)
    }
}
