package dev.droidtop.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateInterruptedDownloadTest {
    @Test
    fun retryKeepsBothFilesForTheSelectedDownloadAndSupersedesTheInterruptedBuild() {
        val installed = 41L
        val interrupted = 42L
        val selected = 43L
        val installedApk = UpdateDownload.fileName(installed)
        val previous = partialFiles(interrupted)
        val current = partialFiles(selected)
        val unrelated = listOf("game.zip.part", "game.zip.part.meta")
        val files = listOf(installedApk) + previous + current + unrelated

        // A failed release check leaves newer interrupted progress available for a later retry.
        assertEquals(listOf(installedApk), UpdateFiles.stale(files, installed, target = null))
        assertEquals(listOf(installedApk), UpdateFiles.stale(files, installed, target = interrupted))
        assertEquals(listOf(installedApk) + previous, UpdateFiles.stale(files, installed, target = selected))
    }

    @Test
    fun onlyTheSameReleaseCanJoinAnInterruptedJobForTheBuild() {
        val info = AppSelfUpdate.Info(
            42L, "v42", "release.apk", "A".repeat(64), AppSelfUpdate.Channel.STABLE, false, "fixture:stable",
        )
        val job = mapOf(
            "name" to UpdateDownload.fileName(42L),
            "post" to UpdateDownload.POST,
            "updateBuild" to "42",
            "url" to "fixture:stable",
            "sha256" to "a".repeat(64),
        )

        assertTrue(UpdateDownload.matchesRelease(job, info))
        assertFalse(UpdateDownload.matchesRelease(job, info.copy(apkUrl = "fixture:testing")))
        assertFalse(UpdateDownload.matchesRelease(job, info.copy(apkSha256 = "B".repeat(64))))
        assertFalse(UpdateDownload.matchesRelease(job - "post", info))
        assertFalse(UpdateDownload.matchesRelease(job - "updateBuild", info))
    }

    private fun partialFiles(build: Long): List<String> {
        val apk = UpdateDownload.fileName(build)
        return listOf("$apk.part", "$apk.part.meta")
    }
}
