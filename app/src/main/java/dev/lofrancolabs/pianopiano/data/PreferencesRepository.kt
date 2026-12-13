package dev.lofrancolabs.pianopiano.data

import android.content.Context
import androidx.core.content.edit
import dev.lofrancolabs.pianopiano.domain.PlayerProgress
import dev.lofrancolabs.pianopiano.domain.ReviewPromptState
import dev.lofrancolabs.pianopiano.model.BeginnerDifficulty
import dev.lofrancolabs.pianopiano.model.HandMode
import dev.lofrancolabs.pianopiano.model.MicSensitivity
import dev.lofrancolabs.pianopiano.model.MicSourceMode
import dev.lofrancolabs.pianopiano.model.NoteNamingSystem

class PreferencesRepository(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadNoteNaming(): NoteNamingSystem {
        val raw = prefs.getString(KEY_NOTE_NAMING, NoteNamingSystem.ENGLISH.name)
        return runCatching { NoteNamingSystem.valueOf(raw ?: NoteNamingSystem.ENGLISH.name) }
            .getOrDefault(NoteNamingSystem.ENGLISH)
    }

    fun saveNoteNaming(naming: NoteNamingSystem) {
        prefs.edit { putString(KEY_NOTE_NAMING, naming.name) }
    }

    fun loadRandomDifficulty(): BeginnerDifficulty {
        val raw = prefs.getString(KEY_RANDOM_DIFFICULTY, BeginnerDifficulty.BEGINNER.name)
        return runCatching { BeginnerDifficulty.valueOf(raw ?: BeginnerDifficulty.BEGINNER.name) }
            .getOrDefault(BeginnerDifficulty.BEGINNER)
    }

    fun saveRandomDifficulty(difficulty: BeginnerDifficulty) {
        prefs.edit { putString(KEY_RANDOM_DIFFICULTY, difficulty.name) }
    }

    fun loadHandMode(): HandMode {
        val raw = prefs.getString(KEY_HAND_MODE, HandMode.RIGHT_HAND.name)
        return runCatching { HandMode.valueOf(raw ?: HandMode.RIGHT_HAND.name) }
            .getOrDefault(HandMode.RIGHT_HAND)
    }

    fun saveHandMode(mode: HandMode) {
        prefs.edit { putString(KEY_HAND_MODE, mode.name) }
    }

    fun loadProgress(): PlayerProgress {
        return PlayerProgress(
            totalXp = prefs.getInt(KEY_TOTAL_XP, 0).coerceAtLeast(0),
            exercisesCompleted = prefs.getInt(KEY_EXERCISES_COMPLETED, 0).coerceAtLeast(0)
        )
    }

    fun saveProgress(progress: PlayerProgress) {
        prefs.edit {
            putInt(KEY_TOTAL_XP, progress.totalXp)
            putInt(KEY_EXERCISES_COMPLETED, progress.exercisesCompleted)
        }
    }

    fun nextRandomSequence(): Int {
        val current = prefs.getInt(KEY_RANDOM_SEQ, 1).coerceAtLeast(1)
        prefs.edit { putInt(KEY_RANDOM_SEQ, current + 1) }
        return current
    }

    fun loadMicSensitivity(): MicSensitivity {
        val raw = prefs.getString(KEY_MIC_SENSITIVITY, MicSensitivity.NORMAL.name)
        return runCatching { MicSensitivity.valueOf(raw ?: MicSensitivity.NORMAL.name) }
            .getOrDefault(MicSensitivity.NORMAL)
    }

    fun saveMicSensitivity(sensitivity: MicSensitivity) {
        prefs.edit { putString(KEY_MIC_SENSITIVITY, sensitivity.name) }
    }

    fun loadMicSourceMode(): MicSourceMode {
        val raw = prefs.getString(KEY_MIC_SOURCE_MODE, MicSourceMode.RAW.name)
        return runCatching { MicSourceMode.valueOf(raw ?: MicSourceMode.RAW.name) }
            .getOrDefault(MicSourceMode.RAW)
    }

    fun saveMicSourceMode(mode: MicSourceMode) {
        prefs.edit { putString(KEY_MIC_SOURCE_MODE, mode.name) }
    }

    fun loadBpm(defaultBpm: Int = 60): Int {
        return prefs.getInt(KEY_BPM, defaultBpm)
    }

    fun saveBpm(bpm: Int) {
        prefs.edit { putInt(KEY_BPM, bpm) }
    }

    fun hasPendingTipPurchase(): Boolean {
        return prefs.getBoolean(KEY_PENDING_TIP_PURCHASE, false)
    }

    fun setPendingTipPurchase(pending: Boolean) {
        prefs.edit { putBoolean(KEY_PENDING_TIP_PURCHASE, pending) }
    }

    fun loadReviewPromptState(): ReviewPromptState {
        return ReviewPromptState(
            hasRated = prefs.getBoolean(KEY_REVIEW_HAS_RATED, false),
            optedOut = prefs.getBoolean(KEY_REVIEW_OPTED_OUT, false),
            promptCount = prefs.getInt(KEY_REVIEW_PROMPT_COUNT, 0).coerceAtLeast(0),
            lastPromptAtMs = prefs.getLong(KEY_REVIEW_LAST_PROMPT_AT_MS, 0L).coerceAtLeast(0L),
            lastPromptExercisesCompleted = prefs.getInt(KEY_REVIEW_LAST_PROMPT_EXERCISES, 0).coerceAtLeast(0)
        )
    }

    fun saveReviewPromptState(state: ReviewPromptState) {
        prefs.edit {
            putBoolean(KEY_REVIEW_HAS_RATED, state.hasRated)
            putBoolean(KEY_REVIEW_OPTED_OUT, state.optedOut)
            putInt(KEY_REVIEW_PROMPT_COUNT, state.promptCount.coerceAtLeast(0))
            putLong(KEY_REVIEW_LAST_PROMPT_AT_MS, state.lastPromptAtMs.coerceAtLeast(0L))
            putInt(KEY_REVIEW_LAST_PROMPT_EXERCISES, state.lastPromptExercisesCompleted.coerceAtLeast(0))
        }
    }

    companion object {
        private const val PREFS_NAME = "piano_piano_prefs"
        private const val KEY_NOTE_NAMING = "note_naming"
        private const val KEY_RANDOM_DIFFICULTY = "random_difficulty"
        private const val KEY_HAND_MODE = "hand_mode"
        private const val KEY_TOTAL_XP = "total_xp"
        private const val KEY_EXERCISES_COMPLETED = "exercises_completed"
        private const val KEY_RANDOM_SEQ = "random_seq"
        private const val KEY_MIC_SENSITIVITY = "mic_sensitivity"
        private const val KEY_MIC_SOURCE_MODE = "mic_source_mode"
        private const val KEY_BPM = "bpm"
        private const val KEY_PENDING_TIP_PURCHASE = "pending_tip_purchase"
        private const val KEY_REVIEW_HAS_RATED = "review_has_rated"
        private const val KEY_REVIEW_OPTED_OUT = "review_opted_out"
        private const val KEY_REVIEW_PROMPT_COUNT = "review_prompt_count"
        private const val KEY_REVIEW_LAST_PROMPT_AT_MS = "review_last_prompt_at_ms"
        private const val KEY_REVIEW_LAST_PROMPT_EXERCISES = "review_last_prompt_exercises"
    }
}
