package dev.lofrancolabs.pianopiano.audio

internal object AudioFrameClock {

    fun framesToNanos(frames: Long, sampleRate: Int): Long =
        frames * 1_000_000_000L / sampleRate

    fun presentationNanos(
        frame: Long,
        refFrame: Long,
        refNanos: Long,
        sampleRate: Int
    ): Long = refNanos + framesToNanos(frame - refFrame, sampleRate)

    fun offsetInBlock(
        eventNanos: Long,
        blockStartNanos: Long,
        blockFrames: Int,
        sampleRate: Int
    ): Int {
        val blockEndNanos = blockStartNanos + framesToNanos(blockFrames.toLong(), sampleRate)
        if (eventNanos >= blockEndNanos) return -1
        if (eventNanos <= blockStartNanos) return 0
        val offset = ((eventNanos - blockStartNanos) * sampleRate / 1_000_000_000L).toInt()
        return offset.coerceIn(0, blockFrames - 1)
    }

    fun isStale(
        eventNanos: Long,
        blockStartNanos: Long,
        toleranceNanos: Long
    ): Boolean = eventNanos < blockStartNanos - toleranceNanos
}
