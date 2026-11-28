package dev.lofrancolabs.pianopiano.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Allocation-free SuperFlux positive log-spectral onset detector (1024-point FFT @ 48 kHz).
 *
 * Compares each current log-magnitude bin (140 Hz – 4,500 Hz) against a 2D time-frequency
 * maximum over the preceding [HISTORY_FRAMES] frames (~43 ms) and neighboring bins (b-1..b+1).
 * - Steady sustained chords and detuned unison piano strings with acoustic beating produce ~0 flux
 *   because every beating partial reaches its constructive peak within the 43 ms hold window.
 * - Real piano hammer strikes — including soft repeated strikes on the same key and softer legato
 *   notes over ringing sustain — inject fresh multi-harmonic energy and produce a crisp flux spike.
 */
class SpectralFluxDetector(
    sampleRate: Int = 48_000,
    val fftSize: Int = 1024
) {
    private val log2N: Int = Integer.numberOfTrailingZeros(fftSize)
    private val halfFft: Int = fftSize / 2
    private val binHz: Float = sampleRate.toFloat() / fftSize.toFloat()
    private val minBin: Int = max(3, (135f / binHz).toInt())
    private val maxBin: Int = min((4_500f / binHz).toInt(), halfFft - 2)
    private val numBins: Int = maxBin + 2

    private val hannWindow = FloatArray(fftSize) { i ->
        (0.5 * (1.0 - cos(2.0 * PI * i / (fftSize - 1)))).toFloat()
    }
    private val bitRev = IntArray(fftSize) { i ->
        Integer.reverse(i) ushr (32 - log2N)
    }
    private val cosTable = FloatArray(halfFft) { k ->
        cos(2.0 * PI * k / fftSize).toFloat()
    }
    private val sinTable = FloatArray(halfFft) { k ->
        sin(2.0 * PI * k / fftSize).toFloat()
    }

    private val real = FloatArray(fftSize)
    private val imag = FloatArray(fftSize)
    private val curLogMag = FloatArray(numBins)
    private val history = Array(HISTORY_FRAMES) { FloatArray(numBins) }
    private var historyWriteIdx = 0
    private var historyCount = 0
    private var emaFlux = 0f
    private var prevRawFlux = 0f

    var lastFlux: Float = 0f
        private set
    var lastActiveBinCount: Int = 0
        private set

    fun reset() {
        for (frame in history) {
            frame.fill(0f)
        }
        curLogMag.fill(0f)
        historyWriteIdx = 0
        historyCount = 0
        emaFlux = 0f
        prevRawFlux = 0f
        lastFlux = 0f
        lastActiveBinCount = 0
    }

    /**
     * Evaluates spectral flux on the most recent [fftSize] samples of [windowBuffer].
     * Returns true when a genuine percussive / new-harmonic onset spike occurs.
     */
    fun updateAndCheckOnset(windowBuffer: FloatArray, sensitivityMultiplier: Float = 1.0f): Boolean {
        if (windowBuffer.size < fftSize) return false
        val startOffset = windowBuffer.size - fftSize

        for (i in 0 until fftSize) {
            val rev = bitRev[i]
            real[i] = windowBuffer[startOffset + rev] * hannWindow[rev]
            imag[i] = 0f
        }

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

        val norm = 2f / fftSize.toFloat()
        curLogMag[0] = 0f
        curLogMag[numBins - 1] = 0f
        for (b in 1..maxBin) {
            val re = real[b]
            val im = imag[b]
            val m = sqrt(re * re + im * im) * norm
            curLogMag[b] = ln(1f + LOG_COMPRESSION_GAMMA * m)
        }

        var fluxSum = 0f
        var jumpedBins = 0
        // SuperFlux lag mu >= 2: skip the immediately preceding frame (which shares 50% window
        // overlap with the current frame) and take max across frames t-2 .. t-5 (~21–53 ms ago).
        if (historyCount >= 3) {
            val mostRecentIdx = (historyWriteIdx + HISTORY_FRAMES - 1) % HISTORY_FRAMES
            for (b in minBin..maxBin) {
                var refMax = 0f
                for (h in 0 until historyCount) {
                    if (h == mostRecentIdx) continue
                    val past = history[h]
                    val localMax = max(past[b], max(past[b - 1], past[b + 1]))
                    if (localMax > refMax) refMax = localMax
                }
                val diff = curLogMag[b] - refMax
                if (diff > BIN_NOISE_MARGIN) {
                    val highFreqWeight = 1.0f + 0.45f * ((b - minBin).toFloat() / (maxBin - minBin).coerceAtLeast(1))
                    fluxSum += (diff - BIN_NOISE_MARGIN) * highFreqWeight
                    if (diff > ACTIVE_BIN_JUMP) {
                        jumpedBins++
                    }
                }
            }
        }

        // Push current log spectrum into history ring
        System.arraycopy(curLogMag, 0, history[historyWriteIdx], 0, numBins)
        historyWriteIdx = (historyWriteIdx + 1) % HISTORY_FRAMES
        if (historyCount < HISTORY_FRAMES) {
            historyCount++
        }

        lastFlux = fluxSum
        lastActiveBinCount = jumpedBins

        val adaptiveThreshold = max(
            MIN_FLUX_THRESHOLD * sensitivityMultiplier.coerceIn(0.65f, 1.45f),
            emaFlux * 2.2f + 0.16f
        )
        val isOnset = historyCount >= 4 &&
            fluxSum >= adaptiveThreshold &&
            jumpedBins >= MIN_JUMPED_BINS

        // Update background flux EMA slowly on spikes so strikes don't blind the next strike
        val alpha = if (fluxSum > emaFlux) 0.10f else 0.28f
        emaFlux = emaFlux * (1f - alpha) + min(fluxSum, adaptiveThreshold * 1.2f) * alpha
        prevRawFlux = fluxSum

        return isOnset
    }

    companion object {
        private const val HISTORY_FRAMES = 5 // Frames t-1..t-5; t-2..t-5 (~21–53 ms) form SuperFlux reference
        private const val LOG_COMPRESSION_GAMMA = 45f
        private const val BIN_NOISE_MARGIN = 0.035f
        private const val ACTIVE_BIN_JUMP = 0.075f
        private const val MIN_FLUX_THRESHOLD = 0.42f
        private const val MIN_JUMPED_BINS = 4
    }
}
