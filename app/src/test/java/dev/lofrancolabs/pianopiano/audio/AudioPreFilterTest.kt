package dev.lofrancolabs.pianopiano.audio

import dev.lofrancolabs.pianopiano.model.MidiUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class AudioPreFilterTest {

    @Test
    fun attenuatesSubBassCabinetThumpWhilePreservingPianoRange() {
        val sampleRate = 48_000
        val filter = AudioPreFilter(sampleRate = sampleRate)
        val n = 4096

        val thump20Hz = FloatArray(n) { i ->
            (0.40 * sin(2.0 * PI * 20.0 * i / sampleRate)).toFloat()
        }
        filter.processInPlace(thump20Hz, n, gain = 1f)
        // Measure steady-state second half after biquad settles
        val thumpTailRms = YinPitchDetector.computeRms(thump20Hz, n / 2, startOffset = n / 2)
        assertTrue("Expected 20 Hz cabinet thump to be heavily attenuated, got $thumpTailRms", thumpTailRms < 0.05f)

        filter.reset()
        val fC3 = MidiUtils.midiToFrequency(48)
        val c3Tone = FloatArray(n) { i ->
            (0.25 * sin(2.0 * PI * fC3 * i / sampleRate)).toFloat()
        }
        val rawRms = YinPitchDetector.computeRms(c3Tone, n / 2, startOffset = n / 2)
        filter.processInPlace(c3Tone, n, gain = 1f)
        val filteredRms = YinPitchDetector.computeRms(c3Tone, n / 2, startOffset = n / 2)
        assertTrue("Expected C3 fundamental to pass cleanly, got $filteredRms vs $rawRms", filteredRms > rawRms * 0.92f)
    }

    @Test
    fun softLimiterPreventsCloseRangeClippingDistortionOnLoudPianoStrike() {
        val sampleRate = 48_000
        val filter = AudioPreFilter(sampleRate = sampleRate)
        val pitchDetector = YinPitchDetector(sampleRate = sampleRate)
        val polyDetector = PolyphonicChordDetector(sampleRate = sampleRate)

        val fD3 = MidiUtils.midiToFrequency(50)
        val fF4 = MidiUtils.midiToFrequency(65)
        val n = 4096

        // Simulate close-mic fortissimo dyad (raw peak > 0.55 -> * 2.4f gain > 1.3f before soft limit)
        val buffer = FloatArray(n) { i ->
            val t = i.toDouble() / sampleRate
            val thump = 0.25 * sin(2.0 * PI * 22.0 * t)
            val low = 0.30 * (0.25 * sin(2.0 * PI * fD3 * t) + 0.85 * sin(2.0 * PI * fD3 * 2.0 * t) + 0.50 * sin(2.0 * PI * fD3 * 3.0 * t))
            val high = 0.28 * (sin(2.0 * PI * fF4 * t) + 0.45 * sin(2.0 * PI * fF4 * 2.0 * t))
            (thump + low + high).toFloat()
        }

        filter.processInPlace(buffer, n, gain = 2.4f)
        for (s in buffer) {
            assertTrue("Sample exceeded [-1, 1] bounds: $s", abs(s) <= 1.0f)
        }

        val chord = polyDetector.detectChords(buffer, maxNotes = 2)
        assertEquals(listOf(50, 65), chord.map { it.midiNote })

        // Single loud close-mic note
        filter.reset()
        val fG3 = MidiUtils.midiToFrequency(55)
        val singleLoud = FloatArray(n) { i ->
            val t = i.toDouble() / sampleRate
            (0.55 * (0.20 * sin(2.0 * PI * fG3 * t) + 1.0 * sin(2.0 * PI * fG3 * 2.0 * t) + 0.60 * sin(2.0 * PI * fG3 * 3.0 * t))).toFloat()
        }
        filter.processInPlace(singleLoud, n, gain = 2.4f)
        val est = pitchDetector.detect(singleLoud)
        assertNotNull(est)
        assertEquals(55, est!!.midiNote)
    }
}
