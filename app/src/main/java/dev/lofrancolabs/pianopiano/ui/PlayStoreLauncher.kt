package dev.lofrancolabs.pianopiano.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import dev.lofrancolabs.pianopiano.BuildConfig

object PlayStoreLauncher {
    private const val PLAY_STORE_APP_PACKAGE = "com.android.vending"
    private const val DEBUG_SUFFIX = ".debug"

    fun resolveStorePackageId(applicationId: String = BuildConfig.APPLICATION_ID): String {
        return applicationId.removeSuffix(DEBUG_SUFFIX)
    }

    fun playStoreWebUrl(packageId: String = resolveStorePackageId()): String {
        return "https://play.google.com/store/apps/details?id=$packageId"
    }

    fun playStoreMarketUrl(packageId: String = resolveStorePackageId()): String {
        return "market://details?id=$packageId"
    }

    /**
     * Opens the Piano Piano Google Play Store listing where users can rate and review the app.
     * Targets Google Play directly first to avoid an app chooser, falling back to the browser URL
     * on devices without Google Play Store installed.
     */
    fun openStoreReviews(
        context: Context,
        applicationId: String = BuildConfig.APPLICATION_ID
    ): Boolean {
        val packageId = resolveStorePackageId(applicationId)
        val candidates = listOf(
            Intent(Intent.ACTION_VIEW, playStoreWebUrl(packageId).toUri()).apply {
                setPackage(PLAY_STORE_APP_PACKAGE)
            },
            Intent(Intent.ACTION_VIEW, playStoreMarketUrl(packageId).toUri()).apply {
                setPackage(PLAY_STORE_APP_PACKAGE)
            },
            Intent(Intent.ACTION_VIEW, playStoreWebUrl(packageId).toUri())
        )

        val needsNewTaskFlag = context !is Activity
        for (intent in candidates) {
            if (needsNewTaskFlag) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
                // Try next fallback intent.
            }
        }
        return false
    }
}
