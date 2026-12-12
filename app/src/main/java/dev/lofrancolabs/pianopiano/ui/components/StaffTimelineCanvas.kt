package dev.lofrancolabs.pianopiano.ui.components

import android.os.SystemClock
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lofrancolabs.pianopiano.model.DifficultyAssists
import dev.lofrancolabs.pianopiano.model.DurationVerdict
import dev.lofrancolabs.pianopiano.model.Exercise
import dev.lofrancolabs.pianopiano.model.HandCueLevel
import dev.lofrancolabs.pianopiano.model.MidiUtils
import dev.lofrancolabs.pianopiano.model.NoteEvaluation
import dev.lofrancolabs.pianopiano.model.NoteEvent
import dev.lofrancolabs.pianopiano.model.NoteNamingSystem
import dev.lofrancolabs.pianopiano.model.PianoHand
import dev.lofrancolabs.pianopiano.model.PitchVerdict
import dev.lofrancolabs.pianopiano.model.SessionPhase
import dev.lofrancolabs.pianopiano.model.TimingVerdict
import dev.lofrancolabs.pianopiano.ui.theme.PianoColors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

// About one vsync of display pipeline delay so visual playhead matches audio presentation.
private const val VISUAL_PRESENTATION_LEAD_NANOS = 16_000_000L

@Composable
fun StaffTimelineCanvas(
    exercise: Exercise,
    bpm: Int,
    beatClockOriginMs: Long?,
    phase: SessionPhase,
    beatPosition: Float,
    countInBeat: Int,
    beatFlashAlpha: Float,
    evaluations: List<NoteEvaluation>,
    noteNaming: NoteNamingSystem,
    modifier: Modifier = Modifier,
    assists: DifficultyAssists = exercise.difficulty.assists
) {
    val textMeasurer = rememberTextMeasurer()
    val latestBeat by rememberUpdatedState(beatPosition)
    val latestBpm by rememberUpdatedState(bpm)
    val latestOrigin by rememberUpdatedState(beatClockOriginMs)
    var smoothBeat by remember(exercise.id) { mutableFloatStateOf(beatPosition) }

    val isAnimating = phase == SessionPhase.PREVIEWING ||
        phase == SessionPhase.PLAYING ||
        (phase == SessionPhase.COUNT_IN && countInBeat >= 1)

    LaunchedEffect(isAnimating, exercise.id, beatClockOriginMs) {
        if (isAnimating) {
            smoothBeat = latestBeat
            while (true) {
                withInfiniteAnimationFrameNanos { frameNanos ->
                    val origin = latestOrigin
                    if (origin != null) {
                        val elapsedNanos =
                            frameNanos + (SystemClock.elapsedRealtimeNanos() - System.nanoTime()) + VISUAL_PRESENTATION_LEAD_NANOS
                        smoothBeat = ((elapsedNanos - origin * 1_000_000L) / (60_000_000_000.0 / latestBpm)).toFloat()
                    } else {
                        smoothBeat = latestBeat
                    }
                }
            }
        } else {
            smoothBeat = latestBeat
        }
    }

    val noteLabelStyle = remember {
        TextStyle(
            color = PianoColors.TextPrimary,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Serif
        )
    }
    val dualEnglishLabelStyle = remember {
        TextStyle(
            color = PianoColors.Coral,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Serif
        )
    }
    val fingerLabelStyle = remember {
        TextStyle(
            color = PianoColors.WarmGold.copy(alpha = 0.92f),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Serif
        )
    }
    val measureNumStyle = remember {
        TextStyle(
            color = PianoColors.TextMuted.copy(alpha = 0.72f),
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Serif
        )
    }
    val tempoStyle = remember {
        TextStyle(
            color = PianoColors.TextMuted.copy(alpha = 0.88f),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Serif
        )
    }
    val handTagStyle = remember {
        TextStyle(color = PianoColors.TextPrimary, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
    }
    val badgeStyle = remember {
        TextStyle(color = PianoColors.Background, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
    val accidentalStyle = remember {
        TextStyle(color = PianoColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
    val timeSigStyle = remember {
        TextStyle(
            color = PianoColors.TextMuted.copy(alpha = 0.78f),
            fontSize = 13.sp,
            fontWeight = FontWeight.ExtraBold,
            fontFamily = FontFamily.Serif
        )
    }

    val evalByEventIndex = remember(evaluations) {
        evaluations.associateBy { it.noteEventIndex }
    }
    val displayedFingerIndices = remember(
        exercise.id,
        exercise.notes,
        exercise.beatsPerBar,
        assists.sparseFingerNumbers
    ) {
        computeDisplayedFingerIndices(
            notes = exercise.notes,
            beatsPerBar = exercise.beatsPerBar,
            sparse = assists.sparseFingerNumbers
        )
    }
    val beamGroups = remember(exercise.id, exercise.notes, exercise.usesLeftHand) {
        computeBeamGroups(exercise.notes, exercise.usesLeftHand)
    }
    val beamMemberByEventIndex = remember(beamGroups) {
        buildMap<Int, BeamGroup> {
            beamGroups.forEach { group ->
                group.eventIndices.forEach { idx -> put(idx, group) }
            }
        }
    }
    val bassClefPath = remember { Path() }
    val trebleClefPath = remember { Path() }
    val bracePath = remember { Path() }
    val beamPath = remember { Path() }
    val flagPath = remember { Path() }
    val restPath = remember { Path() }

    val timeSigTopLayout = remember(exercise.beatsPerBar, timeSigStyle) {
        textMeasurer.measure(exercise.beatsPerBar.toString(), timeSigStyle)
    }
    val timeSigBottomLayout = remember(timeSigStyle) {
        textMeasurer.measure("4", timeSigStyle)
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(16.dp))
            .background(PianoColors.Surface)
            .border(1.dp, PianoColors.Border, RoundedCornerShape(16.dp))
    ) {
        val width = size.width
        val height = size.height
        val timeSigW = max(timeSigTopLayout.size.width, timeSigBottomLayout.size.width).toFloat()
        val usesGrand = exercise.usesGrandStaff
        val showRightStaff = exercise.usesRightHand
        val showLeftStaff = exercise.usesLeftHand
        val layout = computeStaffLayoutMetrics(
            width = width,
            height = height,
            density = density,
            usesGrand = usesGrand,
            timeSigWidth = timeSigW
        )
        val isNarrow = layout.isNarrow
        val playheadX = layout.playheadX
        val pxPerBeat = max(64.dp.toPx(), width / 8.5f)

        val stepSpacing = layout.stepSpacing
        val trebleTopY = layout.trebleTopY
        val trebleSpan = layout.trebleSpan
        val bassTopY = layout.bassTopY
        val bassSpan = layout.bassSpan
        val staffMidY = (trebleTopY + trebleSpan + bassTopY) / 2f

        fun trebleStepToY(stepFromE4: Int): Float = trebleTopY + (8 - stepFromE4) * (trebleSpan / 8f)
        fun trebleStepFloatToY(stepFromE4: Float): Float = trebleTopY + (8f - stepFromE4) * (trebleSpan / 8f)
        fun bassStepToY(stepFromG2: Int): Float = bassTopY + (8 - stepFromG2) * (bassSpan / 8f)
        fun bassStepFloatToY(stepFromG2: Float): Float = bassTopY + (8f - stepFromG2) * (bassSpan / 8f)

        fun handMidiToY(hand: PianoHand, midi: Int): Float {
            return if (hand == PianoHand.LEFT && showLeftStaff) {
                bassStepToY(MidiUtils.bassStaffStepFromG2(midi))
            } else {
                trebleStepToY(MidiUtils.trebleStaffStepFromE4(midi))
            }
        }

        fun handStep(hand: PianoHand, midi: Int): Int {
            return if (hand == PianoHand.LEFT && showLeftStaff) {
                MidiUtils.bassStaffStepFromG2(midi)
            } else {
                MidiUtils.trebleStaffStepFromE4(midi)
            }
        }

        fun handStepFloatToY(hand: PianoHand, step: Float): Float {
            return if (hand == PianoHand.LEFT && showLeftStaff) {
                bassStepFloatToY(step)
            } else {
                trebleStepFloatToY(step)
            }
        }

        fun beatToX(beat: Float): Float = playheadX + (beat - smoothBeat) * pxPerBeat

        val msPerBeat = 60_000.0 / bpm
        val overallStaffTop = if (showRightStaff) trebleTopY else bassTopY
        val overallStaffBottom = if (showLeftStaff) bassTopY + bassSpan else trebleTopY + trebleSpan
        val staffLineColor = Color(0xFF475269)

        // Hand Zone Bands, Separator, and Labels (Beginner = FULL, Intermediate = SUBTLE, Advanced = NONE)
        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
        if (assists.handCueLevel == HandCueLevel.FULL) {
            if (showRightStaff) {
                val bandTop = (trebleTopY - stepSpacing * 2f).coerceAtLeast(4.dp.toPx())
                val bandBot = if (usesGrand) {
                    (trebleTopY + trebleSpan + stepSpacing * 2f).coerceAtMost(staffMidY - 2.dp.toPx())
                } else {
                    (trebleTopY + trebleSpan + stepSpacing * 2f).coerceAtMost(height - 4.dp.toPx())
                }
                drawRect(
                    color = PianoColors.TargetBlue.copy(alpha = 0.06f),
                    topLeft = Offset(0f, bandTop),
                    size = Size(width, (bandBot - bandTop).coerceAtLeast(1f))
                )
                drawRect(
                    color = PianoColors.TargetBlue.copy(alpha = 0.72f),
                    topLeft = Offset(0f, bandTop),
                    size = Size(3.dp.toPx(), (bandBot - bandTop).coerceAtLeast(1f))
                )
            }
            if (showLeftStaff) {
                val bandTop = if (usesGrand) {
                    (bassTopY - stepSpacing * 2f).coerceAtLeast(staffMidY + 2.dp.toPx())
                } else {
                    (bassTopY - stepSpacing * 2f).coerceAtLeast(4.dp.toPx())
                }
                val bandBot = (bassTopY + bassSpan + stepSpacing * 2f).coerceAtMost(height - 4.dp.toPx())
                drawRect(
                    color = PianoColors.LeftHandPurple.copy(alpha = 0.06f),
                    topLeft = Offset(0f, bandTop),
                    size = Size(width, (bandBot - bandTop).coerceAtLeast(1f))
                )
                drawRect(
                    color = PianoColors.LeftHandPurple.copy(alpha = 0.72f),
                    topLeft = Offset(0f, bandTop),
                    size = Size(3.dp.toPx(), (bandBot - bandTop).coerceAtLeast(1f))
                )
            }
        }
        if (usesGrand && assists.handCueLevel != HandCueLevel.NONE) {
            val sepAlpha = if (assists.handCueLevel == HandCueLevel.FULL) 0.34f else 0.18f
            drawLine(
                color = PianoColors.Border.copy(alpha = sepAlpha),
                start = Offset(12.dp.toPx(), staffMidY),
                end = Offset(width - 8.dp.toPx(), staffMidY),
                strokeWidth = 1.dp.toPx(),
                pathEffect = dashEffect
            )
        }

        // Beat flash subtle glow along playhead strip
        if (assists.showBeatFlash && beatFlashAlpha > 0.01f) {
            val flashColor = if (phase == SessionPhase.PREVIEWING) {
                PianoColors.TargetBlue
            } else {
                PianoColors.WarmGold
            }
            drawRect(
                color = flashColor.copy(alpha = 0.14f * beatFlashAlpha),
                topLeft = Offset(playheadX - 18.dp.toPx(), 0f),
                size = Size(36.dp.toPx(), height)
            )
        }

        // Measure barlines, final double barline, measure numbers, and beat grid ticks
        val totalBeatsInt = ceil(exercise.totalBeats.toDouble()).toInt().coerceAtLeast(4)
        for (b in 0..totalBeatsInt) {
            val x = beatToX(b.toFloat())
            if (x < -40f || x > width + 40f) continue
            val isBarline = (b % exercise.beatsPerBar) == 0
            if (isBarline) {
                if (b == totalBeatsInt) {
                    val finalBarColor = PianoColors.TextPrimary.copy(alpha = 0.82f)
                    drawLine(
                        color = finalBarColor,
                        start = Offset(x - 4.5.dp.toPx(), overallStaffTop),
                        end = Offset(x - 4.5.dp.toPx(), overallStaffBottom),
                        strokeWidth = 1.2.dp.toPx()
                    )
                    drawLine(
                        color = finalBarColor,
                        start = Offset(x, overallStaffTop),
                        end = Offset(x, overallStaffBottom),
                        strokeWidth = 3.8.dp.toPx()
                    )
                } else {
                    drawLine(
                        color = PianoColors.Border.copy(alpha = 0.9f),
                        start = Offset(x, overallStaffTop - stepSpacing * 0.4f),
                        end = Offset(x, overallStaffBottom + stepSpacing * 0.4f),
                        strokeWidth = 1.5.dp.toPx()
                    )
                    if (b > 0 && x > layout.clefRightEdge + 4.dp.toPx()) {
                        val measureNum = (b / exercise.beatsPerBar) + 1
                        val measureLayout = textMeasurer.measure(measureNum.toString(), measureNumStyle)
                        val measureY = (overallStaffTop - measureLayout.size.height - 3.dp.toPx())
                            .coerceAtLeast(2.dp.toPx())
                        drawText(
                            textLayoutResult = measureLayout,
                            topLeft = Offset(x + 2.dp.toPx(), measureY)
                        )
                    }
                }
            } else if (assists.showBeatGrid) {
                if (showRightStaff) {
                    drawLine(
                        color = PianoColors.Border.copy(alpha = 0.35f),
                        start = Offset(x, trebleTopY),
                        end = Offset(x, trebleTopY + trebleSpan),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = dashEffect
                    )
                }
                if (showLeftStaff) {
                    drawLine(
                        color = PianoColors.Border.copy(alpha = 0.35f),
                        start = Offset(x, bassTopY),
                        end = Offset(x, bassTopY + bassSpan),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = dashEffect
                    )
                }
            }
        }

        val clefColor = PianoColors.TextMuted.copy(alpha = 0.80f)
        val trebleClefColor = when (assists.handCueLevel) {
            HandCueLevel.FULL -> PianoColors.TargetBlue.copy(alpha = 0.88f)
            HandCueLevel.SUBTLE -> PianoColors.TargetBlue.copy(alpha = 0.62f)
            HandCueLevel.NONE -> clefColor
        }
        val bassClefColor = when (assists.handCueLevel) {
            HandCueLevel.FULL -> PianoColors.LeftHandPurple.copy(alpha = 0.88f)
            HandCueLevel.SUBTLE -> PianoColors.LeftHandPurple.copy(alpha = 0.62f)
            HandCueLevel.NONE -> clefColor
        }

        // Grand Staff vertical connector bar & classical curly brace on far left
        if (usesGrand) {
            val barX = 16.dp.toPx()
            val topY = trebleTopY
            val botY = bassTopY + bassSpan
            val midY = (topY + botY) / 2f
            val braceRightX = 14.dp.toPx()
            val braceLeftX = 5.dp.toPx()
            val braceBodyX = 10.5.dp.toPx()

            drawLine(
                color = PianoColors.TextMuted.copy(alpha = 0.72f),
                start = Offset(barX, topY),
                end = Offset(barX, botY),
                strokeWidth = 1.8.dp.toPx()
            )

            bracePath.reset()
            bracePath.moveTo(braceRightX, topY)
            bracePath.cubicTo(
                braceBodyX - 2.dp.toPx(), topY + (midY - topY) * 0.14f,
                braceRightX + 1.dp.toPx(), midY - (midY - topY) * 0.22f,
                braceLeftX, midY
            )
            bracePath.cubicTo(
                braceRightX + 1.dp.toPx(), midY + (botY - midY) * 0.22f,
                braceBodyX - 2.dp.toPx(), botY - (botY - midY) * 0.14f,
                braceRightX, botY
            )
            drawPath(
                path = bracePath,
                color = clefColor,
                style = Stroke(width = 2.0.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }

        val clefLeft = layout.clefLeft
        var clefRightEdge = clefLeft

        // 5 Treble Clef Staff Lines & scalable vector G-clef
        if (showRightStaff) {
            for (lineStep in 0..8 step 2) {
                val lineY = trebleStepToY(lineStep)
                drawLine(
                    color = staffLineColor,
                    start = Offset(0f, lineY),
                    end = Offset(width, lineY),
                    strokeWidth = 1.25.dp.toPx()
                )
            }

            val trebleStep = trebleSpan / 8f
            val clefW = layout.trebleClefW
            val centerX = clefLeft + clefW * 0.48f
            val g4Y = trebleStepFloatToY(2f)
            val topTipY = trebleStepFloatToY(10.8f)
            val botTipY = trebleStepFloatToY(-2.8f)
            val f5Y = trebleStepFloatToY(8f)
            val e4Y = trebleStepFloatToY(0f)
            val b4Y = trebleStepFloatToY(4f)
            val d4Y = trebleStepFloatToY(-1f)

            trebleClefPath.reset()
            // Bottom curl rising up through the stem above F5, looping right, then sweeping down around G4
            trebleClefPath.moveTo(centerX - clefW * 0.28f, botTipY - trebleStep * 0.5f)
            trebleClefPath.cubicTo(
                centerX - clefW * 0.35f, botTipY + trebleStep * 0.4f,
                centerX + clefW * 0.10f, botTipY + trebleStep * 0.3f,
                centerX + clefW * 0.06f, e4Y
            )
            trebleClefPath.lineTo(centerX - clefW * 0.04f, topTipY + trebleStep * 0.4f)
            trebleClefPath.cubicTo(
                centerX - clefW * 0.06f, topTipY - trebleStep * 0.6f,
                centerX + clefW * 0.34f, topTipY - trebleStep * 0.2f,
                centerX + clefW * 0.28f, f5Y + trebleStep * 0.5f
            )
            trebleClefPath.cubicTo(
                centerX + clefW * 0.22f, trebleStepFloatToY(5.6f),
                centerX - clefW * 0.46f, trebleStepFloatToY(5.0f),
                centerX - clefW * 0.46f, g4Y
            )
            trebleClefPath.cubicTo(
                centerX - clefW * 0.46f, d4Y,
                centerX + clefW * 0.46f, d4Y,
                centerX + clefW * 0.44f, g4Y
            )
            trebleClefPath.cubicTo(
                centerX + clefW * 0.42f, b4Y,
                centerX - clefW * 0.14f, b4Y,
                centerX - clefW * 0.14f, g4Y
            )
            trebleClefPath.cubicTo(
                centerX - clefW * 0.14f, trebleStepFloatToY(0.8f),
                centerX + clefW * 0.16f, trebleStepFloatToY(1.0f),
                centerX + clefW * 0.16f, g4Y + trebleStep * 0.1f
            )

            val trebleStroke = (trebleStep * 0.26f).coerceIn(1.7.dp.toPx(), 2.8.dp.toPx())
            drawPath(
                path = trebleClefPath,
                color = trebleClefColor,
                style = Stroke(width = trebleStroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            drawCircle(
                color = trebleClefColor,
                radius = (trebleStep * 0.42f).coerceIn(2.2.dp.toPx(), 4.2.dp.toPx()),
                center = Offset(centerX - clefW * 0.24f, botTipY - trebleStep * 0.5f)
            )
            clefRightEdge = max(clefRightEdge, centerX + clefW * 0.48f)
        }

        // 5 Bass Clef Staff Lines & scalable vector F-clef
        if (showLeftStaff) {
            for (lineStep in 0..8 step 2) {
                val lineY = bassStepToY(lineStep)
                drawLine(
                    color = staffLineColor,
                    start = Offset(0f, lineY),
                    end = Offset(width, lineY),
                    strokeWidth = 1.25.dp.toPx()
                )
            }
            val bassStep = bassSpan / 8f
            val f3Y = bassStepToY(6)
            val arcRight = clefLeft + layout.bassArcWidth
            bassClefPath.reset()
            bassClefPath.moveTo(clefLeft + bassStep * 0.55f, f3Y - bassStep * 0.15f)
            bassClefPath.cubicTo(
                clefLeft + bassStep * 0.45f, f3Y - bassStep * 2.65f,
                arcRight - bassStep * 0.05f, f3Y - bassStep * 2.65f,
                arcRight, f3Y + bassStep * 0.10f
            )
            bassClefPath.cubicTo(
                arcRight + bassStep * 0.05f, f3Y + bassStep * 2.35f,
                clefLeft + bassStep * 2.15f, f3Y + bassStep * 3.95f,
                clefLeft + bassStep * 0.25f, f3Y + bassStep * 4.45f
            )
            val bassStroke = (bassStep * 0.28f).coerceIn(1.8.dp.toPx(), 3.0.dp.toPx())
            drawCircle(
                color = bassClefColor,
                radius = bassStep * 0.68f,
                center = Offset(clefLeft + bassStep * 0.75f, f3Y)
            )
            drawPath(
                path = bassClefPath,
                color = bassClefColor,
                style = Stroke(width = bassStroke, cap = StrokeCap.Round)
            )
            val dotX = layout.bassDotX
            val dotRadius = layout.bassDotRadius
            drawCircle(color = bassClefColor, radius = dotRadius, center = Offset(dotX, bassStepToY(7)))
            drawCircle(color = bassClefColor, radius = dotRadius, center = Offset(dotX, bassStepToY(5)))
            clefRightEdge = max(clefRightEdge, dotX + dotRadius)
        }

        // Hand Zone Pill Tags (RH / LH)
        var rhTagRightEdge = clefLeft
        if (assists.handCueLevel != HandCueLevel.NONE) {
            val tagX = clefLeft
            if (showRightStaff) {
                val tagText = when (assists.handCueLevel) {
                    HandCueLevel.FULL -> when {
                        isNarrow -> "RH"
                        noteNaming == NoteNamingSystem.SOLFEGE -> "RH · Sol"
                        else -> "RH · Treble"
                    }
                    HandCueLevel.SUBTLE -> "R"
                    HandCueLevel.NONE -> ""
                }
                val tagMeasured = textMeasurer.measure(
                    tagText,
                    handTagStyle.copy(color = PianoColors.TargetBlue)
                )
                val padX = 5.dp.toPx()
                val padY = 2.dp.toPx()
                val tagW = tagMeasured.size.width + padX * 2f
                val tagH = tagMeasured.size.height + padY * 2f
                rhTagRightEdge = tagX + tagW
                val tagY = (trebleTopY - tagH - 4.dp.toPx()).coerceAtLeast(4.dp.toPx())
                drawRoundRect(
                    color = PianoColors.TargetBlue.copy(alpha = 0.16f),
                    topLeft = Offset(tagX, tagY),
                    size = Size(tagW, tagH),
                    cornerRadius = CornerRadius(tagH / 2f)
                )
                drawRoundRect(
                    color = PianoColors.TargetBlue.copy(alpha = 0.45f),
                    topLeft = Offset(tagX, tagY),
                    size = Size(tagW, tagH),
                    cornerRadius = CornerRadius(tagH / 2f),
                    style = Stroke(width = 0.8.dp.toPx())
                )
                drawText(
                    textLayoutResult = tagMeasured,
                    topLeft = Offset(tagX + padX, tagY + padY)
                )
            }
            if (showLeftStaff) {
                val tagText = when (assists.handCueLevel) {
                    HandCueLevel.FULL -> when {
                        isNarrow -> "LH"
                        noteNaming == NoteNamingSystem.SOLFEGE -> "LH · Fa"
                        else -> "LH · Bass"
                    }
                    HandCueLevel.SUBTLE -> "L"
                    HandCueLevel.NONE -> ""
                }
                val tagMeasured = textMeasurer.measure(
                    tagText,
                    handTagStyle.copy(color = PianoColors.LeftHandPurple)
                )
                val padX = 5.dp.toPx()
                val padY = 2.dp.toPx()
                val tagW = tagMeasured.size.width + padX * 2f
                val tagH = tagMeasured.size.height + padY * 2f
                val tagY = if (usesGrand) {
                    (bassTopY - tagH - 4.dp.toPx()).coerceAtLeast(staffMidY + 3.dp.toPx())
                } else {
                    (bassTopY - tagH - 4.dp.toPx()).coerceAtLeast(4.dp.toPx())
                }
                drawRoundRect(
                    color = PianoColors.LeftHandPurple.copy(alpha = 0.16f),
                    topLeft = Offset(tagX, tagY),
                    size = Size(tagW, tagH),
                    cornerRadius = CornerRadius(tagH / 2f)
                )
                drawRoundRect(
                    color = PianoColors.LeftHandPurple.copy(alpha = 0.45f),
                    topLeft = Offset(tagX, tagY),
                    size = Size(tagW, tagH),
                    cornerRadius = CornerRadius(tagH / 2f),
                    style = Stroke(width = 0.8.dp.toPx())
                )
                drawText(
                    textLayoutResult = tagMeasured,
                    topLeft = Offset(tagX + padX, tagY + padY)
                )
            }
        }

        // Classical tempo marking (♩ = <bpm>) above the start of the staff
        if (overallStaffTop >= 18.dp.toPx()) {
            val tempoTextLayout = textMeasurer.measure("= $bpm", tempoStyle)
            val iconRx = 3.2.dp.toPx()
            val iconRy = 2.3.dp.toPx()
            val iconStemH = 9.dp.toPx()
            val iconGap = 4.dp.toPx()
            val totalTempoW = iconRx * 2f + iconGap + tempoTextLayout.size.width
            val tempoX = if (assists.handCueLevel != HandCueLevel.NONE && showRightStaff) {
                rhTagRightEdge + 8.dp.toPx()
            } else {
                clefLeft
            }
            if (tempoX + totalTempoW < width - 8.dp.toPx()) {
                val tempoY = (overallStaffTop - tempoTextLayout.size.height - 4.dp.toPx())
                    .coerceAtLeast(3.dp.toPx())
                val tempoColor = PianoColors.TextMuted.copy(alpha = 0.88f)
                val headCenterX = tempoX + iconRx
                val headCenterY = tempoY + tempoTextLayout.size.height * 0.65f
                rotate(degrees = -20f, pivot = Offset(headCenterX, headCenterY)) {
                    drawOval(
                        color = tempoColor,
                        topLeft = Offset(headCenterX - iconRx, headCenterY - iconRy),
                        size = Size(iconRx * 2f, iconRy * 2f)
                    )
                }
                val iconStemX = headCenterX + iconRx * 0.88f
                drawLine(
                    color = tempoColor,
                    start = Offset(iconStemX, headCenterY),
                    end = Offset(iconStemX, headCenterY - iconStemH),
                    strokeWidth = 1.2.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawText(
                    textLayoutResult = tempoTextLayout,
                    topLeft = Offset(tempoX + iconRx * 2f + iconGap, tempoY)
                )
            }
        }

        // Subtle classical time signature to the right of the clef when space permits
        val timeSigX = clefRightEdge + 5.dp.toPx()
        if (timeSigX + timeSigW + 5.dp.toPx() < playheadX) {
            if (showRightStaff) {
                val topCenterY = trebleStepFloatToY(6f)
                val botCenterY = trebleStepFloatToY(2f)
                drawText(
                    textLayoutResult = timeSigTopLayout,
                    topLeft = Offset(
                        timeSigX + (timeSigW - timeSigTopLayout.size.width) / 2f,
                        topCenterY - timeSigTopLayout.size.height / 2f
                    )
                )
                drawText(
                    textLayoutResult = timeSigBottomLayout,
                    topLeft = Offset(
                        timeSigX + (timeSigW - timeSigBottomLayout.size.width) / 2f,
                        botCenterY - timeSigBottomLayout.size.height / 2f
                    )
                )
            }
            if (showLeftStaff) {
                val topCenterY = bassStepFloatToY(6f)
                val botCenterY = bassStepFloatToY(2f)
                drawText(
                    textLayoutResult = timeSigTopLayout,
                    topLeft = Offset(
                        timeSigX + (timeSigW - timeSigTopLayout.size.width) / 2f,
                        topCenterY - timeSigTopLayout.size.height / 2f
                    )
                )
                drawText(
                    textLayoutResult = timeSigBottomLayout,
                    topLeft = Offset(
                        timeSigX + (timeSigW - timeSigBottomLayout.size.width) / 2f,
                        botCenterY - timeSigBottomLayout.size.height / 2f
                    )
                )
            }
        }

        val noteRy = (stepSpacing * 0.94f).coerceIn(4.8.dp.toPx(), 11.5.dp.toPx())
        val defaultNoteRx = noteRy * 1.32f
        val ribbonH = (stepSpacing * 0.88f).coerceIn(6.dp.toPx(), 12.dp.toPx())
        val stemStroke = (stepSpacing * 0.22f).coerceIn(1.5.dp.toPx(), 2.3.dp.toPx())
        val stemLength = (stepSpacing * (if (usesGrand) 5.6f else 6.6f)).coerceIn(22.dp.toPx(), 48.dp.toPx())
        val beamThickness = (stepSpacing * 0.52f).coerceIn(3.6.dp.toPx(), 6.5.dp.toPx())

        fun resolveNoteheadColor(
            eval: NoteEvaluation?,
            isCurrentPreviewNote: Boolean,
            handColor: Color
        ): Color = when {
            assists.showLiveNoteHighlights && eval?.timingVerdict == TimingVerdict.MISSED ->
                PianoColors.Coral.copy(alpha = 0.65f)
            assists.showLiveNoteHighlights && eval?.pitchVerdict == PitchVerdict.WRONG_KEY ->
                PianoColors.Coral
            assists.showLiveNoteHighlights && eval?.timingVerdict == TimingVerdict.PERFECT ->
                PianoColors.Emerald
            assists.showLiveNoteHighlights &&
                (eval?.timingVerdict == TimingVerdict.TOO_SOON ||
                    eval?.timingVerdict == TimingVerdict.TOO_LATE) ->
                PianoColors.Amber
            isCurrentPreviewNote ->
                if (assists.handCueLevel == HandCueLevel.NONE) PianoColors.WarmGold else handColor
            assists.handCueLevel == HandCueLevel.FULL -> handColor
            else -> PianoColors.TextPrimary
        }

        // Compute beamed eighth-note stem tips & render beams before individual notes
        val beamTipYByEventIndex = HashMap<Int, Float>()
        beamGroups.forEach { group ->
            val firstNote = exercise.notes[group.eventIndices.first()]
            val lastNote = exercise.notes[group.eventIndices.last()]
            val groupStartX = beatToX(firstNote.startBeat)
            val groupEndX = beatToX(lastNote.startBeat) + lastNote.durationBeats * pxPerBeat
            if (groupEndX < -120f || groupStartX > width + 120f) return@forEach

            val stemXs = ArrayList<Float>(group.eventIndices.size)
            val noteYs = ArrayList<Float>(group.eventIndices.size)
            val colors = ArrayList<Color>(group.eventIndices.size)

            group.eventIndices.forEach { idx ->
                val n = exercise.notes[idx]
                val midi = n.midiNote ?: return@forEach
                val xStart = beatToX(n.startBeat)
                val stemX = if (group.stemUp) xStart + defaultNoteRx * 0.88f else xStart - defaultNoteRx * 0.88f
                val noteY = handMidiToY(n.hand, midi)
                val eval = evalByEventIndex[idx]
                val handColor = if (n.hand == PianoHand.LEFT) PianoColors.LeftHandPurple else PianoColors.TargetBlue
                val isPreview = phase == SessionPhase.PREVIEWING &&
                    smoothBeat >= n.startBeat &&
                    smoothBeat < (n.startBeat + n.durationBeats)
                stemXs.add(stemX)
                noteYs.add(noteY)
                colors.add(resolveNoteheadColor(eval, isPreview, handColor))
            }

            if (stemXs.size < 2) return@forEach
            val geometry = computeBeamGeometry(
                stemXs = stemXs,
                noteYs = noteYs,
                stemUp = group.stemUp,
                stemLength = stemLength,
                stepSpacing = stepSpacing,
                minY = 6.dp.toPx(),
                maxY = height - 6.dp.toPx()
            )
            group.eventIndices.forEachIndexed { i, idx ->
                beamTipYByEventIndex[idx] = geometry.stemTipYs[i]
            }

            val halfStem = stemStroke / 2f
            val inwardOffset = if (group.stemUp) beamThickness else -beamThickness
            val firstStemX = stemXs.first()
            val lastStemX = stemXs.last()
            val totalDx = lastStemX - firstStemX

            fun beamYAt(x: Float): Float {
                if (totalDx <= 0.001f) return geometry.firstTipY
                val t = (x - firstStemX) / totalDx
                return geometry.firstTipY + (geometry.lastTipY - geometry.firstTipY) * t
            }

            if (colors.all { it == colors.first() }) {
                val leftX = firstStemX - halfStem
                val rightX = lastStemX + halfStem
                val leftY = beamYAt(leftX)
                val rightY = beamYAt(rightX)
                beamPath.reset()
                beamPath.moveTo(leftX, leftY)
                beamPath.lineTo(rightX, rightY)
                beamPath.lineTo(rightX, rightY + inwardOffset)
                beamPath.lineTo(leftX, leftY + inwardOffset)
                beamPath.close()
                drawPath(path = beamPath, color = colors.first())
            } else {
                for (i in stemXs.indices) {
                    val segLeftX = if (i == 0) firstStemX - halfStem else (stemXs[i - 1] + stemXs[i]) / 2f
                    val segRightX = if (i == stemXs.lastIndex) lastStemX + halfStem else (stemXs[i] + stemXs[i + 1]) / 2f
                    val segLeftY = beamYAt(segLeftX)
                    val segRightY = beamYAt(segRightX)
                    beamPath.reset()
                    beamPath.moveTo(segLeftX, segLeftY)
                    beamPath.lineTo(segRightX, segRightY)
                    beamPath.lineTo(segRightX, segRightY + inwardOffset)
                    beamPath.lineTo(segLeftX, segLeftY + inwardOffset)
                    beamPath.close()
                    drawPath(path = beamPath, color = colors[i])
                }
            }
        }

        // Draw subtle vertical connectors between simultaneous LH & RH notes
        if (usesGrand) {
            val beatSlots = HashMap<Int, Pair<Float?, Float?>>()
            exercise.notes.forEach { note ->
                val midi = note.midiNote ?: return@forEach
                val xStart = beatToX(note.startBeat)
                if (xStart < -120f || xStart > width + 120f) return@forEach
                val slotKey = (note.startBeat * 100f).roundToInt()
                val noteY = handMidiToY(note.hand, midi)
                val existing = beatSlots[slotKey]
                beatSlots[slotKey] = if (note.hand == PianoHand.RIGHT) {
                    noteY to existing?.second
                } else {
                    existing?.first to noteY
                }
            }
            beatSlots.forEach { (slotKey, pair) ->
                val rhY = pair.first
                val lhY = pair.second
                if (rhY != null && lhY != null) {
                    val x = beatToX(slotKey / 100f)
                    drawLine(
                        color = PianoColors.TextMuted.copy(alpha = 0.36f),
                        start = Offset(x, minOf(rhY, lhY) + noteRy),
                        end = Offset(x, maxOf(rhY, lhY) - noteRy),
                        strokeWidth = 1.1.dp.toPx(),
                        pathEffect = dashEffect
                    )
                }
            }
        }

        // Render Notes & Classical Rests
        exercise.notes.forEachIndexed { eventIdx, note ->
            val xStart = beatToX(note.startBeat)
            val rawWidth = note.durationBeats * pxPerBeat
            val xEnd = xStart + rawWidth
            if (xEnd < -120f || xStart > width + 120f) return@forEachIndexed

            val barWidth = (rawWidth - 6.dp.toPx()).coerceAtLeast(18.dp.toPx())

            if (note.isRest) {
                val restColor = PianoColors.TextMuted.copy(alpha = 0.85f)
                val restHand = note.hand
                when {
                    note.durationBeats >= 3.75f -> {
                        // Whole rest: solid bar hanging below 4th line (step 6 down to step 5)
                        val barW = defaultNoteRx * 1.6f
                        val topY = handStepFloatToY(restHand, 6f)
                        val botY = handStepFloatToY(restHand, 5f)
                        drawRect(
                            color = restColor,
                            topLeft = Offset(xStart - barW / 2f, topY),
                            size = Size(barW, (botY - topY).coerceAtLeast(3.dp.toPx()))
                        )
                    }
                    note.durationBeats >= 1.75f -> {
                        // Half rest: solid bar sitting on middle line (step 4 up to step 5)
                        val barW = defaultNoteRx * 1.6f
                        val topY = handStepFloatToY(restHand, 5f)
                        val botY = handStepFloatToY(restHand, 4f)
                        drawRect(
                            color = restColor,
                            topLeft = Offset(xStart - barW / 2f, topY),
                            size = Size(barW, (botY - topY).coerceAtLeast(3.dp.toPx()))
                        )
                    }
                    note.durationBeats <= 0.6f -> {
                        // Eighth rest: dot + curved hook + diagonal stem centered on middle line (step 4)
                        val yTop = handStepFloatToY(restHand, 5.4f)
                        val yBot = handStepFloatToY(restHand, 1.8f)
                        val hookX = xStart - stepSpacing * 0.7f
                        val stemTopX = xStart + stepSpacing * 0.75f
                        val stemBotX = xStart - stepSpacing * 0.25f
                        drawCircle(
                            color = restColor,
                            radius = (stepSpacing * 0.42f).coerceIn(2.0.dp.toPx(), 3.6.dp.toPx()),
                            center = Offset(hookX, yTop + stepSpacing * 0.35f)
                        )
                        restPath.reset()
                        restPath.moveTo(hookX, yTop + stepSpacing * 0.55f)
                        restPath.quadraticTo(
                            xStart + stepSpacing * 0.1f, yTop + stepSpacing * 0.9f,
                            stemTopX, yTop
                        )
                        restPath.lineTo(stemBotX, yBot)
                        drawPath(
                            path = restPath,
                            color = restColor,
                            style = Stroke(
                                width = (stepSpacing * 0.24f).coerceIn(1.5.dp.toPx(), 2.4.dp.toPx()),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                        )
                    }
                    else -> {
                        // Quarter rest: classical zigzag glyph centered around step 4
                        val y1 = handStepFloatToY(restHand, 6.5f)
                        val y2 = handStepFloatToY(restHand, 5.0f)
                        val y3 = handStepFloatToY(restHand, 3.6f)
                        val y4 = handStepFloatToY(restHand, 2.2f)
                        val y5 = handStepFloatToY(restHand, 1.3f)
                        val dx = stepSpacing * 0.68f
                        restPath.reset()
                        restPath.moveTo(xStart - dx * 0.35f, y1)
                        restPath.lineTo(xStart + dx * 0.65f, y2)
                        restPath.lineTo(xStart - dx * 0.45f, y3)
                        restPath.lineTo(xStart + dx * 0.55f, y4)
                        restPath.cubicTo(
                            xStart - dx * 0.4f, y4 - stepSpacing * 0.2f,
                            xStart - dx * 0.6f, y5,
                            xStart + dx * 0.15f, y5
                        )
                        drawPath(
                            path = restPath,
                            color = restColor,
                            style = Stroke(
                                width = (stepSpacing * 0.28f).coerceIn(1.7.dp.toPx(), 2.8.dp.toPx()),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                        )
                    }
                }
                return@forEachIndexed
            }

            val midi = note.midiNote ?: return@forEachIndexed
            val step = handStep(note.hand, midi)
            val noteY = handMidiToY(note.hand, midi)
            val eval = evalByEventIndex[eventIdx]
            val handColor = if (note.hand == PianoHand.LEFT) PianoColors.LeftHandPurple else PianoColors.TargetBlue

            val isWhole = note.durationBeats >= 3.75f
            val isHalf = !isWhole && note.durationBeats >= 1.75f
            val hasFlag = note.durationBeats <= 0.6f
            val isDotted = abs(note.durationBeats - 1.5f) < 0.05f || abs(note.durationBeats - 3.0f) < 0.05f
            val hasStem = !isWhole
            val noteRx = if (isWhole) noteRy * 1.48f else noteRy * 1.32f

            // Multi-ledger-line support above and below the 5-line staff
            if (step <= -2) {
                var ledgerStep = -2
                while (ledgerStep >= step) {
                    val ledgerY = if (note.hand == PianoHand.LEFT && showLeftStaff) {
                        bassStepToY(ledgerStep)
                    } else {
                        trebleStepToY(ledgerStep)
                    }
                    drawLine(
                        color = Color(0xFF5D6A84),
                        start = Offset(xStart - noteRx * 1.45f, ledgerY),
                        end = Offset(xStart + noteRx * 1.45f, ledgerY),
                        strokeWidth = 1.4.dp.toPx()
                    )
                    ledgerStep -= 2
                }
            } else if (step >= 10) {
                var ledgerStep = 10
                while (ledgerStep <= step) {
                    val ledgerY = if (note.hand == PianoHand.LEFT && showLeftStaff) {
                        bassStepToY(ledgerStep)
                    } else {
                        trebleStepToY(ledgerStep)
                    }
                    drawLine(
                        color = Color(0xFF5D6A84),
                        start = Offset(xStart - noteRx * 1.45f, ledgerY),
                        end = Offset(xStart + noteRx * 1.45f, ledgerY),
                        strokeWidth = 1.4.dp.toPx()
                    )
                    ledgerStep += 2
                }
            }

            val isCurrentPreviewNote =
                phase == SessionPhase.PREVIEWING &&
                    smoothBeat >= note.startBeat &&
                    smoothBeat < (note.startBeat + note.durationBeats)

            // Subtle Proportional Sustain Ribbon behind notehead
            val ribbonTop = noteY - ribbonH / 2f
            if (assists.showSustainRibbons) {
                val baseFill = if (isCurrentPreviewNote) {
                    handColor.copy(alpha = 0.36f)
                } else {
                    handColor.copy(alpha = 0.12f)
                }
                val baseStroke = if (isCurrentPreviewNote) {
                    handColor.copy(alpha = 0.75f)
                } else {
                    handColor.copy(alpha = 0.32f)
                }
                drawRoundRect(
                    color = baseFill,
                    topLeft = Offset(xStart, ribbonTop),
                    size = Size(barWidth, ribbonH),
                    cornerRadius = CornerRadius(ribbonH / 2f)
                )
                drawRoundRect(
                    color = baseStroke,
                    topLeft = Offset(xStart, ribbonTop),
                    size = Size(barWidth, ribbonH),
                    cornerRadius = CornerRadius(ribbonH / 2f),
                    style = Stroke(width = 0.8.dp.toPx())
                )

                // Live Hold Fill & Overflow Indicator inside slim ribbon
                if (assists.showLiveNoteHighlights && eval != null && eval.activeHoldStartMs != null) {
                    val actualStartBeat =
                        note.startBeat + ((eval.activeHoldStartMs - eval.expectedStartMs) / msPerBeat).toFloat()
                    val actualEndBeat = if (eval.activeHoldEndMs != null) {
                        note.startBeat + ((eval.activeHoldEndMs - eval.expectedStartMs) / msPerBeat).toFloat()
                    } else {
                        max(actualStartBeat, smoothBeat)
                    }
                    val holdStartX = beatToX(actualStartBeat)
                    val holdEndX = beatToX(actualEndBeat)
                    val barRight = xStart + barWidth

                    val fillColor = when {
                        eval.pitchVerdict == PitchVerdict.WRONG_KEY ||
                            eval.durationVerdict == DurationVerdict.TOO_LONG -> PianoColors.Coral
                        eval.durationVerdict == DurationVerdict.TOO_SHORT -> PianoColors.Amber
                        else -> PianoColors.Emerald
                    }

                    val clampedWidth = (minOf(holdEndX, barRight) - holdStartX).coerceAtLeast(6.dp.toPx())
                    drawRoundRect(
                        color = fillColor.copy(alpha = 0.78f),
                        topLeft = Offset(holdStartX, ribbonTop + 1.5.dp.toPx()),
                        size = Size(clampedWidth, (ribbonH - 3.dp.toPx()).coerceAtLeast(3.dp.toPx())),
                        cornerRadius = CornerRadius(ribbonH / 2f)
                    )

                    if (holdEndX > barRight + 2.dp.toPx()) {
                        drawRoundRect(
                            color = PianoColors.Coral.copy(alpha = 0.85f),
                            topLeft = Offset(barRight, ribbonTop + 2.dp.toPx()),
                            size = Size(holdEndX - barRight, (ribbonH - 4.dp.toPx()).coerceAtLeast(2.5.dp.toPx())),
                            cornerRadius = CornerRadius(ribbonH / 2f)
                        )
                    }
                }
            }

            // Notehead color from live evaluation, preview, or hand cue
            val noteheadColor = resolveNoteheadColor(eval, isCurrentPreviewNote, handColor)

            // Classical stem direction (beamed group overrides individual note direction)
            val beamGroup = beamMemberByEventIndex[eventIdx]
            val stemUp = beamGroup?.stemUp ?: (step < 4)
            val stemX = if (stemUp) xStart + noteRx * 0.88f else xStart - noteRx * 0.88f
            val stemStartY = if (stemUp) noteY - noteRy * 0.15f else noteY + noteRy * 0.15f
            val stemTipY = beamTipYByEventIndex[eventIdx]
                ?: (if (stemUp) noteY - stemLength else noteY + stemLength)
                    .coerceIn(6.dp.toPx(), height - 6.dp.toPx())

            if (hasStem) {
                drawLine(
                    color = noteheadColor,
                    start = Offset(stemX, stemStartY),
                    end = Offset(stemX, stemTipY),
                    strokeWidth = stemStroke,
                    cap = if (beamGroup != null) StrokeCap.Butt else StrokeCap.Round
                )

                // Classical eighth-note flag extending right from stem tip (omitted when beamed)
                if (hasFlag && beamGroup == null) {
                    val flagW = noteRx * 1.1f
                    val flagH = stemLength * 0.45f
                    flagPath.reset()
                    flagPath.moveTo(stemX, stemTipY)
                    if (stemUp) {
                        flagPath.cubicTo(
                            stemX + flagW * 0.65f, stemTipY + flagH * 0.35f,
                            stemX + flagW * 1.15f, stemTipY + flagH * 0.75f,
                            stemX + flagW * 0.65f, stemTipY + flagH
                        )
                    } else {
                        flagPath.cubicTo(
                            stemX + flagW * 0.65f, stemTipY - flagH * 0.35f,
                            stemX + flagW * 1.15f, stemTipY - flagH * 0.75f,
                            stemX + flagW * 0.65f, stemTipY - flagH
                        )
                    }
                    drawPath(
                        path = flagPath,
                        color = noteheadColor,
                        style = Stroke(width = stemStroke * 1.15f, cap = StrokeCap.Round)
                    )
                }
            }

            // Sharp accidental to the left of the notehead
            if (MidiUtils.isBlackKey(midi)) {
                val sharpLayout = textMeasurer.measure("\u266F", accidentalStyle)
                drawText(
                    textLayoutResult = sharpLayout,
                    topLeft = Offset(
                        xStart - noteRx - sharpLayout.size.width - 3.dp.toPx(),
                        noteY - sharpLayout.size.height / 2f
                    )
                )
            }

            // Tilted oval notehead (hollow for whole/half, solid for quarter/eighth)
            val ovalTopLeft = Offset(xStart - noteRx, noteY - noteRy)
            val ovalSize = Size(noteRx * 2f, noteRy * 2f)
            val tiltDegrees = if (isWhole) 0f else -20f
            rotate(degrees = tiltDegrees, pivot = Offset(xStart, noteY)) {
                if (isWhole || isHalf) {
                    drawOval(
                        color = PianoColors.Surface,
                        topLeft = ovalTopLeft,
                        size = ovalSize
                    )
                    drawOval(
                        color = noteheadColor,
                        topLeft = ovalTopLeft,
                        size = ovalSize,
                        style = Stroke(width = (stepSpacing * 0.30f).coerceIn(1.9.dp.toPx(), 3.0.dp.toPx()))
                    )
                } else {
                    drawOval(
                        color = noteheadColor,
                        topLeft = ovalTopLeft,
                        size = ovalSize
                    )
                }
            }

            // Augmentation dot for dotted half / dotted quarter notes
            if (isDotted) {
                val dotRadius = (stepSpacing * 0.32f).coerceIn(2.dp.toPx(), 3.4.dp.toPx())
                val dotX = xStart + noteRx + dotRadius * 2.2f
                val dotY = if (step % 2 == 0) noteY - stepSpacing * 0.55f else noteY
                drawCircle(
                    color = noteheadColor,
                    radius = dotRadius,
                    center = Offset(dotX, dotY)
                )
            }

            fun clampToHandTerritory(rawY: Float, itemHeight: Float): Float {
                val minY: Float
                val maxY: Float
                if (usesGrand) {
                    if (note.hand == PianoHand.LEFT) {
                        minY = (staffMidY + 3.dp.toPx()).coerceAtMost((height - itemHeight - 4.dp.toPx()).coerceAtLeast(4.dp.toPx()))
                        maxY = (height - itemHeight - 4.dp.toPx()).coerceAtLeast(minY)
                    } else {
                        minY = 4.dp.toPx()
                        maxY = (staffMidY - itemHeight - 3.dp.toPx()).coerceAtLeast(minY)
                    }
                } else {
                    minY = 4.dp.toPx()
                    maxY = (height - itemHeight - 4.dp.toPx()).coerceAtLeast(minY)
                }
                return rawY.coerceIn(minY, maxY)
            }

            // Sheet-music-style note names aligned cleanly below the staff
            if (assists.showNoteNames) {
                val staffBottom = if (note.hand == PianoHand.LEFT && showLeftStaff) {
                    bassTopY + bassSpan
                } else {
                    trebleTopY + trebleSpan
                }
                val lowestVisualY = maxOf(
                    noteY + noteRy,
                    if (hasStem && !stemUp) stemTipY else noteY + noteRy
                )
                val baseLabelY = maxOf(staffBottom + stepSpacing * 1.15f, lowestVisualY + 3.dp.toPx())
                if (noteNaming == NoteNamingSystem.DUAL) {
                    val engLayout = textMeasurer.measure(
                        MidiUtils.midiToName(midi, NoteNamingSystem.ENGLISH, includeOctave = false),
                        dualEnglishLabelStyle
                    )
                    val solLayout = textMeasurer.measure(
                        MidiUtils.midiToName(midi, NoteNamingSystem.SOLFEGE, includeOctave = false),
                        noteLabelStyle
                    )
                    val lineGap = 1.dp.toPx()
                    val totalH = engLayout.size.height + lineGap + solLayout.size.height
                    val labelY = clampToHandTerritory(baseLabelY, totalH)
                    drawText(
                        textLayoutResult = engLayout,
                        topLeft = Offset(xStart - engLayout.size.width / 2f, labelY)
                    )
                    drawText(
                        textLayoutResult = solLayout,
                        topLeft = Offset(
                            xStart - solLayout.size.width / 2f,
                            labelY + engLayout.size.height + lineGap
                        )
                    )
                } else {
                    val noteNameLayout = textMeasurer.measure(
                        MidiUtils.midiToName(midi, noteNaming),
                        noteLabelStyle
                    )
                    val labelY = clampToHandTerritory(baseLabelY, noteNameLayout.size.height.toFloat())
                    drawText(
                        textLayoutResult = noteNameLayout,
                        topLeft = Offset(xStart - noteNameLayout.size.width / 2f, labelY)
                    )
                }
            }

            // Plain serif finger number (1-5) cleanly above the staff
            val finger = note.fingerHint
            if (assists.showFingerNumbers && finger != null && eventIdx in displayedFingerIndices) {
                val fingerLayout = textMeasurer.measure(finger.toString(), fingerLabelStyle)
                val fingerH = fingerLayout.size.height.toFloat()
                val staffTop = if (note.hand == PianoHand.LEFT && showLeftStaff) {
                    bassTopY
                } else {
                    trebleTopY
                }
                val highestVisualY = minOf(
                    noteY - noteRy,
                    if (hasStem && stemUp) stemTipY else noteY - noteRy
                )
                val rawFingerY = minOf(
                    staffTop - stepSpacing * 1.1f - fingerH,
                    highestVisualY - fingerH - 3.dp.toPx()
                )
                val fingerY = clampToHandTerritory(rawFingerY, fingerH)
                drawText(
                    textLayoutResult = fingerLayout,
                    topLeft = Offset(xStart - fingerLayout.size.width / 2f, fingerY)
                )
            }

            // Floating Feedback Badge
            val badgeText = if (assists.showLiveFeedbackBadges) eval?.feedbackBadgeText(noteNaming) else null
            if (eval != null && badgeText != null) {
                val badgeBg = when {
                    eval.timingVerdict == TimingVerdict.MISSED ||
                        eval.pitchVerdict == PitchVerdict.WRONG_KEY ||
                        eval.durationVerdict == DurationVerdict.TOO_LONG -> PianoColors.Coral
                    eval.timingVerdict == TimingVerdict.TOO_SOON ||
                        eval.timingVerdict == TimingVerdict.TOO_LATE ||
                        eval.durationVerdict == DurationVerdict.TOO_SHORT -> PianoColors.Amber
                    else -> PianoColors.Emerald
                }
                val badgeMeasured = textMeasurer.measure(badgeText, badgeStyle)
                val padX = 7.dp.toPx()
                val padY = 3.dp.toPx()
                val pillW = badgeMeasured.size.width + padX * 2f
                val pillH = badgeMeasured.size.height + padY * 2f
                val rawRowY = when {
                    usesGrand && note.hand == PianoHand.LEFT ->
                        if (eval.targetIndex % 2 == 0) height * 0.87f else height * 0.92f
                    usesGrand ->
                        if (eval.targetIndex % 2 == 0) height * 0.02f else height * 0.08f
                    else ->
                        if (eval.targetIndex % 2 == 0) height * 0.03f else height * 0.11f
                }
                val rowY = rawRowY.coerceIn(3.dp.toPx(), (height - pillH - 3.dp.toPx()).coerceAtLeast(3.dp.toPx()))
                val pillX = (xStart + minOf(barWidth * 0.35f, 30.dp.toPx()) - pillW / 2f)
                    .coerceAtMost((width - pillW - 6.dp.toPx()).coerceAtLeast(6.dp.toPx()))

                if (pillX + pillW > 0f && pillX < width) {
                    drawRoundRect(
                        color = badgeBg,
                        topLeft = Offset(pillX, rowY),
                        size = Size(pillW, pillH),
                        cornerRadius = CornerRadius(pillH / 2f)
                    )
                    drawText(
                        textLayoutResult = badgeMeasured,
                        topLeft = Offset(pillX + padX, rowY + padY)
                    )
                }
            }
        }

        // Playhead Line ("NOW")
        val playheadColor = if (phase == SessionPhase.PREVIEWING) {
            PianoColors.TargetBlue
        } else {
            PianoColors.WarmGold
        }
        drawLine(
            color = playheadColor,
            start = Offset(playheadX, 6.dp.toPx()),
            end = Offset(playheadX, height - 6.dp.toPx()),
            strokeWidth = 2.4.dp.toPx()
        )
        drawCircle(
            color = playheadColor,
            radius = 5.dp.toPx(),
            center = Offset(playheadX, 10.dp.toPx())
        )
    }
}

internal data class StaffLayoutMetrics(
    val isNarrow: Boolean,
    val stepSpacing: Float,
    val trebleTopY: Float,
    val trebleSpan: Float,
    val bassTopY: Float,
    val bassSpan: Float,
    val clefLeft: Float,
    val trebleClefW: Float,
    val bassArcWidth: Float,
    val bassDotX: Float,
    val bassDotRadius: Float,
    val clefRightEdge: Float,
    val playheadX: Float
)

internal fun computeStaffLayoutMetrics(
    width: Float,
    height: Float,
    density: Float,
    usesGrand: Boolean,
    timeSigWidth: Float
): StaffLayoutMetrics {
    val isNarrow = width < 480f * density
    val stepSpacing = if (usesGrand) {
        minOf(height * 0.033f, width * 0.024f).coerceIn(5.2f * density, 10.5f * density)
    } else {
        minOf(height * 0.055f, width * 0.026f).coerceIn(6.5f * density, 11.5f * density)
    }
    val trebleSpan = stepSpacing * 8f
    val bassSpan = stepSpacing * 8f
    val trebleTopY: Float
    val bassTopY: Float
    if (usesGrand) {
        val maxGap = (height - trebleSpan - bassSpan - 36f * density).coerceAtLeast(stepSpacing * 4.5f)
        val gap = maxOf(stepSpacing * 6.5f, height * 0.22f).coerceAtMost(minOf(maxGap, stepSpacing * 11f))
        val totalGrandH = trebleSpan + bassSpan + gap
        trebleTopY = ((height - totalGrandH) / 2f).coerceAtLeast(18f * density)
        bassTopY = trebleTopY + trebleSpan + gap
    } else {
        trebleTopY = (height - trebleSpan) / 2f
        bassTopY = trebleTopY
    }

    val clefLeft = if (usesGrand) 21f * density else 14f * density
    val trebleClefW = stepSpacing * 5.6f
    val bassArcWidth = stepSpacing * 3.75f
    val bassDotX = clefLeft + bassArcWidth + stepSpacing * 0.95f
    val bassDotRadius = stepSpacing * 0.36f
    val clefRightEdge = clefLeft + maxOf(
        trebleClefW * 0.96f,
        bassArcWidth + stepSpacing * 0.95f + bassDotRadius
    )

    val basePlayheadX = if (isNarrow) {
        (width * 0.25f).coerceIn(88f * density, 120f * density)
    } else {
        (width * 0.16f).coerceIn(92f * density, 145f * density)
    }
    val minPlayheadForClef = clefRightEdge + timeSigWidth + 14f * density
    val playheadX = maxOf(basePlayheadX, minPlayheadForClef).coerceAtMost(width * 0.38f)

    return StaffLayoutMetrics(
        isNarrow = isNarrow,
        stepSpacing = stepSpacing,
        trebleTopY = trebleTopY,
        trebleSpan = trebleSpan,
        bassTopY = bassTopY,
        bassSpan = bassSpan,
        clefLeft = clefLeft,
        trebleClefW = trebleClefW,
        bassArcWidth = bassArcWidth,
        bassDotX = bassDotX,
        bassDotRadius = bassDotRadius,
        clefRightEdge = clefRightEdge,
        playheadX = playheadX
    )
}

internal data class BeamGroup(
    val eventIndices: List<Int>,
    val hand: PianoHand,
    val stemUp: Boolean
)

internal data class BeamGeometry(
    val firstTipY: Float,
    val lastTipY: Float,
    val stemTipYs: List<Float>
)

internal fun computeBeamGroups(
    notes: List<NoteEvent>,
    showLeftStaff: Boolean
): List<BeamGroup> {
    val groups = mutableListOf<BeamGroup>()

    for (hand in PianoHand.entries) {
        val handNotes = notes.withIndex()
            .filter { it.value.hand == hand }
            .sortedBy { it.value.startBeat }

        val currentRun = mutableListOf<IndexedValue<NoteEvent>>()
        var currentBeatIndex = Int.MIN_VALUE

        fun flushRun() {
            if (currentRun.size >= 2) {
                val steps = currentRun.map { indexed ->
                    val midi = indexed.value.midiNote!!
                    if (hand == PianoHand.LEFT && showLeftStaff) {
                        MidiUtils.bassStaffStepFromG2(midi)
                    } else {
                        MidiUtils.trebleStaffStepFromE4(midi)
                    }
                }
                groups.add(
                    BeamGroup(
                        eventIndices = currentRun.map { it.index },
                        hand = hand,
                        stemUp = resolveBeamStemUp(steps)
                    )
                )
            }
            currentRun.clear()
            currentBeatIndex = Int.MIN_VALUE
        }

        for (indexed in handNotes) {
            val note = indexed.value
            val isEighthNote = !note.isRest && note.durationBeats <= 0.6f
            if (!isEighthNote) {
                flushRun()
                continue
            }

            val beatIndex = floor(note.startBeat + 0.001f).toInt()
            if (currentRun.isEmpty()) {
                currentRun.add(indexed)
                currentBeatIndex = beatIndex
            } else {
                val prev = currentRun.last().value
                val isSameBeat = beatIndex == currentBeatIndex
                val isConsecutive = abs((prev.startBeat + prev.durationBeats) - note.startBeat) < 0.02f &&
                    note.startBeat > prev.startBeat + 0.01f
                if (isSameBeat && isConsecutive) {
                    currentRun.add(indexed)
                } else {
                    flushRun()
                    currentRun.add(indexed)
                    currentBeatIndex = beatIndex
                }
            }
        }
        flushRun()
    }

    return groups
}

internal fun resolveBeamStemUp(steps: List<Int>): Boolean {
    if (steps.isEmpty()) return true
    val maxDist = steps.maxOf { abs(it - 4) }
    if (maxDist == 0) return false
    val hasBelow = steps.any { it < 4 && (4 - it) == maxDist }
    val hasAbove = steps.any { it > 4 && (it - 4) == maxDist }
    if (hasBelow && !hasAbove) return true
    if (hasAbove && !hasBelow) return false
    return steps.average() < 4.0
}

internal fun computeBeamGeometry(
    stemXs: List<Float>,
    noteYs: List<Float>,
    stemUp: Boolean,
    stemLength: Float,
    stepSpacing: Float,
    minY: Float,
    maxY: Float
): BeamGeometry {
    require(stemXs.size == noteYs.size && stemXs.isNotEmpty())
    val firstX = stemXs.first()
    val lastX = stemXs.last()
    val dx = lastX - firstX

    val rawDeltaY = if (noteYs.size == 2) {
        noteYs.last() - noteYs.first()
    } else {
        val endDelta = noteYs.last() - noteYs.first()
        val reversesDirection = (1 until noteYs.lastIndex).any { i ->
            val d1 = noteYs[i] - noteYs[0]
            val d2 = noteYs.last() - noteYs[i]
            (endDelta >= 0f && (d1 < -0.5f || d2 < -0.5f)) ||
                (endDelta <= 0f && (d1 > 0.5f || d2 > 0.5f))
        }
        if (reversesDirection) 0f else endDelta
    }

    val maxDelta = minOf(stepSpacing * 1.5f, max(0f, dx) * 0.28f)
    val beamDeltaY = rawDeltaY.coerceIn(-maxDelta, maxDelta)
    val slope = if (dx > 0.001f) beamDeltaY / dx else 0f

    var firstTipY = if (stemUp) {
        stemXs.indices.minOf { i -> noteYs[i] - stemLength - slope * (stemXs[i] - firstX) }
    } else {
        stemXs.indices.maxOf { i -> noteYs[i] + stemLength - slope * (stemXs[i] - firstX) }
    }
    var lastTipY = firstTipY + slope * dx

    val minTip = minOf(firstTipY, lastTipY)
    val maxTip = maxOf(firstTipY, lastTipY)
    if (minTip < minY) {
        val shift = minY - minTip
        firstTipY += shift
        lastTipY += shift
    } else if (maxTip > maxY) {
        val shift = maxTip - maxY
        firstTipY -= shift
        lastTipY -= shift
    }
    firstTipY = firstTipY.coerceIn(minY, maxY)
    lastTipY = lastTipY.coerceIn(minY, maxY)

    val stemTipYs = stemXs.map { x ->
        if (dx > 0.001f) {
            val t = (x - firstX) / dx
            firstTipY + (lastTipY - firstTipY) * t
        } else {
            firstTipY
        }
    }

    return BeamGeometry(
        firstTipY = firstTipY,
        lastTipY = lastTipY,
        stemTipYs = stemTipYs
    )
}

internal fun computeDisplayedFingerIndices(
    notes: List<NoteEvent>,
    beatsPerBar: Int,
    sparse: Boolean
): Set<Int> {
    if (!sparse) {
        return buildSet {
            notes.forEachIndexed { index, note ->
                if (!note.isRest && note.fingerHint != null) {
                    add(index)
                }
            }
        }
    }

    val displayed = HashSet<Int>()
    for (hand in PianoHand.entries) {
        val handNotes = notes.withIndex()
            .filter { it.value.hand == hand && !it.value.isRest && it.value.fingerHint != null }
            .sortedBy { it.value.startBeat }

        val seenMidiToFinger = mutableMapOf<Int, Int>()
        var lastFinger: Int? = null
        for (indexed in handNotes) {
            val note = indexed.value
            val midi = note.midiNote ?: continue
            val finger = note.fingerHint ?: continue
            val inFirstBar = note.startBeat < beatsPerBar - 0.001f
            val isNewPitch = seenMidiToFinger[midi] == null
            val isPositionShift = seenMidiToFinger[midi] != finger
            if ((inFirstBar && finger != lastFinger) || isNewPitch || isPositionShift) {
                displayed.add(indexed.index)
            }
            seenMidiToFinger[midi] = finger
            lastFinger = finger
        }
    }
    return displayed
}
