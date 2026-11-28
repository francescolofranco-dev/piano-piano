package dev.lofrancolabs.pianopiano.audio

import dev.lofrancolabs.pianopiano.model.MidiUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

class YinPitchDetectorTest {

    private val sampleRate = 48_000
    private val detector = YinPitchDetector(sampleRate = sampleRate, windowSize = 2048)

    @Test
    fun detectsPianoHarmonicWaveformsAcrossC3ToC5() {
        val testMidis = listOf(48, 60, 62, 64, 65, 67, 69, 72)
        for (midi in testMidis) {
            val f0 = MidiUtils.midiToFrequency(midi)
            val buffer = FloatArray(detector.windowSize) { idx ->
                val t = idx.toDouble() / sampleRate
                val env = exp(-t * 2.5)
                val harmonic1 = 1.0 * sin(2.0 * PI * f0 * t)
                val harmonic2 = 0.45 * sin(2.0 * PI * f0 * 2.0 * t)
                val harmonic3 = 0.22 * sin(2.0 * PI * f0 * 3.0 * t)
                val harmonic4 = 0.10 * sin(2.0 * PI * f0 * 4.0 * t)
                (0.25 * env * (harmonic1 + harmonic2 + harmonic3 + harmonic4)).toFloat()
            }

            val result = detector.detect(buffer)
            assertNotNull("Expected pitch for MIDI $midi", result)
            assertEquals("Expected MIDI $midi", midi, result!!.midiNote)
            assertTrue("Expected high confidence for MIDI $midi, got ${result.confidence}", result.confidence > 0.7f)
        }
    }

    @Test
    fun detectsQuietPianoWaveform() {
        val f0 = MidiUtils.midiToFrequency(60)
        // Peak ~0.004 (~ -48 dBFS, RMS ~0.0028) - typical unamplified acoustic distance
        val quietBuffer = FloatArray(detector.windowSize) { idx ->
            val t = idx.toDouble() / sampleRate
            (0.004 * (sin(2.0 * PI * f0 * t) + 0.3 * sin(2.0 * PI * f0 * 2.0 * t))).toFloat()
        }
        val result = detector.detect(quietBuffer)
        assertNotNull("Expected YIN to detect quiet C4 waveform", result)
        assertEquals(60, result!!.midiNote)
    }

    @Test
    fun prefersFundamentalOverStrongSecondHarmonic() {
        val fC4 = MidiUtils.midiToFrequency(60)
        // Attenuated fundamental + dominant 2nd harmonic (common on mobile phone mics)
        val c4SecondHarmonic = FloatArray(detector.windowSize) { idx ->
            val t = idx.toDouble() / sampleRate
            (0.08 * (0.22 * sin(2.0 * PI * fC4 * t) + 1.0 * sin(2.0 * PI * fC4 * 2.0 * t))).toFloat()
        }
        val c4Result = detector.detect(c4SecondHarmonic)
        assertNotNull("Expected YIN to detect C4 despite dominant 2nd harmonic", c4Result)
        assertEquals(60, c4Result!!.midiNote)

        // Attenuated fundamental + dominant 3rd harmonic
        val c4ThirdHarmonic = FloatArray(detector.windowSize) { idx ->
            val t = idx.toDouble() / sampleRate
            (0.08 * (0.22 * sin(2.0 * PI * fC4 * t) + 1.0 * sin(2.0 * PI * fC4 * 3.0 * t))).toFloat()
        }
        val c4ThirdResult = detector.detect(c4ThirdHarmonic)
        assertNotNull("Expected YIN to detect C4 despite dominant 3rd harmonic", c4ThirdResult)
        assertEquals(60, c4ThirdResult!!.midiNote)

        val fC5 = MidiUtils.midiToFrequency(72)
        val c5Buffer = FloatArray(detector.windowSize) { idx ->
            val t = idx.toDouble() / sampleRate
            (0.08 * (sin(2.0 * PI * fC5 * t) + 0.3 * sin(2.0 * PI * fC5 * 2.0 * t))).toFloat()
        }
        val c5Result = detector.detect(c5Buffer)
        assertNotNull("Expected clean C5 not to drop down an octave", c5Result)
        assertEquals(72, c5Result!!.midiNote)
    }

    @Test
    fun rejectsHighFrequencyAbovePianoRange() {
        val highFreqBuffer = FloatArray(detector.windowSize) { idx ->
            val t = idx.toDouble() / sampleRate
            (0.15 * sin(2.0 * PI * 1600.0 * t)).toFloat()
        }
        assertNull("Expected 1600 Hz transient above practice range to be ignored", detector.detect(highFreqBuffer))
    }

    @Test
    fun silenceReturnsNull() {
        val silence = FloatArray(detector.windowSize) { 0f }
        assertNull(detector.detect(silence))
    }

    @Test
    fun detectsCloseRangeAcousticPianoWithWeakFundamentalInharmonicityAndThump() {
        val fullDetector = YinPitchDetector(sampleRate = sampleRate) // 3072-sample default
        val preFilter = AudioPreFilter(sampleRate = sampleRate)
        val testMidis = listOf(36, 43, 48, 50, 52, 53, 55, 57, 59, 60, 64, 67, 72, 76, 84)

        for (midi in testMidis) {
            preFilter.reset()
            val f0 = MidiUtils.midiToFrequency(midi)
            val inharmonicity = 0.00032
            // Feed 4096 samples so preFilter settles and detector reads latest 3072 samples
            val buffer = FloatArray(4096) { idx ->
                val t = idx.toDouble() / sampleRate
                val env = exp(-t * 2.2)
                // Attenuated fundamental (-19 dB vs 2nd harmonic) + unison trichord beating + cabinet thump
                val f1a = f0 * 0.9993
                val f1b = f0 * 1.0007
                val h1 = 0.055 * (sin(2.0 * PI * f1a * t) + sin(2.0 * PI * f1b * t))
                val h2 = 1.00 * sin(2.0 * PI * f0 * 2.0 * kotlin.math.sqrt(1.0 + 4.0 * inharmonicity) * t)
                val h3 = 0.66 * sin(2.0 * PI * f0 * 3.0 * kotlin.math.sqrt(1.0 + 9.0 * inharmonicity) * t)
                val h4 = 0.40 * sin(2.0 * PI * f0 * 4.0 * kotlin.math.sqrt(1.0 + 16.0 * inharmonicity) * t)
                val thump = 0.18 * sin(2.0 * PI * 24.0 * t)
                (0.22 * env * (h1 + h2 + h3 + h4) + thump).toFloat()
            }
            preFilter.processInPlace(buffer, buffer.size, gain = 2.0f)

            val result = fullDetector.detect(buffer)
            assertNotNull("Expected acoustic piano note detection for MIDI $midi", result)
            assertEquals("Expected exact MIDI $midi without octave error", midi, result!!.midiNote)
            val centsError = kotlin.math.abs(1200.0 * kotlin.math.ln(result.frequencyHz / f0) / kotlin.math.ln(2.0))
            assertTrue("Expected tuner-grade precision (< 15 cents) for MIDI $midi, got $centsError cents", centsError < 15.0)
        }
    }
}
