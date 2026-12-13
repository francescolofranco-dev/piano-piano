package dev.lofrancolabs.pianopiano.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayStoreLauncherTest {

    @Test
    fun stripsDebugSuffixFromStorePackageId() {
        assertEquals(
            "dev.lofrancolabs.pianopiano",
            PlayStoreLauncher.resolveStorePackageId("dev.lofrancolabs.pianopiano")
        )
        assertEquals(
            "dev.lofrancolabs.pianopiano",
            PlayStoreLauncher.resolveStorePackageId("dev.lofrancolabs.pianopiano.debug")
        )
    }

    @Test
    fun buildsExpectedGooglePlayWebAndMarketUrls() {
        val pkg = PlayStoreLauncher.resolveStorePackageId("dev.lofrancolabs.pianopiano.debug")
        assertEquals(
            "https://play.google.com/store/apps/details?id=dev.lofrancolabs.pianopiano",
            PlayStoreLauncher.playStoreWebUrl(pkg)
        )
        assertEquals(
            "market://details?id=dev.lofrancolabs.pianopiano",
            PlayStoreLauncher.playStoreMarketUrl(pkg)
        )
    }
}
