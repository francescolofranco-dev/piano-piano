package dev.lofrancolabs.pianopiano.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MidiUtilsNamingTest {

    @Test
    fun formatsEnglishAndSolfegeNoteNamesWithAndWithoutOctaves() {
        assertEquals("C4", MidiUtils.midiToName(60, NoteNamingSystem.ENGLISH))
        assertEquals("F#4", MidiUtils.midiToName(66, NoteNamingSystem.ENGLISH))
        assertEquals("G4", MidiUtils.midiToName(67, NoteNamingSystem.ENGLISH))

        assertEquals("Do4", MidiUtils.midiToName(60, NoteNamingSystem.SOLFEGE))
        assertEquals("Re4", MidiUtils.midiToName(62, NoteNamingSystem.SOLFEGE))
        assertEquals("Mi4", MidiUtils.midiToName(64, NoteNamingSystem.SOLFEGE))
        assertEquals("Fa#4", MidiUtils.midiToName(66, NoteNamingSystem.SOLFEGE))
        assertEquals("Sol4", MidiUtils.midiToName(67, NoteNamingSystem.SOLFEGE))
        assertEquals("La4", MidiUtils.midiToName(69, NoteNamingSystem.SOLFEGE))
        assertEquals("Si4", MidiUtils.midiToName(71, NoteNamingSystem.SOLFEGE))

        assertEquals("Sol", MidiUtils.midiToName(67, NoteNamingSystem.SOLFEGE, includeOctave = false))
        assertEquals("Do", MidiUtils.midiToName(60, NoteNamingSystem.SOLFEGE, includeOctave = false))

        assertEquals("C4/Do4", MidiUtils.midiToName(60, NoteNamingSystem.DUAL))
        assertEquals("C/Do", MidiUtils.midiToName(60, NoteNamingSystem.DUAL, includeOctave = false))
    }

    @Test
    fun formatsWrongKeyBadgeInSelectedNamingSystem() {
        val eval = NoteEvaluation(
            targetIndex = 0,
            noteEventIndex = 0,
            expectedMidi = 64,
            expectedStartMs = 1000L,
            expectedEndMs = 2000L,
            playedMidi = 67,
            onsetDeltaMs = 10L,
            pitchVerdict = PitchVerdict.WRONG_KEY,
            timingVerdict = TimingVerdict.PERFECT
        )

        assertEquals("Wrong: G4", eval.feedbackBadgeText(NoteNamingSystem.ENGLISH))
        assertEquals("Wrong: Sol4", eval.feedbackBadgeText(NoteNamingSystem.SOLFEGE))
        assertEquals("Wrong: G4/Sol4", eval.feedbackBadgeText(NoteNamingSystem.DUAL))
    }

    @Test
    fun computesTrebleAndBassStaffStepsCorrectly() {
        assertEquals(-2, MidiUtils.trebleStaffStepFromE4(60)) // C4 ledger line below treble
        assertEquals(0, MidiUtils.trebleStaffStepFromE4(64))  // E4 bottom line
        assertEquals(2, MidiUtils.trebleStaffStepFromE4(67))  // G4 line 2
        assertEquals(4, MidiUtils.trebleStaffStepFromE4(71))  // B4 middle line
        assertEquals(5, MidiUtils.trebleStaffStepFromE4(72))  // C5 space 3
        assertEquals(8, MidiUtils.trebleStaffStepFromE4(77))  // F5 top line

        assertEquals(0, MidiUtils.bassStaffStepFromG2(43))  // G2 bottom line
        assertEquals(3, MidiUtils.bassStaffStepFromG2(48))  // C3 space 2
        assertEquals(6, MidiUtils.bassStaffStepFromG2(53))  // F3 line 4
        assertEquals(8, MidiUtils.bassStaffStepFromG2(57))  // A3 top line
        assertEquals(10, MidiUtils.bassStaffStepFromG2(60)) // C4 ledger line above bass staff
    }

    @Test
    fun difficultyAssistsProgressivelyRemoveScaffolding() {
        val beg = BeginnerDifficulty.BEGINNER.assists
        assertTrue(beg.showNoteNames)
        assertTrue(beg.showFingerNumbers)
        assertFalse(beg.sparseFingerNumbers)
        assertEquals(HandCueLevel.FULL, beg.handCueLevel)
        assertTrue(beg.showSustainRibbons)
        assertTrue(beg.showLiveNoteHighlights)
        assertTrue(beg.showLiveFeedbackBadges)
        assertTrue(beg.showBeatGrid)
        assertTrue(beg.showBeatFlash)
        assertTrue(beg.showPlayingBeatCounter)
        assertTrue(beg.showExerciseProgressBar)
        assertTrue(beg.showLiveHeardNoteDuringPlay)
        assertFalse(beg.minimalActiveUi)

        val inter = BeginnerDifficulty.INTERMEDIATE.assists
        assertFalse(inter.showNoteNames)
        assertTrue(inter.showFingerNumbers)
        assertTrue(inter.sparseFingerNumbers)
        assertEquals(HandCueLevel.SUBTLE, inter.handCueLevel)
        assertTrue(inter.showSustainRibbons)
        assertTrue(inter.showLiveNoteHighlights)
        assertFalse(inter.showLiveFeedbackBadges)
        assertFalse(inter.showBeatGrid)
        assertTrue(inter.showBeatFlash)
        assertFalse(inter.showPlayingBeatCounter)
        assertFalse(inter.showExerciseProgressBar)
        assertFalse(inter.showLiveHeardNoteDuringPlay)
        assertFalse(inter.minimalActiveUi)

        val adv = BeginnerDifficulty.ADVANCED.assists
        assertFalse(adv.showNoteNames)
        assertFalse(adv.showFingerNumbers)
        assertFalse(adv.sparseFingerNumbers)
        assertEquals(HandCueLevel.NONE, adv.handCueLevel)
        assertFalse(adv.showSustainRibbons)
        assertFalse(adv.showLiveNoteHighlights)
        assertFalse(adv.showLiveFeedbackBadges)
        assertFalse(adv.showBeatGrid)
        assertFalse(adv.showBeatFlash)
        assertFalse(adv.showPlayingBeatCounter)
        assertFalse(adv.showExerciseProgressBar)
        assertFalse(adv.showLiveHeardNoteDuringPlay)
        assertTrue(adv.minimalActiveUi)
    }
}
