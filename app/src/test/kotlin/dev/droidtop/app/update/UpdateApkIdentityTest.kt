package dev.droidtop.app.update

import dev.droidtop.shared.trust.Sha256
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdateApkIdentityTest {
    @get:Rule
    val files = TemporaryFolder()

    @Test
    fun staleOrAlreadyInstalledBuildCannotSubmitAnInstallerSession() = runBlocking {
        for (build in listOf(40L, 41L)) {
            val result = runCatching {
                AppSelfUpdate.submitVerifiedUpdate(build, { 41L }) { error("Unexpected installer submission") }
            }
            assertEquals("This update is no longer newer than the installed app.", result.exceptionOrNull()?.message)
        }
        assertEquals(7, AppSelfUpdate.submitVerifiedUpdate(42L, { 41L }) { 7 })
    }

    @Test
    fun cancellationDuringFinalVersionCheckPreventsInstallerSubmission() = runBlocking {
        val job = launch {
            AppSelfUpdate.submitVerifiedUpdate(42L, { cancel(); 41L }) {
                error("Unexpected installer submission")
            }
        }
        job.join()
        org.junit.Assert.assertTrue(job.isCancelled)
    }

    @Test
    fun correctDigestStillRequiresTheInstalledPackage() {
        val apk = files.newFile("fixture.apk").apply { writeText("fixture") }
        val digest = Sha256.hex(apk)

        AppSelfUpdate.verifyDownloadedApk(apk, digest, AppSelfUpdate.LEGACY_PACKAGE) { path ->
            assertEquals(apk.absolutePath, path)
            AppSelfUpdate.LEGACY_PACKAGE
        }
        for (otherPackage in listOf(AppSelfUpdate.NEW_PACKAGE, null)) {
            val error = assertThrows(IllegalArgumentException::class.java) {
                AppSelfUpdate.verifyDownloadedApk(apk, digest, AppSelfUpdate.LEGACY_PACKAGE) { otherPackage }
            }
            assertEquals("This update is for a different Android app. Choose a build for the app you have installed.", error.message)
        }
    }

    @Test
    fun digestFailurePrecedesPackageInspection() {
        val apk = files.newFile("fixture.apk").apply { writeText("fixture") }
        val error = assertThrows(IllegalArgumentException::class.java) {
            AppSelfUpdate.verifyDownloadedApk(apk, "0".repeat(64), AppSelfUpdate.NEW_PACKAGE) {
                error("An unverified file must not be inspected")
            }
        }
        assertEquals("the downloaded APK does not match the published digest", error.message)
    }
}
