package dev.lofrancolabs.pianopiano.audio

import dev.lofrancolabs.pianopiano.model.MidiUtils
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * High-resolution allocation-free Multi-F0 piano chord detector across C2 (36) .. C6 (84):
 * - Decimates 48 kHz audio by 4x (to 12 kHz after 5-tap anti-alias low-pass) and zero-pads into a
 *   4096-point Radix-2 FFT for 2.93 Hz/bin resolution (separating even C3 -> C#3 by ~2.7 bins).
 * - Supports post-onset variable-length slicing ([validSamples]) so pre-onset audio and hammer
 *   transients never contaminate the chord spectrum.
 * - Uses Klapuri-style smooth spectral-envelope harmonic subtraction across exact Hann mainlobe
 *   shapes so weak-fundamental acoustic bass notes produce zero octave ghosts while genuine
 *   octave (C3+C4) and twelfth (C3+G4) dyads remain cleanly separable.
 */
class PolyphonicChordDetector(
    private val sampleRate: Int = 48_000,
    val windowSize: Int = 4096
) {
    private val decimation: Int = if (sampleRate >= 44_100) 4 else 1
    private val effectiveSampleRate: Float = sampleRate.toFloat() / decimation.toFloat()
    private val fftSize: Int = 4096
    private val log2N: Int = Integer.numberOfTrailingZeros(fftSize)
    private val halfFft: Int = fftSize / 2
    private val binHz: Float = effectiveSampleRate / fftSize.toFloat()
    private val maxBin: Int = min((5_200f / binHz).toInt(), halfFft - 2)
    private val floorStartBin: Int = max(4, (60f / binHz).toInt())
    private val floorEndBin: Int = min((1_800f / binHz).toInt(), maxBin)

    private val bitRev = IntArray(fftSize) { i ->
        Integer.reverse(i) ushr (32 - log2N)
    }
    private val cosTable = FloatArray(halfFft) { k ->
        cos(2.0 * PI * k / fftSize).toFloat()
    }
    private val sinTable = FloatArray(halfFft) { k ->
        sin(2.0 * PI * k / fftSize).toFloat()
    }

    private val decBuffer = FloatArray(windowSize / decimation + 4)
    private val timeFrame = FloatArray(fftSize)
    private val real = FloatArray(fftSize)
    private val imag = FloatArray(fftSize)
    private val mag = FloatArray(maxBin + 2)
    private val residualMag = FloatArray(maxBin + 2)
    private val floorScratch = FloatArray((floorEndBin - floorStartBin + 1).coerceAtLeast(1))

    private val pickedMidis = IntArray(6)
    private val rawScores = FloatArray(128)
    private val oddRatios = FloatArray(128)
    private val candM1 = FloatArray(128)
    private val bestPartials = FloatArray(HARMONICS_TO_PEEL + 2)
    private val bestPartialBins = FloatArray(HARMONICS_TO_PEEL + 2)

    init {
        require(windowSize > 0 && (windowSize and (windowSize - 1)) == 0) {
            "windowSize must be a power of 2, got $windowSize"
        }
    }

    fun detectChords(
        samples: FloatArray,
        maxNotes: Int = 2,
        minRms: Float = 0.0015f,
        validSamples: Int = windowSize
    ): List<PitchEstimate> {
        val minSlice = min(1536, windowSize)
        val maxSlice = min(windowSize, samples.size)
        if (maxSlice < minSlice) return emptyList()
        val sliceLen = validSamples.coerceIn(minSlice, maxSlice)
        val startOffset = samples.size - sliceLen
        val cappedMaxNotes = maxNotes.coerceIn(1, pickedMidis.size)

        var sum = 0.0
        var sumSq = 0.0
        for (i in 0 until sliceLen) {
            val s = samples[startOffset + i].toDouble()
            sum += s
            sumSq += s * s
        }
        val rms = sqrt(sumSq / sliceLen).toFloat()
        if (rms < minRms) return emptyList()

        val mean = (sum / sliceLen).toFloat()
        val decLen: Int
        var maxAbs = 0f

        if (decimation == 4) {
            decLen = sliceLen / 4
            if (decLen < 128) return emptyList()
            // 5-tap [1, 2, 2, 2, 1]/8 anti-aliasing filter before 4x decimation to 12 kHz
            for (d in 0 until decLen) {
                val center = startOffset + (d shl 2) + 1
                val i0 = max(startOffset, center - 2)
                val i1 = max(startOffset, center - 1)
                val i2 = min(startOffset + sliceLen - 1, center)
                val i3 = min(startOffset + sliceLen - 1, center + 1)
                val i4 = min(startOffset + sliceLen - 1, center + 2)
                val v = 0.125f * (samples[i0] - mean) +
                    0.25f * (samples[i1] - mean) +
                    0.25f * (samples[i2] - mean) +
                    0.25f * (samples[i3] - mean) +
                    0.125f * (samples[i4] - mean)
                decBuffer[d] = v
                val a = abs(v)
                if (a > maxAbs) maxAbs = a
            }
        } else {
            decLen = sliceLen
            for (d in 0 until decLen) {
                val v = samples[startOffset + d] - mean
                decBuffer[d] = v
                val a = abs(v)
                if (a > maxAbs) maxAbs = a
            }
        }

        if (maxAbs < 1e-6f) return emptyList()

        // Apply exact-length Hann window and zero-pad remainder of 4096-point FFT buffer
        val invPeak = 1f / maxAbs
        val winStep = (2.0 * PI) / (decLen - 1).coerceAtLeast(1)
        val cosStep = cos(winStep)
        val sinStep = sin(winStep)
        var curCos = 1.0
        var curSin = 0.0
        val activeTimeLen = min(decLen, fftSize)
        for (i in 0 until activeTimeLen) {
            val hann = (0.5 * (1.0 - curCos)).toFloat()
            timeFrame[i] = decBuffer[i] * invPeak * hann
            val nextCos = curCos * cosStep - curSin * sinStep
            val nextSin = curSin * cosStep + curCos * sinStep
            curCos = nextCos
            curSin = nextSin
        }
        for (i in activeTimeLen until fftSize) {
            timeFrame[i] = 0f
        }

        for (i in 0 until fftSize) {
            real[i] = timeFrame[bitRev[i]]
            imag[i] = 0f
        }

        // Iterative in-place Radix-2 Cooley-Tukey FFT
        var halfSize = 1
        while (halfSize < fftSize) {
            val step = halfSize shl 1
            val tableStep = halfFft / halfSize
            var base = 0
            while (base < fftSize) {
                var tableIdx = 0
                for (j in 0 until halfSize) {
                    val idx1 = base + j
                    val idx2 = idx1 + halfSize
                    val c = cosTable[tableIdx]
                    val s = sinTable[tableIdx]
                    val r2 = real[idx2]
                    val i2 = imag[idx2]
                    val tr = r2 * c + i2 * s
                    val ti = i2 * c - r2 * s
                    real[idx2] = real[idx1] - tr
                    imag[idx2] = imag[idx1] - ti
                    real[idx1] += tr
                    imag[idx1] += ti
                    tableIdx += tableStep
                }
                base += step
            }
            halfSize = step
        }

        val scale = 2f / activeTimeLen.toFloat()
        var peakMag = 0f
        for (b in 0..maxBin) {
            val re = real[b]
            val im = imag[b]
            val m = sqrt(re * re + im * im) * scale
            mag[b] = m
            if (b >= floorStartBin && m > peakMag) {
                peakMag = m
            }
        }
        mag[maxBin + 1] = 0f
        if (peakMag <= 1e-5f) return emptyList()

        val floorCount = (floorEndBin - floorStartBin + 1).coerceAtLeast(1)
        for (i in 0 until floorCount) {
            floorScratch[i] = mag[floorStartBin + i]
        }
        floorScratch.sort(0, floorCount)
        val noiseFloor = max(floorScratch[(floorCount * 45) / 100], 1e-5f)

        System.arraycopy(mag, 0, residualMag, 0, maxBin + 2)
        val zFactor = (fftSize.toFloat() / activeTimeLen.toFloat()).coerceAtLeast(1f)

        val result = ArrayList<PitchEstimate>(cappedMaxNotes)
        var pickedCount = 0
        var firstScore = 0f

        for (pass in 0 until cappedMaxNotes) {
            rawScores.fill(0f)
            oddRatios.fill(0f)
            candM1.fill(0f)

            for (midi in MIN_MIDI..MAX_MIDI) {
                var tooClose = false
                for (p in 0 until pickedCount) {
                    if (abs(pickedMidis[p] - midi) <= 1) {
                        tooClose = true
                        break
                    }
                }
                if (tooClose) continue

                val f0 = MidiUtils.midiToFrequency(midi).toFloat()
                val m1 = localHarmonicPeak(residualMag, f0 / binHz, zFactor)
                val m3 = localHarmonicPeak(residualMag, stretchedBin(f0, 3), zFactor)

                // Subharmonic ghost guard: require either clear f0 OR attenuated f0 backed by real 3*f0
                val hasStrongFundamental = m1 >= max(noiseFloor * 3.2f, peakMag * 0.045f)
                val hasWeakFundamentalWithOddPartial =
                    m1 >= max(noiseFloor * 2.0f, peakMag * 0.018f) &&
                        m3 >= max(noiseFloor * 3.5f, peakMag * 0.065f)
                if (!hasStrongFundamental && !hasWeakFundamentalWithOddPartial) continue

                val m2 = localHarmonicPeak(residualMag, stretchedBin(f0, 2), zFactor)
                val m4 = localHarmonicPeak(residualMag, stretchedBin(f0, 4), zFactor)
                val m5 = localHarmonicPeak(residualMag, stretchedBin(f0, 5), zFactor)
                val m6 = localHarmonicPeak(residualMag, stretchedBin(f0, 6), zFactor)

                val score = 1.00f * m1 +
                    0.76f * m2 +
                    0.58f * m3 +
                    0.44f * m4 +
                    0.32f * m5 +
                    0.22f * m6
                rawScores[midi] = score
                candM1[midi] = max(m1, m2 * 0.65f)
                val oddSum = m1 + m3 + m5
                val evenSum = m2 + m4 + m6 + 1e-6f
                oddRatios[midi] = oddSum / evenSum
            }

            // Prefer true lower fundamentals before overtones so Pass 0 peels the bass root first,
            // letting Klapuri smooth subtraction cleanly decide if an octave/twelfth partner also exists.
            var bestMidi = -1
            var bestEffectiveScore = 0f
            for (midi in MIN_MIDI..MAX_MIDI) {
                var eff = rawScores[midi]
                if (eff <= 0f) continue
                if (midi - 12 >= MIN_MIDI && rawScores[midi - 12] > eff * 0.55f && oddRatios[midi - 12] >= 0.14f) {
                    eff *= 0.68f
                }
                if (midi - 19 >= MIN_MIDI && rawScores[midi - 19] > eff * 0.55f && oddRatios[midi - 19] >= 0.14f) {
                    eff *= 0.72f
                }
                if (eff > bestEffectiveScore) {
                    bestEffectiveScore = eff
                    bestMidi = midi
                }
            }

            if (bestMidi < 0) break
            val chosenRawScore = rawScores[bestMidi]
            if (chosenRawScore < noiseFloor * 5.5f) break
            if (pass > 0 && chosenRawScore < firstScore * 0.23f) break

            if (pass == 0) {
                firstScore = chosenRawScore
            }
            pickedMidis[pickedCount++] = bestMidi

            val f0 = MidiUtils.midiToFrequency(bestMidi).toFloat()
            bestPartials.fill(0f)
            bestPartialBins.fill(0f)
            for (h in 1..(HARMONICS_TO_PEEL + 1)) {
                val targetBin = stretchedBin(f0, h)
                if (targetBin > maxBin - 1) break
                val peakPos = findLocalPeakBin(residualMag, targetBin, zFactor)
                if (peakPos > 0f) {
                    bestPartialBins[h] = peakPos
                    bestPartials[h] = parabolicAt(residualMag, peakPos)
                } else {
                    bestPartialBins[h] = targetBin
                    bestPartials[h] = 0f
                }
            }

            val refinedFreq = if (bestPartialBins[1] > 1f && bestPartials[1] > noiseFloor * 2f) {
                bestPartialBins[1] * binHz
            } else {
                f0
            }
            val conf = (1f - noiseFloor / max(candM1[bestMidi], noiseFloor)).coerceIn(0.55f, 0.99f)
            result.add(PitchEstimate(frequencyHz = refinedFreq, midiNote = bestMidi, confidence = conf))

            // Klapuri smooth-envelope harmonic subtraction across analytical Hann mainlobe
            val p1 = bestPartials[1]
            for (h in 1..HARMONICS_TO_PEEL) {
                val actualPeak = bestPartials[h]
                if (actualPeak <= 0f) continue

                val peelAmp = if (h == 1) {
                    actualPeak
                } else {
                    val prevP = bestPartials[h - 1]
                    val nextP = bestPartials[h + 1]
                    var smoothBound = max(
                        p1 * BASE_HARMONIC_DECAY[h],
                        0.5f * (prevP + nextP) * 1.38f
                    )
                    // Handle acoustic bass rolloff where p1 is attenuated below p2..p4
                    if (h == 2 && nextP > p1 && bestPartials[4] > nextP * 0.30f) {
                        val slope = (nextP / max(bestPartials[4], nextP * 0.45f)).coerceIn(1.0f, 1.70f)
                        smoothBound = max(smoothBound, nextP * slope)
                    }
                    min(actualPeak, smoothBound)
                }

                peelHannLobe(residualMag, bestPartialBins[h], peelAmp, zFactor)
            }
        }

        result.sortBy { it.midiNote }
        return result
    }

    private fun stretchedBin(f0: Float, harmonic: Int): Float {
        val h = harmonic.toFloat()
        val fh = f0 * h * sqrt(1f + PIANO_INHARMONICITY * h * h)
        return fh / binHz
    }

    private fun localHarmonicPeak(spectrum: FloatArray, exactBin: Float, zFactor: Float): Float {
        val peakBin = findLocalPeakBin(spectrum, exactBin, zFactor)
        if (peakBin <= 0f) return 0f
        return parabolicAt(spectrum, peakBin)
    }

    private fun findLocalPeakBin(spectrum: FloatArray, exactBin: Float, @Suppress("UNUSED_PARAMETER") zFactor: Float): Float {
        if (exactBin < 2f || exactBin > maxBin - 1) return -1f
        // Allow +-2.5% (~43 cents) around expected harmonic without bleeding into adjacent semitones
        val searchRadius = max(2, (exactBin * 0.025f).roundToInt())
        val lo = max(2, (exactBin - searchRadius).roundToInt())
        val hi = min(maxBin - 1, (exactBin + searchRadius).roundToInt())
        if (lo > hi) return -1f

        var bestBin = -1
        var bestVal = 0f
        for (b in lo..hi) {
            val v = spectrum[b]
            if (v > bestVal && v >= spectrum[b - 1] && v >= spectrum[b + 1]) {
                bestVal = v
                bestBin = b
            }
        }
        if (bestBin < 0) return -1f

        // Refine peak position parabolically and verify it lies within +-42 cents of exactBin
        val s0 = spectrum[bestBin - 1]
        val s1 = spectrum[bestBin]
        val s2 = spectrum[bestBin + 1]
        val denom = 2f * (s0 - 2f * s1 + s2)
        val frac = if (abs(denom) > 1e-7f) ((s0 - s2) / denom).coerceIn(-0.5f, 0.5f) else 0f
        val refinedBin = bestBin + frac
        val maxAllowedBinDrift = max(0.85f, exactBin * 0.024f)
        if (abs(refinedBin - exactBin) > maxAllowedBinDrift) return -1f
        return refinedBin
    }

    private fun parabolicAt(spectrum: FloatArray, refinedBin: Float): Float {
        val b = refinedBin.roundToInt().coerceIn(1, maxBin - 1)
        val s0 = spectrum[b - 1]
        val s1 = spectrum[b]
        val s2 = spectrum[b + 1]
        val denom = 2f * (s0 - 2f * s1 + s2)
        val delta = if (abs(denom) > 1e-7f) ((s0 - s2) / denom).coerceIn(-0.5f, 0.5f) else 0f
        return max(s1, s1 - 0.25f * (s0 - s2) * delta)
    }

    private fun peelHannLobe(spectrum: FloatArray, centerBin: Float, peakAmp: Float, zFactor: Float) {
        if (centerBin <= 0f || peakAmp <= 0f) return
        val halfWidth = ceil(1.85f * zFactor).toInt().coerceAtLeast(2)
        val startB = max(1, (centerBin - halfWidth).toInt())
        val endB = min(maxBin, ceil(centerBin + halfWidth).toInt())
        for (b in startB..endB) {
            val u = abs(b - centerBin) / zFactor
            val w = hannMainlobeWeight(u)
            if (w > 0f) {
                spectrum[b] = (spectrum[b] - peakAmp * w * 1.04f).coerceAtLeast(0f)
            }
        }
    }

    private fun hannMainlobeWeight(u: Float): Float {
        if (u >= 2.0f) return 0f
        if (u < 1e-4f) return 1f
        if (abs(u - 1.0f) < 1e-3f) return 0.5f
        val piU = PI * u.toDouble()
        val sinc = sin(piU) / piU
        val hannShape = sinc / (1.0 - u.toDouble() * u.toDouble())
        return hannShape.toFloat().coerceIn(0f, 1f)
    }

    companion object {
        private const val MIN_MIDI = 36 // C2 (65.4 Hz)
        private const val MAX_MIDI = 84 // C6 (1046.5 Hz)
        private const val HARMONICS_TO_PEEL = 8
        private const val PIANO_INHARMONICITY = 0.00018f
        private val BASE_HARMONIC_DECAY = floatArrayOf(
            0f, 1.00f, 0.60f, 0.38f, 0.24f, 0.16f, 0.11f, 0.08f, 0.05f
        )
    }
}
