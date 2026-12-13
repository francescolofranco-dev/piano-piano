package dev.lofrancolabs.pianopiano.domain

data class ReviewPromptState(
    val hasRated: Boolean = false,
    val optedOut: Boolean = false,
    val promptCount: Int = 0,
    val lastPromptAtMs: Long = 0L,
    val lastPromptExercisesCompleted: Int = 0
)

object ReviewPromptPolicy {
    const val MIN_EXERCISES_BEFORE_FIRST_PROMPT = 3
    const val MIN_EXERCISES_BETWEEN_PROMPTS = 5
    const val COOLDOWN_MS = 3L * 24L * 60L * 60L * 1000L
    const val MAX_PROMPTS = 3

    fun shouldShowPrompt(
        state: ReviewPromptState,
        exercisesCompleted: Int,
        xpEarnedInRun: Int,
        nowMs: Long
    ): Boolean {
        if (state.hasRated || state.optedOut) return false
        if (xpEarnedInRun <= 0) return false
        if (exercisesCompleted < MIN_EXERCISES_BEFORE_FIRST_PROMPT) return false
        if (state.promptCount >= MAX_PROMPTS) return false

        if (state.promptCount > 0) {
            val exercisesSinceLastPrompt = exercisesCompleted - state.lastPromptExercisesCompleted
            if (exercisesSinceLastPrompt < MIN_EXERCISES_BETWEEN_PROMPTS) return false
            val elapsedMs = nowMs - state.lastPromptAtMs
            if (elapsedMs < COOLDOWN_MS) return false
        }

        return true
    }

    fun onPromptShown(
        state: ReviewPromptState,
        exercisesCompleted: Int,
        nowMs: Long
    ): ReviewPromptState {
        return state.copy(
            promptCount = state.promptCount + 1,
            lastPromptAtMs = nowMs.coerceAtLeast(0L),
            lastPromptExercisesCompleted = exercisesCompleted.coerceAtLeast(0)
        )
    }

    fun onRated(state: ReviewPromptState): ReviewPromptState {
        return state.copy(hasRated = true)
    }

    fun onOptedOut(state: ReviewPromptState): ReviewPromptState {
        return state.copy(optedOut = true)
    }
}
