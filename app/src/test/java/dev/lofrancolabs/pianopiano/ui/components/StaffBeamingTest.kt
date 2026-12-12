package dev.lofrancolabs.pianopiano.ui.components

import dev.lofrancolabs.pianopiano.model.NoteEvent
import dev.lofrancolabs.pianopiano.model.PianoHand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class StaffBeamingTest {

    @Test
    fun twoConsecutiveEighthNotesInSameBeatFormOneBeamGroup() {
        val notes = listOf(
            NoteEvent(midiNote = 60, startBeat = 0.0f, durationBeats = 1.0f),
            NoteEvent(midiNote = 62, startBeat = 1.0f, durationBeats = 0.5f),
            NoteEvent(midiNote = 64, startBeat = 1.5f, durationBeats = 0.5f),
            NoteEvent(midiNote = 65, startBeat = 2.0f, durationBeats = 2.0f)
        )

        val groups = computeBeamGroups(notes, showLeftStaff = false)
        assertEquals(1, groups.size)
        assertEquals(listOf(1, 2), groups[0].eventIndices)
        assertEquals(PianoHand.RIGHT, groups[0].hand)
        assertTrue(groups[0].stemUp)
    }

    @Test
    fun loneEighthNotesAfterDottedQuarterOrSeparatedByRestDoNotBeam() {
        val notes = listOf(
            // Dotted quarter followed by lone eighth note on beat 1.5
            NoteEvent(midiNote = 60, startBeat = 0.0f, durationBeats = 1.5f),
            NoteEvent(midiNote = 62, startBeat = 1.5f, durationBeats = 0.5f),
            // Eighth note, eighth rest, eighth note in same beat 2
            NoteEvent(midiNote = 64, startBeat = 2.0f, durationBeats = 0.5f),
            NoteEvent(midiNote = null, startBeat = 2.5f, durationBeats = 0.5f),
            NoteEvent(midiNote = 65, startBeat = 3.0f, durationBeats = 0.5f),
            NoteEvent(midiNote = null, startBeat = 3.5f, durationBeats = 0.5f)
        )

        val groups = computeBeamGroups(notes, showLeftStaff = false)
        assertTrue(groups.isEmpty())
    }

    @Test
    fun consecutiveEighthNotesCrossingBeatBoundaryDoNotBeamTogether() {
        val notes = listOf(
            NoteEvent(midiNote = 60, startBeat = 0.0f, durationBeats = 0.5f),
            NoteEvent(midiNote = 62, startBeat = 0.5f, durationBeats = 0.5f),
            NoteEvent(midiNote = 64, startBeat = 1.0f, durationBeats = 0.5f),
            NoteEvent(midiNote = 65, startBeat = 1.5f, durationBeats = 0.5f)
        )

        val groups = computeBeamGroups(notes, showLeftStaff = false)
        assertEquals(2, groups.size)
        assertEquals(listOf(0, 1), groups[0].eventIndices)
        assertEquals(listOf(2, 3), groups[1].eventIndices)
    }

    @Test
    fun interleavedHandsBeamIndependently() {
        val notes = listOf(
            NoteEvent(midiNote = 48, startBeat = 1.0f, durationBeats = 0.5f, hand = PianoHand.LEFT),
            NoteEvent(midiNote = 60, startBeat = 1.0f, durationBeats = 0.5f, hand = PianoHand.RIGHT),
            NoteEvent(midiNote = 50, startBeat = 1.5f, durationBeats = 0.5f, hand = PianoHand.LEFT),
            NoteEvent(midiNote = 64, startBeat = 1.5f, durationBeats = 0.5f, hand = PianoHand.RIGHT)
        )

        val groups = computeBeamGroups(notes, showLeftStaff = true)
        assertEquals(2, groups.size)
        val rightGroup = groups.first { it.hand == PianoHand.RIGHT }
        val leftGroup = groups.first { it.hand == PianoHand.LEFT }
        assertEquals(listOf(1, 3), rightGroup.eventIndices)
        assertEquals(listOf(0, 2), leftGroup.eventIndices)
    }

    @Test
    fun resolveBeamStemUpFollowsStandardEngravingRules() {
        // Below middle line (step 4) -> stems up (beam above)
        assertTrue(resolveBeamStemUp(listOf(0, 2)))
        // Above middle line -> stems down (beam below)
        assertFalse(resolveBeamStemUp(listOf(5, 7)))
        // On middle line -> stems down
        assertFalse(resolveBeamStemUp(listOf(4, 4)))
        // Mixed: furthest from step 4 wins (step 0 is dist 4, step 6 is dist 2 -> up)
        assertTrue(resolveBeamStemUp(listOf(0, 6)))
        // Mixed: step 7 is dist 3, step 2 is dist 2 -> down
        assertFalse(resolveBeamStemUp(listOf(2, 7)))
        // Exact tie in max distance and average -> stems down
        assertFalse(resolveBeamStemUp(listOf(2, 6)))
    }

    @Test
    fun computeBeamGeometryMaintainsMinimumStemLengthBoundsSlopeAndStaysInCanvas() {
        val stepSpacing = 20f
        val stemLength = 90f
        val minY = 12f
        val maxY = 500f

        // Steep upward jump with stems up: slope must be bounded and every stem >= stemLength
        val stemXs = listOf(100f, 150f)
        val noteYs = listOf(300f, 140f)
        val geomUp = computeBeamGeometry(
            stemXs = stemXs,
            noteYs = noteYs,
            stemUp = true,
            stemLength = stemLength,
            stepSpacing = stepSpacing,
            minY = minY,
            maxY = maxY
        )

        val maxExpectedDelta = minOf(stepSpacing * 1.5f, (stemXs.last() - stemXs.first()) * 0.28f)
        assertTrue(abs(geomUp.lastTipY - geomUp.firstTipY) <= maxExpectedDelta + 0.01f)
        for (i in stemXs.indices) {
            assertTrue(noteYs[i] - geomUp.stemTipYs[i] >= stemLength - 0.01f)
            assertTrue(geomUp.stemTipYs[i] in minY..maxY)
        }

        // Clamping near top edge keeps tips inside [minY, maxY]
        val nearTopGeom = computeBeamGeometry(
            stemXs = listOf(100f, 150f),
            noteYs = listOf(50f, 40f),
            stemUp = true,
            stemLength = stemLength,
            stepSpacing = stepSpacing,
            minY = minY,
            maxY = maxY
        )
        assertTrue(nearTopGeom.firstTipY >= minY - 0.01f)
        assertTrue(nearTopGeom.lastTipY >= minY - 0.01f)
    }

    @Test
    fun computeDisplayedFingerIndicesSupportsFullAndSparseModes() {
        val notes = listOf(
            // Bar 1 (beats 0..3): C(5), E(3), G(1), G(1)
            NoteEvent(midiNote = 48, startBeat = 0.0f, durationBeats = 1.0f, fingerHint = 5, hand = PianoHand.LEFT),
            NoteEvent(midiNote = 52, startBeat = 1.0f, durationBeats = 1.0f, fingerHint = 3, hand = PianoHand.LEFT),
            NoteEvent(midiNote = 55, startBeat = 2.0f, durationBeats = 0.5f, fingerHint = 1, hand = PianoHand.LEFT),
            NoteEvent(midiNote = 55, startBeat = 2.5f, durationBeats = 0.5f, fingerHint = 1, hand = PianoHand.LEFT),
            NoteEvent(midiNote = null, startBeat = 3.0f, durationBeats = 1.0f, hand = PianoHand.LEFT),
            // Bar 2 (beats 4..7): F(2 - new pitch), E(3 - already seen), C(4 - position shift from 5 to 4)
            NoteEvent(midiNote = 53, startBeat = 4.0f, durationBeats = 1.0f, fingerHint = 2, hand = PianoHand.LEFT),
            NoteEvent(midiNote = 52, startBeat = 5.0f, durationBeats = 1.0f, fingerHint = 3, hand = PianoHand.LEFT),
            NoteEvent(midiNote = 48, startBeat = 6.0f, durationBeats = 2.0f, fingerHint = 4, hand = PianoHand.LEFT),
            // Bar 2 RH simultaneous C4(1) - independent hand tracking
            NoteEvent(midiNote = 60, startBeat = 4.0f, durationBeats = 1.0f, fingerHint = 1, hand = PianoHand.RIGHT)
        )

        val full = computeDisplayedFingerIndices(notes, beatsPerBar = 4, sparse = false)
        assertEquals(setOf(0, 1, 2, 3, 5, 6, 7, 8), full)

        val sparse = computeDisplayedFingerIndices(notes, beatsPerBar = 4, sparse = true)
        // Index 3 (repeated G in bar 1) and index 6 (already-seen E(3) in bar 2) are omitted
        assertEquals(setOf(0, 1, 2, 5, 7, 8), sparse)
    }
}
