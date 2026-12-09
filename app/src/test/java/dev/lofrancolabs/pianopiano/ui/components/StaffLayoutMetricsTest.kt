package dev.lofrancolabs.pianopiano.ui.components

import org.junit.Assert.assertTrue
import org.junit.Test

class StaffLayoutMetricsTest {

    private data class Viewport(
        val name: String,
        val widthDp: Float,
        val heightDp: Float
    )

    private val viewports = listOf(
        Viewport("Compact Phone Portrait", 336f, 600f),
        Viewport("Standard Phone Portrait", 388f, 700f),
        Viewport("Phone Landscape", 800f, 300f),
        Viewport("Tablet Portrait", 760f, 1000f),
        Viewport("Tablet Landscape", 1100f, 680f)
    )

    private val density = 3f
    private val timeSigWidth = 10f * density

    @Test
    fun clefProportionsAndClearanceHoldAcrossViewports() {
        for (viewport in viewports) {
            for (usesGrand in listOf(true, false)) {
                val width = viewport.widthDp * density
                val height = viewport.heightDp * density
                val metrics = computeStaffLayoutMetrics(
                    width = width,
                    height = height,
                    density = density,
                    usesGrand = usesGrand,
                    timeSigWidth = timeSigWidth
                )

                val label = "${viewport.name} (usesGrand=$usesGrand)"

                // Treble clef: vertical span is 13.6 * stepSpacing, drawn width is 0.90 * trebleClefW.
                val trebleHeight = 13.6f * metrics.stepSpacing
                val trebleWidth = 0.90f * metrics.trebleClefW
                val trebleRatio = trebleHeight / trebleWidth
                assertTrue(
                    "$label trebleRatio=$trebleRatio expected in 2.5..2.85",
                    trebleRatio in 2.5f..2.85f
                )

                // Bass clef: vertical span is 6.45 * stepSpacing (step 8.0 down to step 1.55).
                val bassHeight = 6.45f * metrics.stepSpacing
                val bassBodyRatio = bassHeight / metrics.bassArcWidth
                assertTrue(
                    "$label bassBodyRatio=$bassBodyRatio expected in 1.55..1.85",
                    bassBodyRatio in 1.55f..1.85f
                )

                val bassFullWidth = (metrics.bassDotX + metrics.bassDotRadius) - metrics.clefLeft
                val bassFullRatio = bassHeight / bassFullWidth
                assertTrue(
                    "$label bassFullRatio=$bassFullRatio expected in 1.15..1.40",
                    bassFullRatio in 1.15f..1.40f
                )

                // Playhead clearance past clef + time signature.
                val minPlayhead = metrics.clefRightEdge + timeSigWidth + 8f * density
                assertTrue(
                    "$label playheadX=${metrics.playheadX} must exceed $minPlayhead",
                    metrics.playheadX > minPlayhead
                )

                // Staff lines stay within vertical canvas bounds.
                assertTrue(
                    "$label trebleTopY=${metrics.trebleTopY} must be >= 0",
                    metrics.trebleTopY >= 0f
                )
                val bottomY = metrics.bassTopY + metrics.bassSpan
                assertTrue(
                    "$label bottomY=$bottomY must be <= height=$height",
                    bottomY <= height
                )
            }
        }
    }
}
