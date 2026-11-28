package dev.lofrancolabs.pianopiano.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import android.os.SystemClock
import dev.lofrancolabs.pianopiano.model.MicSensitivity
import dev.lofrancolabs.pianopiano.model.MicSourceMode
import dev.lofrancolabs.pianopiano.model.MidiUtils
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt

data class AudioMonitorSnapshot(
    val rms: Float = 0f,
    val dbFs: Float = -80f,
    val onsetThreshold: Float = 0.006f,
    val offsetThreshold: Float = 0.003f,
    val liveMidi: Int? = null,
    val liveMidis: Set<Int> = emptySet(),
    val liveFrequencyHz: Float? = null,
    val liveCentsOffset: Int? = null,
    val liveConfidence: Float? = null,
    val activeAudioSourceLabel: String = "Idle"
)

class AudioCaptureEngine(
    private val context: Context,
    private val onNoteOn: (midi: Int, timestampMs: Long) -> Unit,
    private val onNoteOff: (midi: Int, timestampMs: Long) -> Unit,
    private val onMonitorUpdate: (AudioMonitorSnapshot) -> Unit
) {
    private data class SourceCandidate(
        val audioSource: Int,
        val digitalGain: Float,
        val label: String
    )

    private data class SelectedAudioRecord(
        val audioRecord: AudioRecord,
        val encoding: Int,
        val digitalGain: Float,
        val label: String
    )

    private val isRunning = AtomicBoolean(false)
    private val isCalibrating = AtomicBoolean(false)
    private val pendingTrackerReset = AtomicBoolean(false)
    private val suppressDetectionUntilMs = AtomicLong(0L)
    private var captureThread: Thread? = null

    @Volatile
    private var sourceMode: MicSourceMode = MicSourceMode.RAW

    @Volatile
    private var activeSourceLabel: String = "Idle"

    private val preFilter = AudioPreFilter(sampleRate = SAMPLE_RATE)
    private val tracker = OnsetEnvelopeTracker(
        sampleRate = SAMPLE_RATE,
        hopSize = HOP_SIZE,
        onNoteOn = { midi, ts -> onNoteOn(midi, ts) },
        onNoteOff = { midi, ts -> onNoteOff(midi, ts) }
    )

    @Volatile
    private var calibrationCallback: ((Float) -> Unit)? = null
    private val calibrationSamples = ArrayList<Float>(300)

    fun getNoiseFloor(): Float = tracker.getNoiseFloor()

    fun setNoiseFloor(rms: Float) {
        tracker.setNoiseFloor(rms)
    }

    fun setSensitivity(sensitivity: MicSensitivity) {
        tracker.setSensitivity(sensitivity)
    }

    fun setPolyphonicMode(enabled: Boolean) {
        tracker.setPolyphonicMode(enabled)
    }

    /**
     * Suppresses onset/note emission until [untilElapsedMs] (e.g., while count-in clicks sound)
     * WITHOUT stopping AudioRecord, avoiding Android audio HAL startup dropouts on Beat 1.
     */
    fun suppressOnsetsUntil(untilElapsedMs: Long) {
        suppressDetectionUntilMs.set(untilElapsedMs)
    }

    fun setSourceMode(mode: MicSourceMode) {
        if (sourceMode == mode) return
        sourceMode = mode
        if (isRunning.get()) {
            stop()
            start()
        }
    }

    fun resetTracker() {
        if (isRunning.get()) {
            pendingTrackerReset.set(true)
        } else {
            tracker.reset()
        }
    }

    fun start(): Boolean {
        if (isRunning.get()) return true
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return false
        }

        val selected = createAudioRecord() ?: return false
        val audioRecord = selected.audioRecord
        val encoding = selected.encoding
        val selectedGain = selected.digitalGain
        activeSourceLabel = selected.label
        pendingTrackerReset.set(false)
        preFilter.reset()
        tracker.reset()
        isRunning.set(true)

        val thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val hopBuffer = FloatArray(HOP_SIZE)
            val pcm16Buffer = if (encoding == AudioFormat.ENCODING_PCM_16BIT) ShortArray(HOP_SIZE) else null
            var lastUiEmitMs = 0L
            var warmupHops = 4
            var wasSuppressed = false

            try {
                audioRecord.startRecording()
                while (isRunning.get()) {
                    var filled = 0
                    var readFailed = false
                    if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
                        while (filled < HOP_SIZE && isRunning.get()) {
                            val readCount = audioRecord.read(
                                hopBuffer,
                                filled,
                                HOP_SIZE - filled,
                                AudioRecord.READ_BLOCKING
                            )
                            if (readCount > 0) {
                                filled += readCount
                            } else if (readCount < 0) {
                                readFailed = true
                                break
                            }
                        }
                    } else {
                        val shorts = pcm16Buffer!!
                        while (filled < HOP_SIZE && isRunning.get()) {
                            val readCount = audioRecord.read(shorts, filled, HOP_SIZE - filled)
                            if (readCount > 0) {
                                filled += readCount
                            } else if (readCount < 0) {
                                readFailed = true
                                break
                            }
                        }
                        if (!readFailed) {
                            for (i in 0 until filled) {
                                hopBuffer[i] = shorts[i] / 32768f
                            }
                        }
                    }

                    if (readFailed || filled < HOP_SIZE || !isRunning.get()) {
                        break
                    }

                    preFilter.processInPlace(hopBuffer, HOP_SIZE, gain = selectedGain)

                    if (warmupHops > 0) {
                        warmupHops--
                        continue
                    }

                    val nowRawMs = SystemClock.elapsedRealtimeNanos() / 1_000_000L
                    val timestampMs = nowRawMs - INPUT_LATENCY_MS
                    val suppressLimit = suppressDetectionUntilMs.get()

                    val displayRms = when {
                        isCalibrating.get() -> {
                            val rms = YinPitchDetector.computeRms(hopBuffer, HOP_SIZE)
                            calibrationSamples.add(rms)
                            if (calibrationSamples.size >= CALIBRATION_HOPS) {
                                finishCalibration()
                            }
                            rms
                        }
                        nowRawMs < suppressLimit -> {
                            wasSuppressed = true
                            tracker.feedSuppressedHop(hopBuffer)
                            tracker.currentRms
                        }
                        else -> {
                            if (wasSuppressed) {
                                wasSuppressed = false
                                tracker.clearNoteStateKeepBuffers()
                            }
                            if (pendingTrackerReset.getAndSet(false)) {
                                tracker.reset()
                            }
                            tracker.processHop(hopBuffer, timestampMs)
                            tracker.currentRms
                        }
                    }

                    if (nowRawMs - lastUiEmitMs >= UI_EMIT_INTERVAL_MS) {
                        lastUiEmitMs = nowRawMs
                        val dbFs = if (displayRms > 1e-6f) {
                            (20f * log10(displayRms)).coerceIn(-80f, 0f)
                        } else {
                            -80f
                        }
                        val estimate = if (nowRawMs < suppressLimit) null else tracker.currentPitchEstimate
                        val activeSet = if (nowRawMs < suppressLimit) {
                            emptySet()
                        } else {
                            tracker.currentMidis.ifEmpty {
                                estimate?.midiNote?.let(::setOf) ?: emptySet()
                            }
                        }
                        val centsOffset = estimate?.let { est ->
                            val targetFreq = MidiUtils.midiToFrequency(est.midiNote)
                            if (est.frequencyHz > 0f && targetFreq > 0.0) {
                                (1200.0 * ln(est.frequencyHz.toDouble() / targetFreq) / LN_2)
                                    .roundToInt()
                                    .coerceIn(-50, 50)
                            } else {
                                null
                            }
                        }
                        onMonitorUpdate(
                            AudioMonitorSnapshot(
                                rms = displayRms,
                                dbFs = dbFs,
                                onsetThreshold = tracker.currentOnsetThreshold,
                                offsetThreshold = tracker.currentOffsetThreshold,
                                liveMidi = if (nowRawMs < suppressLimit) null else (tracker.currentMidi ?: estimate?.midiNote),
                                liveMidis = activeSet,
                                liveFrequencyHz = estimate?.frequencyHz,
                                liveCentsOffset = centsOffset,
                                liveConfidence = estimate?.confidence,
                                activeAudioSourceLabel = activeSourceLabel
                            )
                        )
                    }
                }
            } catch (_: Throwable) {
                // Capture stopped or interrupted cleanly
            } finally {
                try {
                    if (audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        audioRecord.stop()
                    }
                } catch (_: IllegalStateException) {
                }
                audioRecord.release()
                isRunning.set(false)
                activeSourceLabel = "Idle"
                onMonitorUpdate(
                    AudioMonitorSnapshot(
                        onsetThreshold = tracker.currentOnsetThreshold,
                        offsetThreshold = tracker.currentOffsetThreshold,
                        activeAudioSourceLabel = "Idle"
                    )
                )
            }
        }, "PianoPiano-AudioCapture")

        captureThread = thread
        thread.start()
        return true
    }

    fun stop() {
        isCalibrating.set(false)
        calibrationCallback = null
        suppressDetectionUntilMs.set(0L)
        isRunning.set(false)
        val thread = captureThread
        captureThread = null
        if (thread != null && thread !== Thread.currentThread()) {
            try {
                thread.join(400)
            } catch (_: InterruptedException) {
            }
        }
        tracker.reset()
    }

    fun startCalibration(onComplete: (Float) -> Unit) {
        isCalibrating.set(false)
        calibrationSamples.clear()
        calibrationCallback = onComplete
        isCalibrating.set(true)
        if (!isRunning.get()) {
            if (!start()) {
                isCalibrating.set(false)
                calibrationCallback = null
                onComplete(tracker.getNoiseFloor())
            }
        }
    }

    private fun finishCalibration() {
        isCalibrating.set(false)
        val sorted = calibrationSamples.sorted()
        val measured = if (sorted.isNotEmpty()) {
            sorted[(sorted.size * 3) / 4]
        } else {
            0.002f
        }
        tracker.setNoiseFloor(measured)
        val callback = calibrationCallback
        calibrationCallback = null
        callback?.invoke(tracker.getNoiseFloor())
    }

    private fun supportsUnprocessedSource(): Boolean {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        return audioManager?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(): SelectedAudioRecord? {
        // Moderate linear gain paired with soft-knee limiting avoids close-range hard clipping on pianos
        val candidates = when (sourceMode) {
            MicSourceMode.RAW -> buildList {
                if (supportsUnprocessedSource()) {
                    add(SourceCandidate(MediaRecorder.AudioSource.UNPROCESSED, 2.4f, "Unprocessed 48kHz"))
                }
                add(SourceCandidate(MediaRecorder.AudioSource.VOICE_RECOGNITION, 1.2f, "Voice Rec 48kHz"))
                add(SourceCandidate(MediaRecorder.AudioSource.MIC, 1.0f, "Standard Mic"))
            }
            MicSourceMode.STANDARD -> listOf(
                SourceCandidate(MediaRecorder.AudioSource.VOICE_RECOGNITION, 1.15f, "Clean Mic 48kHz"),
                SourceCandidate(MediaRecorder.AudioSource.MIC, 1.0f, "Standard Mic")
            )
        }

        val encodings = intArrayOf(AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_16BIT)
        for (encoding in encodings) {
            val minBufferBytes = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                encoding
            )
            if (minBufferBytes <= 0) continue
            val bytesPerSample = if (encoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
            val bufferBytes = max(minBufferBytes, HOP_SIZE * bytesPerSample * 8)

            val format = AudioFormat.Builder()
                .setEncoding(encoding)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()

            for (candidate in candidates) {
                val record = try {
                    AudioRecord.Builder()
                        .setAudioSource(candidate.audioSource)
                        .setAudioFormat(format)
                        .setBufferSizeInBytes(bufferBytes)
                        .build()
                } catch (_: Throwable) {
                    null
                }
                if (record != null && record.state == AudioRecord.STATE_INITIALIZED) {
                    return SelectedAudioRecord(record, encoding, candidate.digitalGain, candidate.label)
                }
                record?.release()
            }
        }
        return null
    }

    companion object {
        const val SAMPLE_RATE = 48_000
        const val HOP_SIZE = 256
        private const val INPUT_LATENCY_MS = 18L
        private const val CALIBRATION_HOPS = 280 // ~1.5 seconds
        private const val UI_EMIT_INTERVAL_MS = 50L
        private val LN_2 = ln(2.0)
    }
}
