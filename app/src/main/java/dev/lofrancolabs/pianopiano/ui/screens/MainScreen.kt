package dev.lofrancolabs.pianopiano.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lofrancolabs.pianopiano.billing.TipJarUiState
import dev.lofrancolabs.pianopiano.billing.TipTier
import dev.lofrancolabs.pianopiano.model.BeginnerDifficulty
import dev.lofrancolabs.pianopiano.model.HandMode
import dev.lofrancolabs.pianopiano.model.MicSensitivity
import dev.lofrancolabs.pianopiano.model.MicSourceMode
import dev.lofrancolabs.pianopiano.model.MidiUtils
import dev.lofrancolabs.pianopiano.model.NoteNamingSystem
import dev.lofrancolabs.pianopiano.model.SessionPhase
import dev.lofrancolabs.pianopiano.ui.PianoPianoUiState
import dev.lofrancolabs.pianopiano.ui.components.AppMenuDrawer
import dev.lofrancolabs.pianopiano.ui.components.StaffTimelineCanvas
import dev.lofrancolabs.pianopiano.ui.theme.PianoColors
import kotlinx.coroutines.launch
import kotlin.math.floor

@Composable
fun MainScreen(
    uiState: PianoPianoUiState,
    tipJarState: TipJarUiState,
    onSelectDifficulty: (BeginnerDifficulty) -> Unit,
    onSelectHandMode: (HandMode) -> Unit,
    onNextExercise: () -> Unit,
    onSelectNoteNaming: (NoteNamingSystem) -> Unit,
    onAdjustBpm: (Int) -> Unit,
    onSelectSensitivity: (MicSensitivity) -> Unit,
    onSelectMicSourceMode: (MicSourceMode) -> Unit,
    onRequestMicPermission: () -> Unit,
    onCalibrate: () -> Unit,
    onClearDetectedNotes: () -> Unit,
    onPreview: () -> Unit,
    onStartOrStopPractice: () -> Unit,
    onNextExerciseSummary: () -> Unit,
    onDismissSummary: () -> Unit,
    onOpenTipJar: () -> Unit,
    onPurchaseTip: (TipTier) -> Unit,
    onDismissTipJar: () -> Unit,
    onRateApp: () -> Unit,
    onSnoozeReviewPrompt: () -> Unit,
    onOptOutReviewPrompt: () -> Unit
) {
    var showAboutDialog by remember { mutableStateOf(false) }
    var showDetectionTestDialog by remember { mutableStateOf(false) }
    var showTipJarDialog by remember { mutableStateOf(false) }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val coroutineScope = rememberCoroutineScope()

    val assists = uiState.selectedExercise.difficulty.assists
    val isActivePractice = uiState.phase == SessionPhase.COUNT_IN || uiState.phase == SessionPhase.PLAYING
    val isPlaying = uiState.phase == SessionPhase.PLAYING
    val isPreviewing = uiState.phase == SessionPhase.PREVIEWING
    val isMinimalRunning = isPlaying && assists.minimalActiveUi
    val showBeatIndicator = uiState.phase == SessionPhase.COUNT_IN ||
        (isPlaying && assists.showPlayingBeatCounter) ||
        (isPreviewing && assists.showPlayingBeatCounter)
    val showProgressBar = isPlaying && assists.showExerciseProgressBar && uiState.selectedExercise.totalBeats > 0f
    val showHeardInSubtitle = !isPlaying || assists.showLiveHeardNoteDuringPlay

    val outerVerticalPad by animateDpAsState(
        targetValue = if (isActivePractice) 2.dp else 4.dp,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "outerVerticalPad"
    )
    val verticalGap by animateDpAsState(
        targetValue = if (isActivePractice) 4.dp else 6.dp,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "verticalGap"
    )
    val actionButtonHeight by animateDpAsState(
        targetValue = if (isActivePractice) 30.dp else 34.dp,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "actionButtonHeight"
    )

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = !isActivePractice,
        drawerContent = {
            AppMenuDrawer(
                uiState = uiState,
                onSelectNoteNaming = onSelectNoteNaming,
                onSelectDifficulty = { diff ->
                    coroutineScope.launch { drawerState.close() }
                    onSelectDifficulty(diff)
                },
                onSelectHandMode = { mode ->
                    coroutineScope.launch { drawerState.close() }
                    onSelectHandMode(mode)
                },
                onAdjustBpm = onAdjustBpm,
                onOpenDetectionTest = {
                    coroutineScope.launch { drawerState.close() }
                    showDetectionTestDialog = true
                },
                onOpenTipJar = {
                    coroutineScope.launch { drawerState.close() }
                    onOpenTipJar()
                    showTipJarDialog = true
                },
                onRateApp = {
                    coroutineScope.launch { drawerState.close() }
                    onRateApp()
                },
                onOpenAbout = {
                    coroutineScope.launch { drawerState.close() }
                    showAboutDialog = true
                }
            )
        }
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(PianoColors.Background)
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            val isPortrait = maxHeight > maxWidth
            val horizontalPad = if (isPortrait) 12.dp else 10.dp
            val portraitActionHeight = 42.dp

            val heardText = if (showHeardInSubtitle) {
                if (uiState.heardMidis.isNotEmpty()) {
                    uiState.heardMidis.sorted().joinToString(" + ") { midi ->
                        MidiUtils.midiToName(midi, uiState.noteNaming)
                    }
                } else {
                    uiState.heardMidi?.let { midi -> MidiUtils.midiToName(midi, uiState.noteNaming) }
                }
            } else {
                null
            }
            val heardSuffix = heardText?.let { " • $it" }.orEmpty()
            val subtitleText = uiState.statusMessage
                ?: "${uiState.bpm} BPM • ${uiState.handMode.shortLabel}$heardSuffix"
            val subtitleColor = when {
                uiState.statusMessage != null -> PianoColors.WarmGold
                heardText != null -> PianoColors.Emerald
                else -> PianoColors.TextMuted
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = horizontalPad, vertical = outerVerticalPad),
                verticalArrangement = Arrangement.spacedBy(verticalGap)
            ) {
                if (isPortrait) {
                    // Portrait Header: Menu + Title/Status + Level Badge (hidden on minimal active UI)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconButton(
                            onClick = { coroutineScope.launch { drawerState.open() } },
                            enabled = !isActivePractice,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Menu,
                                contentDescription = "Open menu",
                                tint = PianoColors.TextPrimary,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = !isActivePractice) {
                                    coroutineScope.launch { drawerState.open() }
                                }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = uiState.selectedExercise.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = PianoColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = subtitleText,
                                style = MaterialTheme.typography.labelSmall,
                                color = subtitleColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (!isMinimalRunning) {
                            Text(
                                text = "Lv ${uiState.playerProgress.level}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = PianoColors.WarmGold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(PianoColors.WarmGold.copy(alpha = 0.14f))
                                    .border(1.dp, PianoColors.WarmGold.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                                    .clickable(enabled = !isActivePractice) {
                                        coroutineScope.launch { drawerState.open() }
                                    }
                                    .padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = showBeatIndicator,
                        enter = fadeIn(tween(150)),
                        exit = fadeOut(tween(150))
                    ) {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            TopBarBeatIndicator(
                                phase = uiState.phase,
                                countInBeat = uiState.countInBeat,
                                beatPosition = uiState.beatPosition,
                                beatsPerBar = uiState.selectedExercise.beatsPerBar
                            )
                        }
                    }
                } else {
                    // Single Slim Landscape Top Control Bar
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        IconButton(
                            onClick = { coroutineScope.launch { drawerState.open() } },
                            enabled = !isActivePractice,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Menu,
                                contentDescription = "Open menu",
                                tint = PianoColors.TextPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        // Title, inline status/BPM, and Level badge
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = !isActivePractice) {
                                    coroutineScope.launch { drawerState.open() }
                                }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f, fill = false)) {
                                Text(
                                    text = uiState.selectedExercise.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = PianoColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = subtitleText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = subtitleColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (!isMinimalRunning) {
                                Text(
                                    text = "Lv ${uiState.playerProgress.level}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = PianoColors.WarmGold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(PianoColors.WarmGold.copy(alpha = 0.14f))
                                        .border(1.dp, PianoColors.WarmGold.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }

                        // Center Beat / Count-In Indicator (outside pentagram so it never covers notes)
                        AnimatedVisibility(
                            visible = showBeatIndicator,
                            enter = fadeIn(tween(150)),
                            exit = fadeOut(tween(150))
                        ) {
                            TopBarBeatIndicator(
                                phase = uiState.phase,
                                countInBeat = uiState.countInBeat,
                                beatPosition = uiState.beatPosition,
                                beatsPerBar = uiState.selectedExercise.beatsPerBar
                            )
                        }

                        // Right Inline Action Buttons
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val buttonPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                            Button(
                                onClick = {
                                    if (!uiState.hasMicPermission) {
                                        onRequestMicPermission()
                                    } else {
                                        onStartOrStopPractice()
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isActivePractice) PianoColors.Coral else PianoColors.Emerald,
                                    contentColor = PianoColors.Background
                                ),
                                contentPadding = buttonPadding,
                                modifier = Modifier.height(actionButtonHeight)
                            ) {
                                Icon(
                                    imageVector = if (isActivePractice) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                    contentDescription = if (isActivePractice) "Stop" else "Start",
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = if (isActivePractice) "Stop" else "Play",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }

                            if (!isMinimalRunning) {
                                OutlinedButton(
                                    onClick = onPreview,
                                    enabled = !isActivePractice && uiState.phase != SessionPhase.CALIBRATING,
                                    contentPadding = buttonPadding,
                                    modifier = Modifier.height(actionButtonHeight)
                                ) {
                                    Icon(
                                        imageVector = if (isPreviewing) Icons.Rounded.Stop else Icons.Rounded.Headphones,
                                        contentDescription = "Listen",
                                        tint = PianoColors.TargetBlue,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = if (isPreviewing) "Stop" else "Listen",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = PianoColors.TextPrimary,
                                        maxLines = 1
                                    )
                                }

                                OutlinedButton(
                                    onClick = onNextExercise,
                                    enabled = uiState.phase != SessionPhase.CALIBRATING,
                                    contentPadding = buttonPadding,
                                    modifier = Modifier.height(actionButtonHeight)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.SkipNext,
                                        contentDescription = "Next exercise",
                                        tint = PianoColors.WarmGold,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(2.dp))
                                    Text(
                                        text = "Next",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = PianoColors.WarmGold,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                // Compact permission rationale banner when Microphone lacks permission
                if (!uiState.hasMicPermission) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(PianoColors.WarmGold.copy(alpha = 0.14f))
                            .border(1.dp, PianoColors.WarmGold.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Allow Microphone access so Piano Piano can listen to your acoustic piano.",
                            style = MaterialTheme.typography.bodySmall,
                            color = PianoColors.TextPrimary,
                            maxLines = if (isPortrait) 2 else 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = onRequestMicPermission,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = PianoColors.WarmGold,
                                contentColor = PianoColors.Background
                            ),
                            modifier = Modifier.height(28.dp)
                        ) {
                            Text(
                                text = "Allow Mic",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // Exercise Progress Bar (shown only on Beginner difficulty during active play)
                if (showProgressBar) {
                    val progressFraction = (uiState.beatPosition / uiState.selectedExercise.totalBeats)
                        .coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { progressFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp)),
                        color = PianoColors.WarmGold,
                        trackColor = PianoColors.SurfaceElevated
                    )
                }

                // Center Stage: Classical Pentagram Staff + Subtle Proportional Sustain Ribbons
                StaffTimelineCanvas(
                    exercise = uiState.selectedExercise,
                    bpm = uiState.bpm,
                    beatClockOriginMs = uiState.beatClockOriginMs,
                    phase = uiState.phase,
                    beatPosition = uiState.beatPosition,
                    countInBeat = uiState.countInBeat,
                    beatFlashAlpha = uiState.beatFlashAlpha,
                    evaluations = uiState.evaluations,
                    noteNaming = uiState.noteNaming,
                    assists = assists,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )

                // Portrait Bottom Action Bar
                if (isPortrait) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                if (!uiState.hasMicPermission) {
                                    onRequestMicPermission()
                                } else {
                                    onStartOrStopPractice()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isActivePractice) PianoColors.Coral else PianoColors.Emerald,
                                contentColor = PianoColors.Background
                            ),
                            modifier = Modifier
                                .weight(1.2f)
                                .height(portraitActionHeight)
                        ) {
                            Icon(
                                imageVector = if (isActivePractice) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                contentDescription = if (isActivePractice) "Stop" else "Start",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (isActivePractice) "Stop" else "Play",
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }

                        if (!isMinimalRunning) {
                            OutlinedButton(
                                onClick = onPreview,
                                enabled = !isActivePractice && uiState.phase != SessionPhase.CALIBRATING,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(portraitActionHeight)
                            ) {
                                Icon(
                                    imageVector = if (isPreviewing) Icons.Rounded.Stop else Icons.Rounded.Headphones,
                                    contentDescription = "Listen",
                                    tint = PianoColors.TargetBlue,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (isPreviewing) "Stop" else "Listen",
                                    color = PianoColors.TextPrimary,
                                    maxLines = 1
                                )
                            }

                            OutlinedButton(
                                onClick = onNextExercise,
                                enabled = uiState.phase != SessionPhase.CALIBRATING,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(portraitActionHeight)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SkipNext,
                                    contentDescription = "Next exercise",
                                    tint = PianoColors.WarmGold,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(2.dp))
                                Text(
                                    text = "Next",
                                    color = PianoColors.WarmGold,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    uiState.summary?.let { summary ->
        ScorecardDialog(
            summary = summary,
            xpReward = uiState.lastXpReward,
            showReviewPrompt = uiState.showReviewPromptInSummary,
            onRateApp = onRateApp,
            onSnoozeReviewPrompt = onSnoozeReviewPrompt,
            onOptOutReviewPrompt = onOptOutReviewPrompt,
            onRetry = {
                onDismissSummary()
                onStartOrStopPractice()
            },
            onNextExercise = onNextExerciseSummary,
            onDismiss = onDismissSummary
        )
    }

    if (showAboutDialog) {
        AboutPrivacyDialog(
            onOpenTipJar = {
                showAboutDialog = false
                onOpenTipJar()
                showTipJarDialog = true
            },
            onRateApp = {
                showAboutDialog = false
                onRateApp()
            },
            onDismiss = { showAboutDialog = false }
        )
    }

    if (showTipJarDialog) {
        TipJarDialog(
            state = tipJarState,
            onPurchaseTier = onPurchaseTip,
            onRetry = onOpenTipJar,
            onDismiss = {
                showTipJarDialog = false
                onDismissTipJar()
            }
        )
    }

    if (showDetectionTestDialog) {
        NoteDetectionTestDialog(
            uiState = uiState,
            onRequestMicPermission = onRequestMicPermission,
            onSelectSensitivity = onSelectSensitivity,
            onSelectSourceMode = onSelectMicSourceMode,
            onCalibrate = onCalibrate,
            onClearDetectedNotes = onClearDetectedNotes,
            onDismiss = { showDetectionTestDialog = false }
        )
    }
}

@Composable
private fun TopBarBeatIndicator(
    phase: SessionPhase,
    countInBeat: Int,
    beatPosition: Float,
    beatsPerBar: Int
) {
    val barBeats = beatsPerBar.coerceIn(2, 6)
    val isCountIn = phase == SessionPhase.COUNT_IN
    val activeBeat = if (isCountIn) {
        countInBeat.coerceIn(1, barBeats)
    } else {
        (((floor(beatPosition).toInt() % barBeats) + barBeats) % barBeats) + 1
    }
    val activeColor = if (phase == SessionPhase.PREVIEWING) PianoColors.TargetBlue else PianoColors.WarmGold
    val containerBg = if (isCountIn) PianoColors.WarmGold.copy(alpha = 0.14f) else PianoColors.Surface
    val containerBorder = if (isCountIn) PianoColors.WarmGold.copy(alpha = 0.55f) else PianoColors.Border

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(containerBg)
            .border(1.dp, containerBorder, RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (isCountIn) {
            Text(
                text = "COUNT-IN",
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                color = PianoColors.WarmGold,
                maxLines = 1,
                style = TextStyle(
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                    lineHeight = 10.sp,
                    lineHeightStyle = LineHeightStyle(
                        alignment = LineHeightStyle.Alignment.Center,
                        trim = LineHeightStyle.Trim.Both
                    )
                )
            )
        }
        for (beat in 1..barBeats) {
            val isCurrent = beat == activeBeat
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(if (isCurrent) activeColor else PianoColors.SurfaceElevated),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = beat.toString(),
                    fontSize = 10.5.sp,
                    fontWeight = if (isCurrent) FontWeight.ExtraBold else FontWeight.SemiBold,
                    color = if (isCurrent) PianoColors.Background else PianoColors.TextMuted,
                    textAlign = TextAlign.Center,
                    style = TextStyle(
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                        lineHeight = 10.5.sp,
                        lineHeightStyle = LineHeightStyle(
                            alignment = LineHeightStyle.Alignment.Center,
                            trim = LineHeightStyle.Trim.Both
                        )
                    )
                )
            }
        }
    }
}
