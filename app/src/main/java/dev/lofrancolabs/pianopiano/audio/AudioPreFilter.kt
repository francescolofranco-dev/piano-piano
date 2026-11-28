package dev.lofrancolabs.pianopiano.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Zero-allocation acoustic front-end filter chain for microphone capture:
 * 1. Linear gain with soft-knee tanh saturation above 0.80 (prevents close-range hard clipping
 *    and odd-harmonic/intermodulation distortion when the phone sits right next to the piano).
 * 2. 2nd-order Butterworth high-pass filter at 55 Hz (rejects mechanical piano-cabinet / music-desk
 *    keybed thumps and HVAC rumble while preserving A1..C6 fundamentals).
 * 3. 2nd-order Butterworth low-pass filter at 4,800 Hz (rejects high-frequency room hiss and
 *    key-nail clicks while keeping piano harmonics clean for pitch and spectral-flux analysis).
 */
class AudioPreFilter(
    sampleRate: Int = 48_000,
    highPassHz: Float = 55f,
    lowPassHz: Float = 4_800f
) {
    private val hpB0: Float
    private val hpB1: Float
    private val hpB2: Float
    private val hpA1: Float
    private val hpA2: Float

    private val lpB0: Float
    private val lpB1: Float
    private val lpB2: Float
    private val lpA1: Float
    private val lpA2: Float

    private var hpX1 = 0f
    private var hpX2 = 0f
    private var hpY1 = 0f
    private var hpY2 = 0f

    private var lpX1 = 0f
    private var lpX2 = 0f
    private var lpY1 = 0f
    private var lpY2 = 0f

    init {
        val q = (1.0 / sqrt(2.0))

        val hpW0 = 2.0 * PI * highPassHz / sampleRate
        val hpCos = cos(hpW0)
        val hpAlpha = sin(hpW0) / (2.0 * q)
        val hpA0 = 1.0 + hpAlpha
        hpB0 = (((1.0 + hpCos) * 0.5) / hpA0).toFloat()
        hpB1 = (-(1.0 + hpCos) / hpA0).toFloat()
        hpB2 = (((1.0 + hpCos) * 0.5) / hpA0).toFloat()
        hpA1 = ((-2.0 * hpCos) / hpA0).toFloat()
        hpA2 = ((1.0 - hpAlpha) / hpA0).toFloat()

        val lpW0 = 2.0 * PI * lowPassHz / sampleRate
        val lpCos = cos(lpW0)
        val lpAlpha = sin(lpW0) / (2.0 * q)
        val lpA0 = 1.0 + lpAlpha
        lpB0 = (((1.0 - lpCos) * 0.5) / lpA0).toFloat()
        lpB1 = ((1.0 - lpCos) / lpA0).toFloat()
        lpB2 = (((1.0 - lpCos) * 0.5) / lpA0).toFloat()
        lpA1 = ((-2.0 * lpCos) / lpA0).toFloat()
        lpA2 = ((1.0 - lpAlpha) / lpA0).toFloat()
    }

    fun reset() {
        hpX1 = 0f
        hpX2 = 0f
        hpY1 = 0f
        hpY2 = 0f
        lpX1 = 0f
        lpX2 = 0f
        lpY1 = 0f
        lpY2 = 0f
    }

    fun processInPlace(samples: FloatArray, count: Int = samples.size, gain: Float = 1f) {
        for (i in 0 until count) {
            val scaled = samples[i] * gain
            // High-pass first so DC offset or sub-bass thump does not drive the soft limiter
            val hp = hpB0 * scaled + hpB1 * hpX1 + hpB2 * hpX2 - hpA1 * hpY1 - hpA2 * hpY2
            hpX2 = hpX1
            hpX1 = scaled
            hpY2 = hpY1
            hpY1 = hp

            val lp = lpB0 * hp + lpB1 * lpX1 + lpB2 * lpX2 - lpA1 * lpY1 - lpA2 * lpY2
            lpX2 = lpX1
            lpX1 = hp
            lpY2 = lpY1
            lpY1 = lp

            samples[i] = softLimit(lp)
        }
    }

    companion object {
        private const val KNEE = 0.80f
        private const val HEADROOM = 0.20f

        fun softLimit(x: Float): Float {
            if (!x.isFinite()) return 0f
            val ax = abs(x)
            if (ax <= KNEE) return x
            val excess = (ax - KNEE) / HEADROOM
            val compressed = KNEE + HEADROOM * tanh(excess.toDouble()).toFloat()
            return if (x >= 0f) compressed else -compressed
        }
    }
}
