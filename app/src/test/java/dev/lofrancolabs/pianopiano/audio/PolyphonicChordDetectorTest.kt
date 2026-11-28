package dev.lofrancolabs.pianopiano.audio

import dev.lofrancolabs.pianopiano.model.MidiUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class PolyphonicChordDetectorTest {

    private val sampleRate = 48_000
    private val detector = PolyphonicChordDetector(sampleRate = sampleRate)

    private fun synthPianoNote(midi: Int, t: Double, amp: Double): Double {
        val f0 = MidiUtils.midiToFrequency(midi)
        return amp * (
            1.0 * sin(2.0 * PI * f0 * t) +
                0.42 * sin(2.0 * PI * f0 * 2.0 * t) +
                0.20 * sin(2.0 * PI * f0 * 3.0 * t)
            )
    }

    @Test
    fun detectsSingleNoteWithoutPhantomOctaveGhosts() {
        val buffer = FloatArray(detector.windowSize) { idx ->
            val t = idx.toDouble() / sampleRate
            synthPianoNote(60, t, 0.20).toFloat()
        }
        val detected = detector.detectChords(buffer, maxNotes = 2)
        assertEquals(1, detected.size)
        assertEquals(60, detected[0].midiNote)
    }

    @Test
    fun detectsSimultaneousThirdsFifthsAndOctaveDyads() {
        val dyads = listOf(
            48 to 64, // C3 + E4
            53 to 69, // F3 + A4
            55 to 62, // G3 + D4
            48 to 60  // C3 + C4 octave dyad
        )
        for ((lowMidi, highMidi) in dyads) {
            val buffer = FloatArray(detector.windowSize) { idx ->
                val t = idx.toDouble() / sampleRate
                (synthPianoNote(lowMidi, t, 0.14) + synthPianoNote(highMidi, t, 0.14)).toFloat()
            }
            val detected = detector.detectChords(buffer, maxNotes = 2)
            assertEquals(
                "Expected dyad ($lowMidi, $highMidi), got ${detected.map { it.midiNote }}",
                listOf(lowMidi, highMidi),
                detected.map { it.midiNote }
            )
        }
    }

    @Test
    fun silenceReturnsEmptyList() {
        val silence = FloatArray(detector.windowSize)
        assertTrue(detector.detectChords(silence).isEmpty())
    }

    @Test
    fun resolvesEveryLeftHandSemitoneWithoutAdjacentBleedOrOctaveGhosts() {
        val inharmonicity = 0.00028
        for (midi in 48..60) {
            val f0 = MidiUtils.midiToFrequency(midi)
            val buffer = FloatArray(detector.windowSize) { idx ->
                val t = idx.toDouble() / sampleRate
                // Realistic upright piano bass: 2nd & 3rd harmonics much stronger than fundamental
                val h1 = 0.14 * sin(2.0 * PI * f0 * t)
                val h2 = 1.00 * sin(2.0 * PI * f0 * 2.0 * kotlin.math.sqrt(1.0 + 4.0 * inharmonicity) * t)
                val h3 = 0.68 * sin(2.0 * PI * f0 * 3.0 * kotlin.math.sqrt(1.0 + 9.0 * inharmonicity) * t)
                val h4 = 0.44 * sin(2.0 * PI * f0 * 4.0 * kotlin.math.sqrt(1.0 + 16.0 * inharmonicity) * t)
                val h5 = 0.24 * sin(2.0 * PI * f0 * 5.0 * kotlin.math.sqrt(1.0 + 25.0 * inharmonicity) * t)
                (0.18 * (h1 + h2 + h3 + h4 + h5)).toFloat()
            }
            val detected = detector.detectChords(buffer, maxNotes = 2)
            assertEquals(
                "Expected single MIDI $midi without octave ghost or semitone bleed, got ${detected.map { it.midiNote }}",
                listOf(midi),
                detected.map { it.midiNote }
            )
        }
    }

    @Test
    fun detectsTwelfthAndCloseRegisterTwoHandDyads() {
        val dyads = listOf(
            48 to 67, // C3 + G4 (twelfth: G4 coincides with 3*f_C3!)
            50 to 65, // D3 + F4 (D3 sits between legacy 48kHz bins)
            52 to 67, // E3 + G4
            48 to 55  // C3 + G3 (bass fifth)
        )
        for ((lowMidi, highMidi) in dyads) {
            val buffer = FloatArray(detector.windowSize) { idx ->
                val t = idx.toDouble() / sampleRate
                (synthPianoNote(lowMidi, t, 0.15) + synthPianoNote(highMidi, t, 0.15)).toFloat()
            }
            val detected = detector.detectChords(buffer, maxNotes = 2)
            assertEquals(
                "Expected dyad ($lowMidi, $highMidi), got ${detected.map { it.midiNote }}",
                listOf(lowMidi, highMidi),
                detected.map { it.midiNote }
            )
        }
    }
}
