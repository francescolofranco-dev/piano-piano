package dev.lofrancolabs.pianopiano.audio

import dev.lofrancolabs.pianopiano.model.MidiUtils
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class PitchEstimate(
    val frequencyHz: Float,
    val midiNote: Int,
    val confidence: Float
)

/**
 * Tuner-grade hybrid time/frequency monophonic pitch detector for acoustic & digital pianos
 * (~55 Hz A1 to ~1150 Hz D6):
 * - Uses anti-aliased 2x decimated YIN over up to 64 ms (3072 samples at 48 kHz) for fast,
 *   deep bass periodicity coverage down to A1 (55 Hz).
 * - Verifies candidate subharmonics (f/2, f/3, f/4) using exact Hann-windowed DFT odd/non-coincident
 *   harmonic energy so close-mic piano notes with attenuated fundamentals (-20 dB) never jump up
 *   an octave or twelfth, while clean upper notes never drop down an octave.
 * - Refines the winning period at full 48 kHz resolution with parabolic interpolation (< 1 cent).
 * - All scratch buffers are pre-allocated for zero-allocation audio-thread execution.
 */
class YinPitchDetector(
    private val sampleRate: Int = 48_000,
    val windowSize: Int = 3072,
    private val yinThreshold: Float = 0.15f,
    private val minRms: Float = 0.0012f
) {
    private val useDecimation2x: Boolean = sampleRate >= 44_100 && windowSize >= 1536
    private val decRate: Float = if (useDecimation2x) sampleRate * 0.5f else sampleRate.toFloat()
    private val maxDecLen: Int = if (useDecimation2x) windowSize / 2 else windowSize
    private val maxHalfLen: Int = maxDecLen / 2
    // Scan from ~3400 Hz downward so high-frequency transients (>1150 Hz) lock at their true period
    // and get cleanly rejected instead of aliasing onto 2*T sub-periods.
    private val minTau: Int = (decRate / 3400f).toInt().coerceAtLeast(6)
    private val maxSupportedTau: Int = (decRate / 55f).toInt().coerceAtMost(maxHalfLen - 2)

    private val normalizedBuffer = FloatArray(windowSize)
    private val decBuffer = FloatArray(maxDecLen)
    private val diffBuffer = FloatArray(maxSupportedTau + 2)
    private val cmndBuffer = FloatArray(maxSupportedTau + 2)
    private val fullLagDiff = FloatArray(7)

    fun detect(samples: FloatArray, validLength: Int = windowSize): PitchEstimate? {
        val minAllowed = min(1024, windowSize)
        val maxAllowed = min(windowSize, samples.size)
        if (maxAllowed < minAllowed) return null
        val len = validLength.coerceIn(minAllowed, maxAllowed)
        val startOffset = samples.size - len

        var sum = 0.0
        var sumSq = 0.0
        for (i in 0 until len) {
            val s = samples[startOffset + i].toDouble()
            sum += s
            sumSq += s * s
        }
        val rms = sqrt(sumSq / len).toFloat()
        if (rms < minRms) return null

        val mean = (sum / len).toFloat()
        var maxAbs = 0f
        for (i in 0 until len) {
            val centered = samples[startOffset + i] - mean
            normalizedBuffer[i] = centered
            val a = abs(centered)
            if (a > maxAbs) maxAbs = a
        }
        if (maxAbs < 1e-6f) return null

        val invPeak = 1f / maxAbs
        for (i in 0 until len) {
            normalizedBuffer[i] *= invPeak
        }

        val decimate = useDecimation2x && len >= 1536
        val activeRate: Float
        val activeLen: Int
        val workBuf: FloatArray
        if (decimate) {
            activeRate = sampleRate * 0.5f
            activeLen = len / 2
            // 3-tap [0.25, 0.50, 0.25] zero-phase anti-aliasing filter before 2x decimation
            decBuffer[0] = 0.75f * normalizedBuffer[0] + 0.25f * normalizedBuffer[1]
            val lastDec = activeLen - 1
            for (i in 1 until lastDec) {
                val src = i shl 1
                decBuffer[i] = 0.25f * normalizedBuffer[src - 1] +
                    0.50f * normalizedBuffer[src] +
                    0.25f * normalizedBuffer[src + 1]
            }
            val lastSrc = lastDec shl 1
            val nextIdx = min(len - 1, lastSrc + 1)
            decBuffer[lastDec] = 0.25f * normalizedBuffer[lastSrc - 1] +
                0.50f * normalizedBuffer[lastSrc] +
                0.25f * normalizedBuffer[nextIdx]
            workBuf = decBuffer
        } else {
            activeRate = sampleRate.toFloat()
            activeLen = len
            workBuf = normalizedBuffer
        }

        val halfLen = activeLen / 2
        val localMinTau = (activeRate / 3400f).toInt().coerceAtLeast(6)
        val localMaxTau = min((activeRate / 55f).toInt(), min(halfLen - 2, maxSupportedTau))
        if (localMaxTau <= localMinTau + 2) return null

        // Step 1: Squared difference function
        for (tau in 1..localMaxTau) {
            var diffSum = 0f
            for (i in 0 until halfLen) {
                val delta = workBuf[i] - workBuf[i + tau]
                diffSum += delta * delta
            }
            diffBuffer[tau] = diffSum
        }

        // Step 2: Cumulative Mean Normalized Difference (CMND)
        cmndBuffer[0] = 1f
        var runningSum = 0f
        for (tau in 1..localMaxTau) {
            runningSum += diffBuffer[tau]
            cmndBuffer[tau] = if (runningSum > 1e-12f) {
                diffBuffer[tau] * tau / runningSum
            } else {
                1f
            }
        }

        // Step 3: Absolute threshold search for first local minimum
        var tauEstimate = -1
        var tau = localMinTau
        while (tau <= localMaxTau) {
            if (cmndBuffer[tau] < yinThreshold) {
                while (tau + 1 <= localMaxTau && cmndBuffer[tau + 1] <= cmndBuffer[tau]) {
                    tau++
                }
                tauEstimate = tau
                break
            }
            tau++
        }

        // Fallback to global minimum (< 0.26) for inharmonic acoustic piano strings in room reverb
        if (tauEstimate == -1) {
            var bestTau = -1
            var bestVal = 0.26f
            for (t in localMinTau..localMaxTau) {
                if (cmndBuffer[t] < bestVal) {
                    bestVal = cmndBuffer[t]
                    bestTau = t
                }
            }
            tauEstimate = bestTau
        }

        if (tauEstimate <= 0) return null

        // Step 4: Exact harmonic subharmonic disambiguation (f/2, f/3, f/4).
        // Close-range phone mics often capture 2nd/3rd harmonics 10–20 dB louder than f0,
        // making CMND[T0/2] very small (< 0.02) while piano string inharmonicity lifts CMND[T0].
        // Checking exclusive non-coincident harmonics via Hann-DFT distinguishes true lower notes
        // from clean upper notes with near-zero false octave drops.
        val candFreq = activeRate / tauEstimate.toFloat()
        if (candFreq in 110f..2300f) {
            val resolvedTau = resolveTrueFundamentalTau(
                tauEstimate = tauEstimate,
                candFreq = candFreq,
                activeRate = activeRate,
                localMinTau = localMinTau,
                localMaxTau = localMaxTau,
                fullLen = len
            )
            tauEstimate = resolvedTau
        }

        // Step 5: Sub-sample lag refinement on full-rate normalizedBuffer
        val betterFullTau = if (decimate) {
            refineFullRateTau(tauEstimate * 2, len)
        } else {
            parabolicTau(cmndBuffer, tauEstimate, localMinTau, localMaxTau)
        }

        val freqHz = sampleRate.toFloat() / betterFullTau
        if (freqHz < 52f || freqHz > 1150f) return null

        val midi = MidiUtils.frequencyToMidi(freqHz.toDouble())
        val confidence = (1f - cmndBuffer[tauEstimate]).coerceIn(0f, 1f)
        return PitchEstimate(frequencyHz = freqHz, midiNote = midi, confidence = confidence)
    }

    private fun resolveTrueFundamentalTau(
        tauEstimate: Int,
        candFreq: Float,
        activeRate: Float,
        localMinTau: Int,
        localMaxTau: Int,
        fullLen: Int
    ): Int {
        val candAmp1 = hannDftAmplitude(candFreq, fullLen)
        val candAmp2 = hannDftAmplitude(candFreq * 2f, fullLen)
        val candEnergy = max(candAmp1, max(candAmp2 * 0.85f, 1e-6f))
        val mainlobeHalfWidthHz = (2f * sampleRate) / fullLen.toFloat()

        var bestSubTau = -1
        var bestSubScore = 0f

        for (mult in 2..4) {
            val fSubApprox = candFreq / mult.toFloat()
            if (fSubApprox < 55f) continue

            val targetTau = tauEstimate * mult
            // Allow +-2.6% lag tolerance for piano string inharmonicity stretch
            val radius = max(2, (targetTau * 0.026f).toInt())
            val startT = max(localMinTau + 1, targetTau - radius)
            val endT = min(localMaxTau - 1, targetTau + radius)
            if (startT > endT) continue

            var localTau = -1
            var localCmnd = Float.MAX_VALUE
            for (t in startT..endT) {
                val v = cmndBuffer[t]
                if (v < localCmnd) {
                    localCmnd = v
                    localTau = t
                }
            }
            if (localTau <= 0 || localCmnd > 0.32f) continue

            val fSub = activeRate / localTau.toFloat()
            val exclusiveAmp: Float
            val controlNoise: Float

            when (mult) {
                2 -> {
                    val a1 = peakHannDftAmplitude(fSub, fullLen)
                    val a3 = peakHannDftAmplitude(3f * fSub * 1.0008f, fullLen) * 0.90f
                    val a5 = peakHannDftAmplitude(5f * fSub * 1.0022f, fullLen) * 0.72f
                    exclusiveAmp = max(a1, max(a3, a5))
                    controlNoise = if (0.5f * fSub >= mainlobeHalfWidthHz * 1.05f) {
                        max(hannDftAmplitude(1.5f * fSub, fullLen), hannDftAmplitude(2.5f * fSub, fullLen))
                    } else {
                        hannDftAmplitude(0.35f * candFreq, fullLen)
                    }
                }
                3 -> {
                    val a1 = peakHannDftAmplitude(fSub, fullLen)
                    val a2 = peakHannDftAmplitude(2f * fSub * 1.0004f, fullLen) * 0.92f
                    val a4 = peakHannDftAmplitude(4f * fSub * 1.0015f, fullLen) * 0.78f
                    exclusiveAmp = max(a1, max(a2, a4))
                    controlNoise = if (0.5f * fSub >= mainlobeHalfWidthHz * 1.05f) {
                        hannDftAmplitude(2.5f * fSub, fullLen)
                    } else {
                        hannDftAmplitude(0.22f * candFreq, fullLen)
                    }
                }
                else -> {
                    val a1 = peakHannDftAmplitude(fSub, fullLen)
                    val a3 = peakHannDftAmplitude(3f * fSub * 1.0008f, fullLen) * 0.90f
                    exclusiveAmp = max(a1, a3)
                    controlNoise = hannDftAmplitude(0.375f * candFreq, fullLen)
                }
            }

            val snrOverMid = exclusiveAmp / max(controlNoise, 1e-6f)
            val ratioToCand = exclusiveAmp / candEnergy
            val passesHarmonicProof = ratioToCand >= 0.065f && snrOverMid >= 3.6f &&
                (localCmnd <= cmndBuffer[tauEstimate] * 1.45f ||
                    (localCmnd <= 0.24f && ratioToCand >= 0.11f))

            if (passesHarmonicProof) {
                val score = ratioToCand * (1f - localCmnd)
                if (score > bestSubScore) {
                    bestSubScore = score
                    bestSubTau = localTau
                }
            }
        }

        return if (bestSubTau > 0) bestSubTau else tauEstimate
    }

    private fun peakHannDftAmplitude(centerHz: Float, len: Int): Float {
        if (centerHz <= 20f || centerHz >= sampleRate * 0.48f) return 0f
        val c = hannDftAmplitude(centerHz, len)
        val lo = hannDftAmplitude(centerHz * 0.990f, fullLen = len)
        val hi = hannDftAmplitude(centerHz * 1.010f, fullLen = len)
        return max(c, max(lo, hi))
    }

    private fun hannDftAmplitude(freqHz: Float, fullLen: Int): Float {
        if (freqHz <= 20f || freqHz >= sampleRate * 0.48f || fullLen < 64) return 0f
        // Subsample by 2 when fullLen >= 1536 and freqHz < 4500 Hz for 2x speed with identical accuracy
        val step = if (fullLen >= 1536 && freqHz < 4500f) 2 else 1
        val count = fullLen / step
        val omega = (2.0 * PI * freqHz * step) / sampleRate
        val cosW = cos(omega)
        val sinW = sin(omega)
        val winStep = (2.0 * PI) / (count - 1).coerceAtLeast(1)
        val cosWinStep = cos(winStep)
        val sinWinStep = sin(winStep)

        var curCos = 1.0
        var curSin = 0.0
        var curWinCos = 1.0
        var curWinSin = 0.0
        var re = 0.0
        var im = 0.0
        var idx = 0
        for (k in 0 until count) {
            val w = 0.5 * (1.0 - curWinCos)
            val x = normalizedBuffer[idx] * w
            re += x * curCos
            im -= x * curSin

            val nextCos = curCos * cosW - curSin * sinW
            val nextSin = curSin * cosW + curCos * sinW
            curCos = nextCos
            curSin = nextSin

            val nextWinCos = curWinCos * cosWinStep - curWinSin * sinWinStep
            val nextWinSin = curWinSin * cosWinStep + curWinCos * sinWinStep
            curWinCos = nextWinCos
            curWinSin = nextWinSin
            idx += step
        }
        // Coherent gain of Hann window is 0.5, and single-sided sinusoid amplitude factor is 2/N -> 4/N
        return (4.0 * sqrt(re * re + im * im) / count).toFloat()
    }

    private fun refineFullRateTau(centerFullTau: Int, len: Int): Float {
        val half = len / 2
        val startTau = (centerFullTau - 3).coerceAtLeast(8)
        val endTau = (centerFullTau + 3).coerceAtMost(half - 2)
        if (endTau - startTau < 2) return centerFullTau.toFloat()

        val count = endTau - startTau + 1
        var bestIdx = 0
        var bestDiff = Float.MAX_VALUE
        for (k in 0 until count) {
            val tau = startTau + k
            var sum = 0f
            for (i in 0 until half) {
                val d = normalizedBuffer[i] - normalizedBuffer[i + tau]
                sum += d * d
            }
            fullLagDiff[k] = sum
            if (sum < bestDiff) {
                bestDiff = sum
                bestIdx = k
            }
        }
        val chosenTau = startTau + bestIdx
        if (bestIdx <= 0 || bestIdx >= count - 1) return chosenTau.toFloat()
        val s0 = fullLagDiff[bestIdx - 1]
        val s1 = fullLagDiff[bestIdx]
        val s2 = fullLagDiff[bestIdx + 1]
        val denom = 2f * (s0 - 2f * s1 + s2)
        return if (abs(denom) > 1e-6f) {
            (chosenTau + (s0 - s2) / denom).coerceIn(chosenTau - 1f, chosenTau + 1f)
        } else {
            chosenTau.toFloat()
        }
    }

    private fun parabolicTau(buf: FloatArray, tauEstimate: Int, minT: Int, maxT: Int): Float {
        if (tauEstimate <= minT || tauEstimate >= maxT) return tauEstimate.toFloat()
        val s0 = buf[tauEstimate - 1]
        val s1 = buf[tauEstimate]
        val s2 = buf[tauEstimate + 1]
        val denom = 2f * (s0 - 2f * s1 + s2)
        return if (abs(denom) > 1e-6f) {
            (tauEstimate + (s0 - s2) / denom).coerceIn(tauEstimate - 1f, tauEstimate + 1f)
        } else {
            tauEstimate.toFloat()
        }
    }

    companion object {
        fun computeRms(samples: FloatArray, count: Int = samples.size, startOffset: Int = 0): Float {
            val available = (samples.size - startOffset).coerceAtLeast(0)
            val n = min(count, available)
            if (n <= 0) return 0f
            var sumSq = 0.0
            for (i in 0 until n) {
                val s = samples[startOffset + i].toDouble()
                sumSq += s * s
            }
            return sqrt(sumSq / n).toFloat()
        }
    }
}
