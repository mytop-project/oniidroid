package dev.droidtop.app.update

import dev.droidtop.shared.trust.Sha256
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdateApkIdentityTest {
    @get:Rule
    val files = TemporaryFolder()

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
