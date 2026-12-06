package dev.lofrancolabs.pianopiano.audio

import dev.lofrancolabs.pianopiano.model.MidiUtils
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class PianoSynthesizerTest {

    private val sampleRate = 48_000
    private val blockFrames = 256

    private fun renderRange(
        synth: PianoSynthesizer,
        startMs: Long,
        endMs: Long
    ): FloatArray {
        val totalSamples = ((endMs - startMs) * sampleRate / 1000L).toInt()
        val out = FloatArray(totalSamples)
        val block = FloatArray(blockFrames)
        var written = 0
        while (written < totalSamples) {
            val blockStartNanos = startMs * 1_000_000L + AudioFrameClock.framesToNanos(written.toLong(), sampleRate)
            synth.renderBlock(block, blockStartNanos)
            val toCopy = minOf(blockFrames, totalSamples - written)
            System.arraycopy(block, 0, out, written, toCopy)
            written += toCopy
        }
        return out
    }

    private fun rms(samples: FloatArray, fromIdx: Int = 0, toIdx: Int = samples.size): Float {
        if (toIdx <= fromIdx) return 0f
        var sumSq = 0.0
        for (i in fromIdx until toIdx) {
            val s = samples[i].toDouble()
            sumSq += s * s
        }
        return sqrt(sumSq / (toIdx - fromIdx)).toFloat()
    }

    private fun goertzelRmsAmplitude(samples: FloatArray, freqHz: Double): Float {
        val n = samples.size
        if (n == 0) return 0f
        val omega = 2.0 * PI * freqHz / sampleRate
        val coeff = 2.0 * cos(omega)
        var sPrev = 0.0
        var sPrev2 = 0.0
        for (i in 0 until n) {
            val s = samples[i] + coeff * sPrev - sPrev2
            sPrev2 = sPrev
            sPrev = s
        }
        val real = sPrev - sPrev2 * cos(omega)
        val imag = sPrev2 * sin(omega)
        val mag = sqrt(real * real + imag * imag) / (n / 2.0)
        // RMS of a sinusoid with peak `mag` is mag / sqrt(2)
        return (mag / sqrt(2.0)).toFloat()
    }

    @Test
    fun repeatedSameMidiNote_isNotSilencedByClockJitter() {
        var calls = 0
        val synth = PianoSynthesizer(
            clockOffsetNanosProvider = { (calls++) * 5_000L },
            autoStart = false
        )

        synth.scheduleNoteOn(48, 1000L)
        synth.scheduleNoteOff(48, 2000L)
        synth.scheduleNoteOn(48, 2000L)
        synth.scheduleNoteOff(48, 3000L)

        val rendered = renderRange(synth, startMs = 1000L, endMs = 2600L)
        // Window 2100ms..2500ms corresponds to 1100ms..1500ms into rendered buffer
        val fromSample = (1100L * sampleRate / 1000L).toInt()
        val toSample = (1500L * sampleRate / 1000L).toInt()
        val windowRms = rms(rendered, fromSample, toSample)

        assertTrue(
            "Expected second C3 note to remain audible despite clock jitter, got RMS=$windowRms",
            windowRms > 0.05f
        )
    }

    @Test
    fun leftHandBassNote_hasAudibleUpperHarmonics() {
        val synth = PianoSynthesizer(
            clockOffsetNanosProvider = { 0L },
            autoStart = false
        )

        synth.scheduleNoteOn(48, 1000L)
        synth.scheduleNoteOff(48, 2000L)

        val rendered = renderRange(synth, startMs = 1000L, endMs = 1500L)
        val overallRms = rms(rendered)
        assertTrue("Expected strong overall RMS for C3, got $overallRms", overallRms > 0.08f)

        val f0 = MidiUtils.midiToFrequency(48)
        val h2 = goertzelRmsAmplitude(rendered, f0 * 2.0)
        val h3 = goertzelRmsAmplitude(rendered, f0 * 3.0)
        val h4 = goertzelRmsAmplitude(rendered, f0 * 4.0)
        val upperHarmonicsRms = sqrt((h2 * h2 + h3 * h3 + h4 * h4).toDouble()).toFloat()

        assertTrue(
            "Expected substantial 2nd-4th harmonic energy for C3 phone-speaker audibility, got $upperHarmonicsRms (h2=$h2, h3=$h3, h4=$h4)",
            upperHarmonicsRms > 0.04f
        )
    }

    @Test
    fun overlappingSameMidiNote_keepsSustainingVoiceAlive() {
        val synth = PianoSynthesizer(
            clockOffsetNanosProvider = { 0L },
            autoStart = false
        )

        synth.scheduleNoteOn(60, 1000L)
        synth.scheduleNoteOff(60, 3000L)
        synth.scheduleNoteOn(60, 1000L)
        synth.scheduleNoteOff(60, 1500L)

        val rendered = renderRange(synth, startMs = 1000L, endMs = 2000L)
        // Window 1700ms..2000ms corresponds to 700ms..1000ms into rendered buffer
        val fromSample = (700L * sampleRate / 1000L).toInt()
        val toSample = (1000L * sampleRate / 1000L).toInt()
        val sustainingRms = rms(rendered, fromSample, toSample)

        assertTrue(
            "Expected sustaining C4 voice to remain active after first noteOff, got RMS=$sustainingRms",
            sustainingRms > 0.03f
        )
    }
}
