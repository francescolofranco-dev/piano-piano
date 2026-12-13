package dev.lofrancolabs.pianopiano.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewPromptPolicyTest {

    private val baseTimeMs = 1_750_000_000_000L

    @Test
    fun waitsUntilMinimumCompletedExercisesAndRequiresAttemptedRun() {
        val initial = ReviewPromptState()

        assertFalse(
            ReviewPromptPolicy.shouldShowPrompt(
                state = initial,
                exercisesCompleted = 0,
                xpEarnedInRun = 50,
                nowMs = baseTimeMs
            )
        )
        assertFalse(
            ReviewPromptPolicy.shouldShowPrompt(
                state = initial,
                exercisesCompleted = 2,
                xpEarnedInRun = 50,
                nowMs = baseTimeMs
            )
        )
        // Even with enough exercises completed, an unattempted run (0 XP) should not prompt.
        assertFalse(
            ReviewPromptPolicy.shouldShowPrompt(
                state = initial,
                exercisesCompleted = 3,
                xpEarnedInRun = 0,
                nowMs = baseTimeMs
            )
        )
        assertTrue(
            ReviewPromptPolicy.shouldShowPrompt(
                state = initial,
                exercisesCompleted = 3,
                xpEarnedInRun = 45,
                nowMs = baseTimeMs
            )
        )
    }

    @Test
    fun enforcesBothExerciseGapAndTimeCooldownBetweenPrompts() {
        val afterFirstPrompt = ReviewPromptPolicy.onPromptShown(
            state = ReviewPromptState(),
            exercisesCompleted = 3,
            nowMs = baseTimeMs
        )
        assertEquals(1, afterFirstPrompt.promptCount)
        assertEquals(baseTimeMs, afterFirstPrompt.lastPromptAtMs)
        assertEquals(3, afterFirstPrompt.lastPromptExercisesCompleted)

        // Immediately after: blocked.
        assertFalse(
            ReviewPromptPolicy.shouldShowPrompt(
                state = afterFirstPrompt,
                exercisesCompleted = 4,
                xpEarnedInRun = 50,
                nowMs = baseTimeMs + 1_000L
            )
        )

        // Enough additional exercises, but within cooldown period: blocked.
        assertFalse(
            ReviewPromptPolicy.shouldShowPrompt(
                state = afterFirstPrompt,
                exercisesCompleted = 10,
                xpEarnedInRun = 50,
                nowMs = baseTimeMs + ReviewPromptPolicy.COOLDOWN_MS - 1L
            )
        )

        // Cooldown elapsed, but fewer than required additional exercises: blocked.
        assertFalse(
            ReviewPromptPolicy.shouldShowPrompt(
                state = afterFirstPrompt,
                exercisesCompleted = 7,
                xpEarnedInRun = 50,
                nowMs = baseTimeMs + ReviewPromptPolicy.COOLDOWN_MS + 1_000L
            )
        )

        // Clock moved backwards: blocked safely.
        assertFalse(
            ReviewPromptPolicy.shouldShowPrompt(
                state = afterFirstPrompt,
                exercisesCompleted = 12,
                xpEarnedInRun = 50,
                nowMs = baseTimeMs - 10_000L
            )
        )

        // Both cooldown and exercise threshold met: eligible for second prompt.
        assertTrue(
            ReviewPromptPolicy.shouldShowPrompt(
                state = afterFirstPrompt,
                exercisesCompleted = 8,
                xpEarnedInRun = 50,
                nowMs = baseTimeMs + ReviewPromptPolicy.COOLDOWN_MS
            )
        )
    }

    @Test
    fun stopsPromptingAfterRatedOptedOutOrMaxPrompts() {
        val rated = ReviewPromptPolicy.onRated(ReviewPromptState())
        assertTrue(rated.hasRated)
        assertFalse(
            ReviewPromptPolicy.shouldShowPrompt(
                state = rated,
                exercisesCompleted = 20,
                xpEarnedInRun = 80,
                nowMs = baseTimeMs
            )
        )

        val optedOut = ReviewPromptPolicy.onOptedOut(ReviewPromptState())
        assertTrue(optedOut.optedOut)
        assertFalse(
            ReviewPromptPolicy.shouldShowPrompt(
                state = optedOut,
                exercisesCompleted = 20,
                xpEarnedInRun = 80,
                nowMs = baseTimeMs
            )
        )

        var state = ReviewPromptState()
        var time = baseTimeMs
        var completed = ReviewPromptPolicy.MIN_EXERCISES_BEFORE_FIRST_PROMPT
        repeat(ReviewPromptPolicy.MAX_PROMPTS) {
            assertTrue(
                ReviewPromptPolicy.shouldShowPrompt(
                    state = state,
                    exercisesCompleted = completed,
                    xpEarnedInRun = 60,
                    nowMs = time
                )
            )
            state = ReviewPromptPolicy.onPromptShown(state, completed, time)
            completed += ReviewPromptPolicy.MIN_EXERCISES_BETWEEN_PROMPTS
            time += ReviewPromptPolicy.COOLDOWN_MS
        }

        // After MAX_PROMPTS, never prompt again even after long delay and many exercises.
        assertFalse(
            ReviewPromptPolicy.shouldShowPrompt(
                state = state,
                exercisesCompleted = completed + 100,
                xpEarnedInRun = 60,
                nowMs = time + ReviewPromptPolicy.COOLDOWN_MS * 10
            )
        )
    }
}
