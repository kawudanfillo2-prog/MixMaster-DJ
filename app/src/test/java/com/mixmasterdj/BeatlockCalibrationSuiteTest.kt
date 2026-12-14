package com.mixmasterdj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.exp
import kotlin.random.Random

class BeatlockCalibrationSuiteTest {
    @Test
    fun calibratedTempoRangeDetectsExpectedPulses() {
        val expectedTempos = listOf(70.0, 80.0, 90.0, 100.0, 120.0, 128.0, 140.0, 160.0)
        expectedTempos.forEach { bpm ->
            val result = analyzeClicks(bpm = bpm, phaseSeconds = 0.17, accentEvery = 4)
            assertNotNull("No tempo result for $bpm BPM", result)
            assertEquals("Incorrect BPM at $bpm BPM", bpm, result!!.bpm, 2.5)
            assertNotNull("No grid metadata at $bpm BPM", result.grid)
        }
    }

    @Test
    fun selectedDeckTempoGridRemainsConfidentOnKnownClickFixtures() {
        val expectedTempos = listOf(70.0, 80.0, 90.0, 100.0, 120.0, 128.0, 140.0, 160.0)
        expectedTempos.forEach { bpm ->
            val result = analyzeClicks(bpm = bpm, phaseSeconds = 0.17, accentEvery = 4)
            assertNotNull(result)
            assertEquals("Fixture should pass the current calibration confidence floor at $bpm BPM",
                true, result!!.grid.isUsable())
        }
    }

    @Test
    fun rejectsWhiteNoiseInsteadOfInventingBeatGrid() {
        val random = Random(731)
        val samples = FloatArray(10_000 * 16) { (random.nextFloat() * 2f - 1f) * 0.15f }
        assertNull(BeatGridAnalyzer.analyze(samples, 10_000))
    }

    private fun analyzeClicks(
        bpm: Double,
        phaseSeconds: Double,
        accentEvery: Int
    ): BeatGridAnalyzer.Result? {
        val sampleRate = 10_000
        val durationSeconds = 20.0
        val samples = FloatArray((sampleRate * durationSeconds).toInt())
        val beatPeriod = 60.0 / bpm
        var beatTime = phaseSeconds
        var beatNumber = 0
        while (beatTime < durationSeconds) {
            val start = (beatTime * sampleRate).toInt()
            val amplitude = if (beatNumber % accentEvery == 0) 1.4 else 0.75
            for (i in 0 until 350) {
                val index = start + i
                if (index < samples.size) {
                    samples[index] += (amplitude * exp(-i / 45.0)).toFloat()
                }
            }
            beatTime += beatPeriod
            beatNumber++
        }
        val random = Random(19)
        for (i in samples.indices) {
            samples[i] += (random.nextFloat() * 2f - 1f) * 0.002f
        }
        return BeatGridAnalyzer.analyze(samples, sampleRate)
    }
}
