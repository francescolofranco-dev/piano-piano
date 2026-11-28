package dev.lofrancolabs.pianopiano.audio

import dev.lofrancolabs.pianopiano.model.MicSensitivity
import dev.lofrancolabs.pianopiano.model.MidiUtils
import kotlin.math.max
import kotlin.math.min

/**
 * High-accuracy acoustic piano onset, pitch, and sustain tracker:
 * - Uses 21.3 ms (1024-sample) smooth RMS + SuperFlux positive spectral flux to detect both
 *   percussive hammer strikes (even soft repeated notes or quieter legato notes over reverb)
 *   and smooth swells while completely ignoring two-note / unison-string amplitude beating.
 * - Evaluates post-onset clean audio slices so pre-onset audio never bleeds into new pitch votes.
 * - Continuously adapts ambient noise floor over slow quiet windows while honoring calibration.
 */
class OnsetEnvelopeTracker(
    private val sampleRate: Int = 48_000,
    val hopSize: Int = 256,
    private val pitchDetector: YinPitchDetector = YinPitchDetector(sampleRate = sampleRate),
    private val polyDetector: PolyphonicChordDetector = PolyphonicChordDetector(sampleRate = sampleRate),
    private val onNoteOn: (midi: Int, timestampMs: Long) -> Unit,
    private val onNoteOff: (midi: Int, timestampMs: Long) -> Unit
) {
    private enum class State {
        IDLE,
        ATTACK_SETTLING,
        SUSTAINING
    }

    private data class ConsensusResult(
        val estimate: PitchEstimate,
        val voteCount: Int,
        val weightShare: Float
    )

    private class PitchVoteRing(private val capacity: Int) {
        private val midis = IntArray(capacity) { -1 }
        private val freqs = FloatArray(capacity)
        private val confs = FloatArray(capacity)
        private var writeIndex = 0
        private var count = 0

        fun clear() {
            midis.fill(-1)
            writeIndex = 0
            count = 0
        }

        fun add(estimate: PitchEstimate?) {
            midis[writeIndex] = estimate?.midiNote ?: -1
            freqs[writeIndex] = estimate?.frequencyHz ?: 0f
            confs[writeIndex] = estimate?.confidence ?: 0f
            writeIndex = (writeIndex + 1) % capacity
            if (count < capacity) {
                count++
            }
        }

        fun seed(estimate: PitchEstimate, repeats: Int) {
            clear()
            val times = repeats.coerceIn(0, capacity)
            repeat(times) {
                add(estimate)
            }
        }

        fun validCount(): Int {
            var valid = 0
            for (i in 0 until count) {
                if (midis[i] >= 0) valid++
            }
            return valid
        }

        fun consensus(minVotes: Int, minWeightShare: Float): ConsensusResult? {
            if (count < minVotes) return null
            var totalWeight = 0f
            for (i in 0 until count) {
                if (midis[i] >= 0) {
                    totalWeight += confs[i]
                }
            }
            if (totalWeight <= 1e-6f) return null

            var bestMidi = -1
            var bestWeight = 0f
            var bestVotes = 0
            var bestFreqWeightedSum = 0f

            for (i in 0 until count) {
                val candidateMidi = midis[i]
                if (candidateMidi < 0) continue

                var weightSum = 0f
                var voteCount = 0
                var freqWeightedSum = 0f
                for (j in 0 until count) {
                    if (midis[j] == candidateMidi) {
                        val w = confs[j]
                        weightSum += w
                        voteCount++
                        freqWeightedSum += freqs[j] * w
                    }
                }
                if (weightSum > bestWeight) {
                    bestWeight = weightSum
                    bestMidi = candidateMidi
                    bestVotes = voteCount
                    bestFreqWeightedSum = freqWeightedSum
                }
            }

            if (bestMidi < 0 || bestVotes < minVotes) return null
            val share = bestWeight / totalWeight
            if (share < minWeightShare) return null

            return ConsensusResult(
                estimate = PitchEstimate(
                    frequencyHz = bestFreqWeightedSum / bestWeight,
                    midiNote = bestMidi,
                    confidence = (bestWeight / bestVotes).coerceIn(0f, 1f)
                ),
                voteCount = bestVotes,
                weightShare = share
            )
        }
    }

    private val windowSize = pitchDetector.windowSize
    private val analysisWindow = FloatArray(windowSize)
    private val polyWindowSize = polyDetector.windowSize
    private val polyWindow = FloatArray(polyWindowSize)
    private val fluxDetector = SpectralFluxDetector(sampleRate = sampleRate)

    private var state = State.IDLE
    private var calibratedNoiseFloorRms = 0.002f
    private var adaptiveNoiseFloorRms = 0.002f
    private var sensitivityMultiplier = MicSensitivity.NORMAL.thresholdMultiplier

    @Volatile
    private var requestedPolyphonicMode = false
    private var polyphonicEnabled = false

    var currentOnsetThreshold: Float = 0.006f
        private set
    var currentOffsetThreshold: Float = 0.003f
        private set

    private var totalHopsProcessed = 0
    private var fluxHopCounter = 0
    private var prevHopRms = 0f
    private var prevSmoothRms = 0f
    private var smoothRiseStreak = 0
    private var activePeakRms = 0f
    private var settleHops = 0
    private var hopsSinceOnset = 0
    private var quietHops = 0
    private var pendingOnsetMs = 0L
    private var activeMidi = -1
    private var waitForQuietAfterReject = false
    private var livePitchHopCounter = 0
    private var livePitchQuietHops = 0
    private var latestStableConsensus: ConsensusResult? = null
    private val liveVoteRing = PitchVoteRing(LIVE_VOTE_WINDOW_SIZE)
    private val attackVoteRing = PitchVoteRing(ATTACK_VOTE_WINDOW_SIZE)
    private val hopRmsHistory = FloatArray(HOP_RMS_HISTORY_HOPS)
    private var hopRmsHistoryIndex = 0
    private var hopRmsHistoryCount = 0
    private val smoothRmsHistory = FloatArray(REATTACK_HISTORY_HOPS)
    private var smoothRmsHistoryIndex = 0
    private var smoothRmsHistoryCount = 0

    // Polyphonic state
    private val activePolyMidis = mutableSetOf<Int>()
    private val polyConfirmCounts = IntArray(128)
    private val polyAbsentCounts = IntArray(128)
    private val polyAttackVotes = IntArray(128)
    private val polyAttackConfSums = FloatArray(128)
    private var polySampleCounter = 0
    private var polyLeadReachedHop = -1
    private var polyReattackScanRemaining = 0
    private var polyReattackNewNoteDetected = false

    var currentRms: Float = 0f
        private set
    var currentMidi: Int? = null
        private set
    var currentMidis: Set<Int> = emptySet()
        private set
    var currentPitchEstimate: PitchEstimate? = null
        private set

    init {
        recomputeThresholds()
    }

    fun setSensitivity(sensitivity: MicSensitivity) {
        sensitivityMultiplier = sensitivity.thresholdMultiplier
        recomputeThresholds()
    }

    fun setNoiseFloor(measuredNoiseRms: Float) {
        val clamped = measuredNoiseRms.coerceIn(0.0008f, 0.05f)
        calibratedNoiseFloorRms = clamped
        adaptiveNoiseFloorRms = clamped
        recomputeThresholds()
    }

    fun getNoiseFloor(): Float = adaptiveNoiseFloorRms

    fun setPolyphonicMode(enabled: Boolean) {
        requestedPolyphonicMode = enabled
    }

    /**
     * Shifts incoming samples through the sliding buffers while count-in clicks are suppressed,
     * keeping AudioRecord and window history warm without triggering note events.
     */
    fun feedSuppressedHop(hopSamples: FloatArray) {
        if (hopSamples.size != hopSize) return
        shiftWindows(hopSamples)
        fluxHopCounter++
        if (fluxHopCounter >= FLUX_HOP_INTERVAL) {
            fluxHopCounter = 0
            fluxDetector.updateAndCheckOnset(analysisWindow, sensitivityMultiplier)
        }
        currentRms = YinPitchDetector.computeRms(hopSamples, hopSize)
    }

    /**
     * Resets note/onset state at the end of count-in suppression without zeroing the warmed-up
     * sliding audio buffers.
     */
    fun clearNoteStateKeepBuffers() {
        state = State.IDLE
        settleHops = 0
        hopsSinceOnset = 0
        quietHops = 0
        pendingOnsetMs = 0L
        activeMidi = -1
        waitForQuietAfterReject = false
        livePitchHopCounter = 0
        livePitchQuietHops = 0
        latestStableConsensus = null
        liveVoteRing.clear()
        attackVoteRing.clear()
        resetSmoothRmsHistory()
        activePolyMidis.clear()
        polyConfirmCounts.fill(0)
        polyAbsentCounts.fill(0)
        polyAttackVotes.fill(0)
        polyAttackConfSums.fill(0f)
        polySampleCounter = 0
        polyLeadReachedHop = -1
        polyReattackScanRemaining = 0
        polyReattackNewNoteDetected = false
        currentMidi = null
        currentMidis = emptySet()
        currentPitchEstimate = null
    }

    fun reset() {
        analysisWindow.fill(0f)
        polyWindow.fill(0f)
        fluxDetector.reset()
        totalHopsProcessed = 0
        fluxHopCounter = 0
        prevHopRms = 0f
        prevSmoothRms = 0f
        smoothRiseStreak = 0
        activePeakRms = 0f
        adaptiveNoiseFloorRms = calibratedNoiseFloorRms
        recomputeThresholds()
        currentRms = 0f
        clearNoteStateKeepBuffers()
    }

    fun processHop(hopSamples: FloatArray, timestampMs: Long) {
        require(hopSamples.size == hopSize) { "Expected $hopSize hop samples, got ${hopSamples.size}" }

        if (polyphonicEnabled != requestedPolyphonicMode) {
            polyphonicEnabled = requestedPolyphonicMode
            reset()
        }

        shiftWindows(hopSamples)
        totalHopsProcessed++

        val hopRms = YinPitchDetector.computeRms(hopSamples, hopSize)
        val smoothSamples = min(totalHopsProcessed * hopSize, SMOOTH_RMS_WINDOW_SAMPLES)
        val smoothRms = YinPitchDetector.computeRms(
            samples = analysisWindow,
            count = smoothSamples,
            startOffset = windowSize - smoothSamples
        )
        val minRecentHopRms = recentMinHopRms()
        val minRecentSmoothRms = recentMinSmoothRms()
        currentRms = hopRms

        if (smoothRms > prevSmoothRms * 1.03f) {
            smoothRiseStreak++
        } else if (smoothRms < prevSmoothRms * 0.99f) {
            smoothRiseStreak = 0
        }

        var fluxOnsetThisHop = false
        fluxHopCounter++
        if (fluxHopCounter >= FLUX_HOP_INTERVAL && totalHopsProcessed >= 4) {
            fluxHopCounter = 0
            fluxOnsetThisHop = fluxDetector.updateAndCheckOnset(analysisWindow, sensitivityMultiplier)
        }

        if (polyphonicEnabled) {
            processPolyphonicHop(hopRms, smoothRms, minRecentHopRms, minRecentSmoothRms, fluxOnsetThisHop, timestampMs)
        } else {
            processMonophonicHop(hopRms, smoothRms, minRecentHopRms, minRecentSmoothRms, fluxOnsetThisHop, timestampMs)
        }

        prevHopRms = hopRms
        prevSmoothRms = smoothRms
        recordHopRms(hopRms)
        recordSmoothRms(smoothRms)
    }

    private fun shiftWindows(hopSamples: FloatArray) {
        System.arraycopy(analysisWindow, hopSize, analysisWindow, 0, windowSize - hopSize)
        System.arraycopy(hopSamples, 0, analysisWindow, windowSize - hopSize, hopSize)
        System.arraycopy(polyWindow, hopSize, polyWindow, 0, polyWindowSize - hopSize)
        System.arraycopy(hopSamples, 0, polyWindow, polyWindowSize - hopSize, hopSize)
    }

    private fun processMonophonicHop(
        hopRms: Float,
        smoothRms: Float,
        minRecentHopRms: Float,
        minRecentSmoothRms: Float,
        fluxOnsetThisHop: Boolean,
        timestampMs: Long
    ) {
        val liveGate = max(currentOffsetThreshold * 0.65f, 0.0018f)
        var didSampleLiveThisHop = false

        if (hopRms >= liveGate) {
            livePitchQuietHops = 0
            livePitchHopCounter++
            if (livePitchHopCounter >= LIVE_PITCH_HOP_INTERVAL) {
                livePitchHopCounter = 0
                didSampleLiveThisHop = true
                val liveValidLen = min(totalHopsProcessed * hopSize, windowSize).coerceAtLeast(1536)
                val rawEstimate = pitchDetector.detect(analysisWindow, validLength = liveValidLen)
                liveVoteRing.add(rawEstimate)
                val liveConsensus = liveVoteRing.consensus(
                    minVotes = LIVE_CONSENSUS_MIN_VOTES,
                    minWeightShare = LIVE_CONSENSUS_MIN_SHARE
                )
                if (liveConsensus != null) {
                    currentPitchEstimate = liveConsensus.estimate
                    latestStableConsensus = if (liveConsensus.estimate.confidence >= LIVE_LOCK_CONFIDENCE) {
                        liveConsensus
                    } else {
                        null
                    }
                } else {
                    latestStableConsensus = null
                    if (liveVoteRing.validCount() == 0) {
                        currentPitchEstimate = null
                        updateAmbientNoiseFloor(smoothRms, isQuietOrUnpitched = state == State.IDLE)
                    }
                }
            }
        } else {
            livePitchHopCounter = 0
            livePitchQuietHops++
            updateAmbientNoiseFloor(smoothRms, isQuietOrUnpitched = state == State.IDLE)
            if (livePitchQuietHops >= QUIET_HOPS_TO_RELEASE) {
                liveVoteRing.clear()
                currentPitchEstimate = null
                latestStableConsensus = null
            }
        }

        val effectiveAttackRms = max(hopRms, smoothRms)
        val reattackTriggered = isReattack(hopRms, smoothRms, minRecentHopRms, minRecentSmoothRms, fluxOnsetThisHop)

        when (state) {
            State.IDLE -> {
                if (hopRms < currentOffsetThreshold) {
                    waitForQuietAfterReject = false
                }
                val stable = latestStableConsensus
                if (effectiveAttackRms >= currentOnsetThreshold &&
                    (!waitForQuietAfterReject || reattackTriggered)
                ) {
                    state = State.ATTACK_SETTLING
                    pendingOnsetMs = timestampMs
                    activePeakRms = smoothRms
                    settleHops = 1
                    hopsSinceOnset = 1
                    quietHops = 0
                    attackVoteRing.clear()
                    resetSmoothRmsHistory()
                } else if (waitForQuietAfterReject &&
                    effectiveAttackRms >= currentOnsetThreshold &&
                    stable != null &&
                    stable.voteCount >= RECOVERY_MIN_VOTES &&
                    stable.weightShare >= RECOVERY_MIN_SHARE
                ) {
                    activeMidi = stable.estimate.midiNote
                    currentMidi = stable.estimate.midiNote
                    currentMidis = setOf(activeMidi)
                    currentPitchEstimate = stable.estimate
                    activePeakRms = smoothRms
                    state = State.SUSTAINING
                    waitForQuietAfterReject = false
                    hopsSinceOnset = 0
                    quietHops = 0
                    resetSmoothRmsHistory()
                    onNoteOn(activeMidi, timestampMs)
                }
            }

            State.ATTACK_SETTLING -> {
                settleHops++
                hopsSinceOnset++
                activePeakRms = max(activePeakRms, smoothRms)
                if (hopRms < currentOffsetThreshold * 0.7f && smoothRms < currentOffsetThreshold && settleHops >= 6) {
                    state = State.IDLE
                    waitForQuietAfterReject = false
                    currentMidi = null
                    currentMidis = emptySet()
                    attackVoteRing.clear()
                } else if (settleHops >= SETTLE_SKIP_HOPS &&
                    (settleHops - SETTLE_SKIP_HOPS) % ATTACK_SAMPLE_HOP_INTERVAL == 0
                ) {
                    // Analyze ONLY post-onset samples (skipping initial hammer click hop once enough audio arrived)
                    val cleanHops = if (hopsSinceOnset >= 7) hopsSinceOnset - 1 else hopsSinceOnset
                    val validAttackSamples = (cleanHops * hopSize).coerceIn(1536, windowSize)
                    val est = pitchDetector.detect(analysisWindow, validLength = validAttackSamples)
                    attackVoteRing.add(est)
                    var locked = attackVoteRing.consensus(
                        minVotes = ATTACK_CONFIRM_VOTES,
                        minWeightShare = ATTACK_CONFIRM_SHARE
                    )
                    if (locked == null && settleHops >= 13) {
                        locked = attackVoteRing.consensus(
                            minVotes = 2,
                            minWeightShare = ATTACK_FALLBACK_SHARE
                        )
                    }
                    if (locked != null) {
                        currentPitchEstimate = locked.estimate
                        liveVoteRing.seed(locked.estimate, LIVE_CONSENSUS_MIN_VOTES)
                        activeMidi = locked.estimate.midiNote
                        currentMidi = locked.estimate.midiNote
                        currentMidis = setOf(activeMidi)
                        state = State.SUSTAINING
                        waitForQuietAfterReject = false
                        quietHops = 0
                        attackVoteRing.clear()
                        resetSmoothRmsHistory()
                        onNoteOn(locked.estimate.midiNote, pendingOnsetMs)
                    } else if (settleHops >= MAX_SETTLE_HOPS) {
                        state = State.IDLE
                        waitForQuietAfterReject = true
                        currentMidi = null
                        currentMidis = emptySet()
                        attackVoteRing.clear()
                    }
                } else if (settleHops >= MAX_SETTLE_HOPS) {
                    state = State.IDLE
                    waitForQuietAfterReject = true
                    currentMidi = null
                    currentMidis = emptySet()
                    attackVoteRing.clear()
                }
            }

            State.SUSTAINING -> {
                hopsSinceOnset++
                activePeakRms = max(activePeakRms, smoothRms)

                // 1) Damper release: either below absolute offset floor OR dropped >27 dB below peak
                //    and below onset threshold (handles lively room resonance close to the piano)
                val dynamicReleaseFloor = max(
                    currentOffsetThreshold,
                    min(activePeakRms * 0.042f, currentOnsetThreshold * 0.80f)
                )
                if (hopRms < dynamicReleaseFloor && smoothRms < dynamicReleaseFloor * 1.15f) {
                    quietHops++
                    if (quietHops >= QUIET_HOPS_TO_RELEASE) {
                        val releasedMidi = activeMidi
                        activeMidi = -1
                        currentMidi = null
                        currentMidis = emptySet()
                        state = State.IDLE
                        waitForQuietAfterReject = false
                        onNoteOff(releasedMidi, timestampMs)
                        return
                    }
                } else {
                    quietHops = 0
                }

                // 2) Re-attack (repeated key strike via SuperFlux/envelope swell, or softer new hammer strike)
                if (hopsSinceOnset >= MIN_NOTE_LENGTH_HOPS && reattackTriggered) {
                    val prevMidi = activeMidi
                    activeMidi = -1
                    currentMidi = null
                    currentMidis = emptySet()
                    onNoteOff(prevMidi, timestampMs)
                    state = State.ATTACK_SETTLING
                    pendingOnsetMs = timestampMs
                    activePeakRms = smoothRms
                    settleHops = 1
                    hopsSinceOnset = 1
                    quietHops = 0
                    waitForQuietAfterReject = false
                    liveVoteRing.clear()
                    attackVoteRing.clear()
                    resetSmoothRmsHistory()
                    return
                }

                // 3) Fast consensus legato pitch change (~64 ms) when playing smoothly without percussive spike
                if (hopsSinceOnset >= MIN_LEGATO_HOPS &&
                    hopRms >= currentOffsetThreshold &&
                    didSampleLiveThisHop
                ) {
                    val legatoConsensus = liveVoteRing.consensus(
                        minVotes = LEGATO_CONFIRM_VOTES,
                        minWeightShare = LEGATO_CONFIRM_SHARE
                    )
                    if (legatoConsensus != null &&
                        legatoConsensus.estimate.confidence >= LEGATO_MIN_CONFIDENCE &&
                        legatoConsensus.estimate.midiNote != activeMidi
                    ) {
                        val candidateMidi = legatoConsensus.estimate.midiNote
                        val isOvertonesDecay =
                            (candidateMidi == activeMidi + 12 || candidateMidi == activeMidi + 19) &&
                                smoothRms < activePeakRms * OCTAVE_DECAY_RMS_RATIO
                        if (!isOvertonesDecay) {
                            val prevMidi = activeMidi
                            onNoteOff(prevMidi, timestampMs)
                            activeMidi = candidateMidi
                            currentMidi = candidateMidi
                            currentMidis = setOf(candidateMidi)
                            currentPitchEstimate = legatoConsensus.estimate
                            activePeakRms = smoothRms
                            hopsSinceOnset = 0
                            resetSmoothRmsHistory()
                            onNoteOn(candidateMidi, max(0L, timestampMs - 32L))
                        }
                    }
                }
            }
        }
    }

    private fun processPolyphonicHop(
        hopRms: Float,
        smoothRms: Float,
        minRecentHopRms: Float,
        minRecentSmoothRms: Float,
        fluxOnsetThisHop: Boolean,
        timestampMs: Long
    ) {
        val liveGate = max(currentOffsetThreshold * 0.65f, 0.0018f)
        if (state == State.IDLE) {
            if (hopRms >= liveGate) {
                livePitchQuietHops = 0
                livePitchHopCounter++
                if (livePitchHopCounter >= LIVE_PITCH_HOP_INTERVAL) {
                    livePitchHopCounter = 0
                    val validSamples = min(totalHopsProcessed * hopSize, polyWindowSize).coerceAtLeast(2048)
                    val detected = polyDetector.detectChords(polyWindow, maxNotes = 2, validSamples = validSamples)
                    if (detected.isNotEmpty()) {
                        currentPitchEstimate = detected.last()
                        currentMidis = detected.map { it.midiNote }.toSet()
                        currentMidi = detected.last().midiNote
                    } else {
                        updateAmbientNoiseFloor(smoothRms, isQuietOrUnpitched = true)
                    }
                }
            } else {
                livePitchHopCounter = 0
                livePitchQuietHops++
                updateAmbientNoiseFloor(smoothRms, isQuietOrUnpitched = true)
                if (livePitchQuietHops >= QUIET_HOPS_TO_RELEASE) {
                    currentPitchEstimate = null
                    currentMidi = null
                    currentMidis = emptySet()
                }
            }
        }

        val effectiveAttackRms = max(hopRms, smoothRms)
        val reattackTriggered = isReattack(hopRms, smoothRms, minRecentHopRms, minRecentSmoothRms, fluxOnsetThisHop)

        when (state) {
            State.IDLE -> {
                if (effectiveAttackRms >= currentOnsetThreshold) {
                    state = State.ATTACK_SETTLING
                    pendingOnsetMs = timestampMs
                    activePeakRms = smoothRms
                    settleHops = 1
                    hopsSinceOnset = 1
                    quietHops = 0
                    polyLeadReachedHop = -1
                    polyAttackVotes.fill(0)
                    polyAttackConfSums.fill(0f)
                    resetSmoothRmsHistory()
                }
            }

            State.ATTACK_SETTLING -> {
                settleHops++
                hopsSinceOnset++
                activePeakRms = max(activePeakRms, smoothRms)
                if (hopRms < currentOffsetThreshold * 0.7f && smoothRms < currentOffsetThreshold && settleHops >= 6) {
                    state = State.IDLE
                    polyAttackVotes.fill(0)
                    polyAttackConfSums.fill(0f)
                    currentMidi = null
                    currentMidis = emptySet()
                    currentPitchEstimate = null
                } else if (settleHops >= POLY_SETTLE_SKIP_HOPS &&
                    (settleHops - POLY_SETTLE_SKIP_HOPS) % ATTACK_SAMPLE_HOP_INTERVAL == 0
                ) {
                    // Use ONLY post-onset samples (excluding pre-onset audio and initial hammer click hop)
                    val cleanPolySamples = ((hopsSinceOnset - 1) * hopSize).coerceIn(2048, polyWindowSize)
                    val detected = polyDetector.detectChords(
                        samples = polyWindow,
                        maxNotes = 2,
                        validSamples = cleanPolySamples
                    )
                    for (est in detected) {
                        val m = est.midiNote
                        if (m in POLY_MIN_MIDI..POLY_MAX_MIDI) {
                            polyAttackVotes[m]++
                            polyAttackConfSums[m] += est.confidence
                        }
                    }
                    if (detected.isNotEmpty()) {
                        currentPitchEstimate = detected.last()
                    }

                    var anyReached3 = false
                    var readyCount2 = 0
                    for (m in POLY_MIN_MIDI..POLY_MAX_MIDI) {
                        val v = polyAttackVotes[m]
                        if (v >= ATTACK_CONFIRM_VOTES) anyReached3 = true
                        if (v >= 2) readyCount2++
                    }
                    if (anyReached3 && polyLeadReachedHop < 0) {
                        polyLeadReachedHop = settleHops
                    }

                    val shouldCommit = (anyReached3 && readyCount2 >= 2) ||
                        (polyLeadReachedHop >= 0 && settleHops >= polyLeadReachedHop + POLY_STAGGER_WAIT_HOPS) ||
                        (settleHops >= MAX_SETTLE_HOPS && readyCount2 >= 1)

                    if (shouldCommit) {
                        commitPolyAttack(pendingOnsetMs)
                    } else if (settleHops >= MAX_SETTLE_HOPS) {
                        state = State.IDLE
                        polyAttackVotes.fill(0)
                        polyAttackConfSums.fill(0f)
                    }
                } else if (settleHops >= MAX_SETTLE_HOPS) {
                    var readyCount2 = 0
                    for (m in POLY_MIN_MIDI..POLY_MAX_MIDI) {
                        if (polyAttackVotes[m] >= 2) readyCount2++
                    }
                    if (readyCount2 >= 1) {
                        commitPolyAttack(pendingOnsetMs)
                    } else {
                        state = State.IDLE
                        polyAttackVotes.fill(0)
                        polyAttackConfSums.fill(0f)
                    }
                }
            }

            State.SUSTAINING -> {
                hopsSinceOnset++
                activePeakRms = max(activePeakRms, smoothRms)

                val dynamicReleaseFloor = max(
                    currentOffsetThreshold,
                    min(activePeakRms * 0.042f, currentOnsetThreshold * 0.80f)
                )
                if (hopRms < dynamicReleaseFloor && smoothRms < dynamicReleaseFloor * 1.15f) {
                    quietHops++
                    if (quietHops >= QUIET_HOPS_TO_RELEASE) {
                        val toRelease = activePolyMidis.sorted()
                        activePolyMidis.clear()
                        polyConfirmCounts.fill(0)
                        polyAbsentCounts.fill(0)
                        polyReattackScanRemaining = 0
                        currentMidi = null
                        currentMidis = emptySet()
                        currentPitchEstimate = null
                        state = State.IDLE
                        for (midi in toRelease) {
                            onNoteOff(midi, timestampMs)
                        }
                        return
                    }
                } else {
                    quietHops = 0
                }

                // Trigger brisk scan on new strike over sustained bass (without dropping sustained bass note)
                if (hopsSinceOnset >= MIN_NOTE_LENGTH_HOPS &&
                    polyReattackScanRemaining == 0 &&
                    reattackTriggered
                ) {
                    polyReattackScanRemaining = POLY_REATTACK_SCAN_HOPS
                    polyReattackNewNoteDetected = false
                    pendingOnsetMs = timestampMs
                    hopsSinceOnset = 0
                    resetSmoothRmsHistory()
                }

                val isReattackTick = polyReattackScanRemaining > 0 && (polyReattackScanRemaining % 2 == 0)
                if (polyReattackScanRemaining > 0) {
                    polyReattackScanRemaining--
                }

                polySampleCounter++
                val isRegularTick = polySampleCounter >= POLY_SUSTAIN_HOP_INTERVAL
                if (isRegularTick) {
                    polySampleCounter = 0
                }

                if ((isRegularTick || isReattackTick) && hopRms >= currentOffsetThreshold) {
                    val scanSamples = if (polyReattackScanRemaining > 0) {
                        max(2560, min(polyWindowSize, (hopsSinceOnset + 8) * hopSize))
                    } else {
                        polyWindowSize
                    }
                    val detected = polyDetector.detectChords(
                        samples = polyWindow,
                        maxNotes = 2,
                        validSamples = scanSamples
                    )
                    val requiredConfirm = if (polyReattackScanRemaining > 0 || isReattackTick) 2 else POLY_SUSTAIN_CONFIRM_COUNT
                    var updated = false

                    for (m in POLY_MIN_MIDI..POLY_MAX_MIDI) {
                        val isDetected = detected.any { it.midiNote == m }
                        if (isDetected) {
                            polyAbsentCounts[m] = 0
                            polyConfirmCounts[m]++
                            if (m !in activePolyMidis && polyConfirmCounts[m] >= requiredConfirm) {
                                activePolyMidis.add(m)
                                polyReattackNewNoteDetected = true
                                updated = true
                                val onsetTs = if (polyReattackScanRemaining > 0) pendingOnsetMs else max(0L, timestampMs - 28L)
                                onNoteOn(m, onsetTs)
                            }
                        } else {
                            polyConfirmCounts[m] = 0
                            if (m in activePolyMidis) {
                                polyAbsentCounts[m]++
                                if (polyAbsentCounts[m] >= POLY_SUSTAIN_ABSENT_COUNT) {
                                    activePolyMidis.remove(m)
                                    updated = true
                                    onNoteOff(m, timestampMs)
                                }
                            }
                        }
                    }

                    // If a genuine strike finished scanning with no pitch change (same melody note re-struck),
                    // re-trigger the upper active voice without disturbing any held lower bass voice.
                    if (isReattackTick && polyReattackScanRemaining == 0 && !polyReattackNewNoteDetected) {
                        val repeatedUpperMidi = activePolyMidis.maxOrNull()
                        if (repeatedUpperMidi != null) {
                            onNoteOff(repeatedUpperMidi, timestampMs)
                            onNoteOn(repeatedUpperMidi, pendingOnsetMs)
                            updated = true
                        }
                    }

                    if (updated || detected.isNotEmpty()) {
                        currentMidis = activePolyMidis.toSet()
                        currentMidi = activePolyMidis.maxOrNull() ?: detected.lastOrNull()?.midiNote
                        if (detected.isNotEmpty()) {
                            currentPitchEstimate = detected.last()
                        }
                    }
                }
            }
        }
    }

    private fun commitPolyAttack(onsetMs: Long) {
        var best1 = -1
        var best1Score = 0f
        var best2 = -1
        var best2Score = 0f

        for (m in POLY_MIN_MIDI..POLY_MAX_MIDI) {
            val v = polyAttackVotes[m]
            if (v >= 2) {
                val score = v * 10f + (polyAttackConfSums[m] / v)
                if (score > best1Score) {
                    best2 = best1
                    best2Score = best1Score
                    best1 = m
                    best1Score = score
                } else if (score > best2Score) {
                    best2 = m
                    best2Score = score
                }
            }
        }

        val committed = mutableListOf<Int>()
        if (best1 >= 0) committed.add(best1)
        if (best2 >= 0) committed.add(best2)
        committed.sort()

        activePolyMidis.clear()
        polyConfirmCounts.fill(0)
        polyAbsentCounts.fill(0)
        polyAttackVotes.fill(0)
        polyAttackConfSums.fill(0f)
        polySampleCounter = 0
        polyReattackScanRemaining = 0

        for (m in committed) {
            activePolyMidis.add(m)
            polyConfirmCounts[m] = POLY_SUSTAIN_CONFIRM_COUNT
        }
        currentMidis = activePolyMidis.toSet()
        currentMidi = committed.lastOrNull()
        currentPitchEstimate = committed.lastOrNull()?.let { midi ->
            PitchEstimate(
                frequencyHz = MidiUtils.midiToFrequency(midi).toFloat(),
                midiNote = midi,
                confidence = 0.90f
            )
        }
        state = State.SUSTAINING
        hopsSinceOnset = 0
        quietHops = 0
        resetSmoothRmsHistory()

        for (m in committed) {
            onNoteOn(m, onsetMs)
        }
    }

    private fun updateAmbientNoiseFloor(smoothRms: Float, isQuietOrUnpitched: Boolean) {
        if (!isQuietOrUnpitched || smoothRms <= 1e-6f) return
        if (smoothRms < adaptiveNoiseFloorRms) {
            // Fast downward relaxation toward quieter room conditions
            adaptiveNoiseFloorRms = max(0.0008f, adaptiveNoiseFloorRms * 0.92f + smoothRms * 0.08f)
            recomputeThresholds()
        } else if (smoothRms < adaptiveNoiseFloorRms * 4.5f) {
            // Very slow upward drift (~4s time constant) for steady room HVAC/fan hum
            adaptiveNoiseFloorRms = min(0.035f, adaptiveNoiseFloorRms * 0.9988f + smoothRms * 0.0012f)
            recomputeThresholds()
        }
    }

    private fun recentMinHopRms(): Float {
        if (hopRmsHistoryCount == 0) return prevHopRms
        var minVal = Float.MAX_VALUE
        for (i in 0 until hopRmsHistoryCount) {
            if (hopRmsHistory[i] < minVal) {
                minVal = hopRmsHistory[i]
            }
        }
        return minVal
    }

    private fun recordHopRms(rms: Float) {
        hopRmsHistory[hopRmsHistoryIndex] = rms
        hopRmsHistoryIndex = (hopRmsHistoryIndex + 1) % HOP_RMS_HISTORY_HOPS
        if (hopRmsHistoryCount < HOP_RMS_HISTORY_HOPS) {
            hopRmsHistoryCount++
        }
    }

    private fun recentMinSmoothRms(): Float {
        if (smoothRmsHistoryCount == 0) return prevSmoothRms
        var minVal = Float.MAX_VALUE
        for (i in 0 until smoothRmsHistoryCount) {
            if (smoothRmsHistory[i] < minVal) {
                minVal = smoothRmsHistory[i]
            }
        }
        return minVal
    }

    private fun recordSmoothRms(rms: Float) {
        smoothRmsHistory[smoothRmsHistoryIndex] = rms
        smoothRmsHistoryIndex = (smoothRmsHistoryIndex + 1) % REATTACK_HISTORY_HOPS
        if (smoothRmsHistoryCount < REATTACK_HISTORY_HOPS) {
            smoothRmsHistoryCount++
        }
    }

    private fun resetSmoothRmsHistory() {
        hopRmsHistory.fill(0f)
        hopRmsHistoryIndex = 0
        hopRmsHistoryCount = 0
        smoothRmsHistory.fill(0f)
        smoothRmsHistoryIndex = 0
        smoothRmsHistoryCount = 0
        smoothRiseStreak = 0
    }

    private fun isReattack(
        hopRms: Float,
        smoothRms: Float,
        minRecentHopRms: Float,
        minRecentSmoothRms: Float,
        fluxOnsetThisHop: Boolean
    ): Boolean {
        val activeEnergy = max(hopRms, smoothRms)
        if (activeEnergy < currentOnsetThreshold) return false
        if (fluxOnsetThisHop &&
            (minRecentHopRms <= 1e-6f || max(hopRms, prevHopRms) >= minRecentHopRms * 1.15f) &&
            (minRecentSmoothRms <= 1e-6f || smoothRms >= minRecentSmoothRms * 1.07f) &&
            smoothRms >= prevSmoothRms * 0.98f
        ) {
            return true
        }
        return smoothRms >= currentOnsetThreshold &&
            smoothRiseStreak >= 2 &&
            (minRecentSmoothRms <= 1e-6f || smoothRms >= minRecentSmoothRms * SMOOTH_RMS_REATTACK_RATIO)
    }

    private fun recomputeThresholds() {
        currentOnsetThreshold = max(adaptiveNoiseFloorRms * 3.0f, 0.006f) * sensitivityMultiplier
        currentOffsetThreshold = max(adaptiveNoiseFloorRms * 1.5f, 0.003f) * sensitivityMultiplier
    }

    companion object {
        private const val SMOOTH_RMS_WINDOW_SAMPLES = 1024 // 21.3 ms (~2.8 cycles at C3, immune to beating)
        private const val HOP_RMS_HISTORY_HOPS = 6
        private const val FLUX_HOP_INTERVAL = 2            // 10.7 ms SuperFlux frame step
        private const val SETTLE_SKIP_HOPS = 6             // ~32 ms transient skip before attack votes
        private const val ATTACK_SAMPLE_HOP_INTERVAL = 2   // ~10.7 ms per attack vote
        private const val ATTACK_VOTE_WINDOW_SIZE = 7
        private const val ATTACK_CONFIRM_VOTES = 3
        private const val ATTACK_CONFIRM_SHARE = 0.55f
        private const val ATTACK_FALLBACK_SHARE = 0.60f
        private const val MAX_SETTLE_HOPS = 18             // ~96 ms max wait for attack consensus
        private const val QUIET_HOPS_TO_RELEASE = 6        // ~32 ms below sustain floor
        private const val LIVE_PITCH_HOP_INTERVAL = 2      // ~10.7 ms live consensus cadence (2x faster!)
        private const val LIVE_VOTE_WINDOW_SIZE = 7        // ~75 ms rolling consensus window
        private const val LIVE_CONSENSUS_MIN_VOTES = 3
        private const val LIVE_CONSENSUS_MIN_SHARE = 0.55f
        private const val LIVE_LOCK_CONFIDENCE = 0.72f
        private const val RECOVERY_MIN_VOTES = 4
        private const val RECOVERY_MIN_SHARE = 0.65f
        private const val MIN_NOTE_LENGTH_HOPS = 18        // ~96 ms refractory period
        private const val MIN_LEGATO_HOPS = 12             // ~64 ms before smooth legato pitch transition
        private const val LEGATO_CONFIRM_VOTES = 4
        private const val LEGATO_CONFIRM_SHARE = 0.68f
        private const val LEGATO_MIN_CONFIDENCE = 0.76f
        private const val OCTAVE_DECAY_RMS_RATIO = 0.50f
        private const val REATTACK_HISTORY_HOPS = 10
        private const val SMOOTH_RMS_REATTACK_RATIO = 1.75f

        private const val POLY_MIN_MIDI = 36 // C2
        private const val POLY_MAX_MIDI = 84 // C6
        private const val POLY_SETTLE_SKIP_HOPS = 8        // ~42.7 ms post-onset clean slice
        private const val POLY_STAGGER_WAIT_HOPS = 4
        private const val POLY_SUSTAIN_HOP_INTERVAL = 3    // ~16 ms poly sustain check
        private const val POLY_SUSTAIN_CONFIRM_COUNT = 3
        private const val POLY_SUSTAIN_ABSENT_COUNT = 4
        private const val POLY_REATTACK_SCAN_HOPS = 6
    }
}
