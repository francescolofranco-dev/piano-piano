package dev.lofrancolabs.pianopiano

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lofrancolabs.pianopiano.ui.PianoPianoViewModel
import dev.lofrancolabs.pianopiano.ui.PlayStoreLauncher
import dev.lofrancolabs.pianopiano.ui.screens.MainScreen
import dev.lofrancolabs.pianopiano.ui.theme.PianoPianoTheme

class MainActivity : ComponentActivity() {
    private val viewModel: PianoPianoViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val tipJarState by viewModel.tipJarState.collectAsStateWithLifecycle()
            val permissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { granted ->
                viewModel.onPermissionChanged(granted)
            }

            LaunchedEffect(Unit) {
                val granted = ContextCompat.checkSelfPermission(
                    this@MainActivity,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                viewModel.onPermissionChanged(granted)
            }

            PianoPianoTheme {
                MainScreen(
                    uiState = uiState,
                    tipJarState = tipJarState,
                    onSelectDifficulty = { difficulty ->
                        viewModel.selectDifficulty(difficulty, autoStart = false)
                    },
                    onSelectHandMode = { handMode ->
                        viewModel.selectHandMode(handMode, autoStart = false)
                    },
                    onNextExercise = { viewModel.nextExercise(autoStart = true) },
                    onSelectNoteNaming = viewModel::setNoteNaming,
                    onAdjustBpm = viewModel::adjustBpm,
                    onSelectSensitivity = viewModel::setMicSensitivity,
                    onSelectMicSourceMode = viewModel::setMicSourceMode,
                    onRequestMicPermission = {
                        permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onCalibrate = viewModel::startCalibration,
                    onClearDetectedNotes = viewModel::clearRecentDetectedNotes,
                    onPreview = viewModel::startPreview,
                    onStartOrStopPractice = viewModel::startPractice,
                    onNextExerciseSummary = viewModel::selectNextExerciseAndCloseSummary,
                    onDismissSummary = viewModel::dismissSummary,
                    onOpenTipJar = viewModel::openTipJar,
                    onPurchaseTip = { tier -> viewModel.purchaseTip(this@MainActivity, tier) },
                    onDismissTipJar = viewModel::onTipJarDismissed,
                    onRateApp = {
                        if (PlayStoreLauncher.openStoreReviews(this@MainActivity)) {
                            viewModel.onRateAppLaunched()
                        } else {
                            viewModel.onRateAppUnavailable()
                        }
                    },
                    onSnoozeReviewPrompt = viewModel::onReviewPromptSnoozed,
                    onOptOutReviewPrompt = viewModel::onReviewPromptOptedOut
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        viewModel.onPermissionChanged(granted)
        viewModel.onResume()
    }

    override fun onPause() {
        viewModel.onPause()
        super.onPause()
    }
}
