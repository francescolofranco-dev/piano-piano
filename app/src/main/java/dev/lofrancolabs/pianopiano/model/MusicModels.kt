package dev.lofrancolabs.pianopiano.model

import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

enum class NoteNamingSystem(val displayName: String, val example: String) {
    ENGLISH("English (C, D, E)", "C4, F#4, G4"),
    SOLFEGE("Italian / Spanish (Do, Re, Mi)", "Do4, Fa#4, Sol4"),
    DUAL("Both (C / Do)", "C4 / Do4")
}

enum class HandCueLevel {
    FULL,
    SUBTLE,
    NONE
}

data class DifficultyAssists(
    val showNoteNames: Boolean,
    val showFingerNumbers: Boolean,
    val sparseFingerNumbers: Boolean = false,
    val handCueLevel: HandCueLevel,
    val showSustainRibbons: Boolean,
    val showLiveNoteHighlights: Boolean,
    val showLiveFeedbackBadges: Boolean,
    val showBeatGrid: Boolean,
    val showBeatFlash: Boolean,
    val showPlayingBeatCounter: Boolean,
    val showExerciseProgressBar: Boolean,
    val showLiveHeardNoteDuringPlay: Boolean,
    val minimalActiveUi: Boolean
)

enum class BeginnerDifficulty(
    val label: String,
    val shortTag: String,
    val description: String,
    val baseXp: Int
) {
    BEGINNER("Beginner", "Beginner", "C4–E4 • 6–8 bars", 30),
    INTERMEDIATE("Intermediate", "Intermediate", "C4–G4 • 10–12 bars", 50),
    ADVANCED("Advanced", "Advanced", "C4–C5 • 16–20 bars", 75);

    val assists: DifficultyAssists
        get() = when (this) {
            BEGINNER -> DifficultyAssists(
                showNoteNames = true,
                showFingerNumbers = true,
                sparseFingerNumbers = false,
                handCueLevel = HandCueLevel.FULL,
                showSustainRibbons = true,
                showLiveNoteHighlights = true,
                showLiveFeedbackBadges = true,
                showBeatGrid = true,
                showBeatFlash = true,
                showPlayingBeatCounter = true,
                showExerciseProgressBar = true,
                showLiveHeardNoteDuringPlay = true,
                minimalActiveUi = false
            )

            INTERMEDIATE -> DifficultyAssists(
                showNoteNames = false,
                showFingerNumbers = true,
                sparseFingerNumbers = true,
                handCueLevel = HandCueLevel.SUBTLE,
                showSustainRibbons = true,
                showLiveNoteHighlights = true,
                showLiveFeedbackBadges = false,
                showBeatGrid = false,
                showBeatFlash = true,
                showPlayingBeatCounter = false,
                showExerciseProgressBar = false,
                showLiveHeardNoteDuringPlay = false,
                minimalActiveUi = false
            )

            ADVANCED -> DifficultyAssists(
                showNoteNames = false,
                showFingerNumbers = false,
                sparseFingerNumbers = false,
                handCueLevel = HandCueLevel.NONE,
                showSustainRibbons = false,
                showLiveNoteHighlights = false,
                showLiveFeedbackBadges = false,
                showBeatGrid = false,
                showBeatFlash = false,
                showPlayingBeatCounter = false,
                showExerciseProgressBar = false,
                showLiveHeardNoteDuringPlay = false,
                minimalActiveUi = true
            )
        }
}

enum class PianoHand(val shortLabel: String) {
    RIGHT("R"),
    LEFT("L")
}

enum class HandMode(
    val label: String,
    val subtitle: String,
    val shortLabel: String
) {
    RIGHT_HAND("Right Hand", "1 Hand • R", "RH"),
    LEFT_HAND("Left Hand", "1 Hand • L", "LH"),
    BOTH_ALTERNATING("Two Hands", "Alternating", "2H Alt"),
    BOTH_TOGETHER("Together", "Both at once", "2H Sync")
}

object MidiUtils {
    private val englishNames = arrayOf(
        "C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"
    )
    private val solfegeNames = arrayOf(
        "Do", "Do#", "Re", "Re#", "Mi", "Fa", "Fa#", "Sol", "Sol#", "La", "La#", "Si"
    )
    private val diatonicInOctave = intArrayOf(0, 0, 1, 1, 2, 3, 3, 4, 4, 5, 5, 6)

    fun midiToName(
        midi: Int,
        naming: NoteNamingSystem = NoteNamingSystem.ENGLISH,
        includeOctave: Boolean = true
    ): String {
        val semitone = ((midi % 12) + 12) % 12
        val octave = Math.floorDiv(midi, 12) - 1
        return when (naming) {
            NoteNamingSystem.ENGLISH -> {
                val base = englishNames[semitone]
                if (includeOctave) "$base$octave" else base
            }
            NoteNamingSystem.SOLFEGE -> {
                val base = solfegeNames[semitone]
                if (includeOctave) "$base$octave" else base
            }
            NoteNamingSystem.DUAL -> {
                val eng = englishNames[semitone]
                val sol = solfegeNames[semitone]
                if (includeOctave) "$eng$octave/$sol$octave" else "$eng/$sol"
            }
        }
    }

    fun midiToFrequency(midi: Int): Double = 440.0 * 2.0.pow((midi - 69) / 12.0)

    fun frequencyToMidi(freqHz: Double): Int {
        require(freqHz > 0.0) { "Frequency must be positive: $freqHz" }
        return (69.0 + 12.0 * ln(freqHz / 440.0) / ln(2.0)).roundToInt()
    }

    fun isBlackKey(midi: Int): Boolean {
        return when (((midi % 12) + 12) % 12) {
            1, 3, 6, 8, 10 -> true
            else -> false
        }
    }

    /**
     * Diatonic step relative to E4 (bottom line of treble clef = 0).
     * C4 (Middle C) = -2, D4 = -1, E4 = 0, G4 = 2, C5 = 5, G5 = 9.
     */
    fun trebleStaffStepFromE4(midi: Int): Int {
        val octave = Math.floorDiv(midi, 12) - 1
        val semitone = ((midi % 12) + 12) % 12
        val absoluteDiatonic = octave * 7 + diatonicInOctave[semitone]
        return absoluteDiatonic - 30 // 4 * 7 + 2 (E4)
    }

    /**
     * Diatonic step relative to G2 (bottom line of bass clef = 0).
     * G2 = 0, C3 = 3, F3 = 6, A3 = 8, B3 = 9, C4 (Middle C ledger line) = 10.
     */
    fun bassStaffStepFromG2(midi: Int): Int {
        val octave = Math.floorDiv(midi, 12) - 1
        val semitone = ((midi % 12) + 12) % 12
        val absoluteDiatonic = octave * 7 + diatonicInOctave[semitone]
        return absoluteDiatonic - 18 // 2 * 7 + 4 (G2)
    }
}

data class NoteEvent(
    val midiNote: Int?, // null represents a musical rest
    val startBeat: Float,
    val durationBeats: Float,
    val fingerHint: Int? = null,
    val hand: PianoHand = PianoHand.RIGHT
) {
    val isRest: Boolean get() = midiNote == null
}

data class Exercise(
    val id: String,
    val title: String,
    val subtitle: String,
    val focusTag: String,
    val defaultBpm: Int,
    val beatsPerBar: Int = 4,
    val difficulty: BeginnerDifficulty = BeginnerDifficulty.BEGINNER,
    val handMode: HandMode = HandMode.RIGHT_HAND,
    val notes: List<NoteEvent>
) {
    val totalBeats: Float
        get() = notes.maxOfOrNull { it.startBeat + it.durationBeats } ?: 0f

    val usesLeftHand: Boolean
        get() = handMode != HandMode.RIGHT_HAND || notes.any { !it.isRest && it.hand == PianoHand.LEFT }

    val usesRightHand: Boolean
        get() = handMode != HandMode.LEFT_HAND || notes.any { !it.isRest && it.hand == PianoHand.RIGHT }

    val usesGrandStaff: Boolean
        get() = usesLeftHand && usesRightHand

    val hasSimultaneousNotes: Boolean
        get() {
            if (handMode == HandMode.BOTH_TOGETHER) return true
            val pitched = notes.filter { !it.isRest }
            for (i in pitched.indices) {
                val a = pitched[i]
                val aEnd = a.startBeat + a.durationBeats
                for (j in i + 1 until pitched.size) {
                    val b = pitched[j]
                    val bEnd = b.startBeat + b.durationBeats
                    if (a.startBeat < bEnd - 0.001f && b.startBeat < aEnd - 0.001f) {
                        return true
                    }
                }
            }
            return false
        }
}

enum class MicSensitivity(
    val label: String,
    val thresholdMultiplier: Float
) {
    LOW("Low", 1.8f),
    NORMAL("Normal", 1.0f),
    HIGH("High", 0.5f)
}

enum class MicSourceMode(val label: String) {
    RAW("Raw"),
    STANDARD("Standard")
}

enum class SessionPhase {
    IDLE,
    CALIBRATING,
    PREVIEWING,
    COUNT_IN,
    PLAYING,
    COMPLETED
}

enum class PitchVerdict {
    PENDING,
    CORRECT,
    WRONG_KEY
}

enum class TimingVerdict {
    PENDING,
    PERFECT,
    TOO_SOON,
    TOO_LATE,
    MISSED
}

enum class DurationVerdict {
    PENDING,
    GOOD,
    TOO_SHORT,
    TOO_LONG
}

data class NoteEvaluation(
    val targetIndex: Int,
    val noteEventIndex: Int,
    val expectedMidi: Int,
    val expectedStartMs: Long,
    val expectedEndMs: Long,
    val hand: PianoHand = PianoHand.RIGHT,
    val playedMidi: Int? = null,
    val onsetDeltaMs: Long? = null,
    val actualDurationMs: Long? = null,
    val activeHoldStartMs: Long? = null,
    val activeHoldEndMs: Long? = null,
    val pitchVerdict: PitchVerdict = PitchVerdict.PENDING,
    val timingVerdict: TimingVerdict = TimingVerdict.PENDING,
    val durationVerdict: DurationVerdict = DurationVerdict.PENDING
) {
    val expectedDurationMs: Long get() = (expectedEndMs - expectedStartMs).coerceAtLeast(1L)

    val isEvaluated: Boolean
        get() = timingVerdict != TimingVerdict.PENDING || pitchVerdict != PitchVerdict.PENDING

    fun feedbackBadgeText(naming: NoteNamingSystem = NoteNamingSystem.ENGLISH): String? {
        if (timingVerdict == TimingVerdict.MISSED) return "Missed"
        if (pitchVerdict == PitchVerdict.WRONG_KEY && playedMidi != null) {
            return "Wrong: ${MidiUtils.midiToName(playedMidi, naming)}"
        }
        if (timingVerdict == TimingVerdict.TOO_SOON && onsetDeltaMs != null) {
            return "Too soon! (${onsetDeltaMs}ms)"
        }
        if (timingVerdict == TimingVerdict.TOO_LATE && onsetDeltaMs != null) {
            return "Too late! (+${onsetDeltaMs}ms)"
        }
        if (durationVerdict == DurationVerdict.TOO_SHORT) return "Too short!"
        if (durationVerdict == DurationVerdict.TOO_LONG) return "Too long!"
        if (timingVerdict == TimingVerdict.PERFECT &&
            (durationVerdict == DurationVerdict.GOOD || durationVerdict == DurationVerdict.PENDING)
        ) {
            return "Perfect!"
        }
        return null
    }
}

data class ExerciseSummary(
    val exerciseId: String,
    val exerciseTitle: String,
    val pitchAccuracyPercent: Int,
    val timingAccuracyPercent: Int,
    val durationAccuracyPercent: Int,
    val averageOnsetOffsetMs: Int,
    val totalNotes: Int,
    val evaluations: List<NoteEvaluation>
)
