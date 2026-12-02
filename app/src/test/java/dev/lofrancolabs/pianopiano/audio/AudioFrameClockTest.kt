package dev.lofrancolabs.pianopiano.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioFrameClockTest {

    private val sampleRate = 48_000

    @Test
    fun presentationNanos_aheadAndBehindReference() {
        val refFrame = 10_000L
        val refNanos = 5_000_000_000L

        assertEquals(
            6_000_000_000L,
            AudioFrameClock.presentationNanos(refFrame + 48_000L, refFrame, refNanos, sampleRate)
        )
        assertEquals(
            4_500_000_000L,
            AudioFrameClock.presentationNanos(refFrame - 24_000L, refFrame, refNanos, sampleRate)
        )
    }

    @Test
    fun offsetInBlock_mapsBoundaryAndInteriorOffsets() {
        val blockStartNanos = 1_000_000_000L
        val blockFrames = 256

        // At block start -> 0
        assertEquals(
            0,
            AudioFrameClock.offsetInBlock(blockStartNanos, blockStartNanos, blockFrames, sampleRate)
        )
        // +1 ms at 48 kHz -> 48 frames
        assertEquals(
            48,
            AudioFrameClock.offsetInBlock(
                blockStartNanos + 1_000_000L,
                blockStartNanos,
                blockFrames,
                sampleRate
            )
        )
        // +255 frames -> 255
        val frame255Nanos = blockStartNanos + AudioFrameClock.framesToNanos(255L, sampleRate)
        assertEquals(
            255,
            AudioFrameClock.offsetInBlock(frame255Nanos, blockStartNanos, blockFrames, sampleRate)
        )
        // At exact block end -> -1 (belongs to next block)
        val blockEndNanos = blockStartNanos + AudioFrameClock.framesToNanos(blockFrames.toLong(), sampleRate)
        assertEquals(
            -1,
            AudioFrameClock.offsetInBlock(blockEndNanos, blockStartNanos, blockFrames, sampleRate)
        )
        // Before block start -> 0
        assertEquals(
            0,
            AudioFrameClock.offsetInBlock(
                blockStartNanos - 5_000_000L,
                blockStartNanos,
                blockFrames,
                sampleRate
            )
        )
    }

    @Test
    fun isStale_respectsTolerance() {
        val blockStartNanos = 1_000_000_000L
        val toleranceNanos = 100_000_000L

        assertFalse(AudioFrameClock.isStale(blockStartNanos - 50_000_000L, blockStartNanos, toleranceNanos))
        assertFalse(AudioFrameClock.isStale(blockStartNanos - 100_000_000L, blockStartNanos, toleranceNanos))
        assertTrue(AudioFrameClock.isStale(blockStartNanos - 100_000_001L, blockStartNanos, toleranceNanos))
    }
}
