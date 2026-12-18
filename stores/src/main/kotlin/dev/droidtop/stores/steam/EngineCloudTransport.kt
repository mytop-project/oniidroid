package dev.droidtop.stores.steam

import android.content.Context
import dev.droidtop.pluginhost.DownloadJobs
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Steam Cloud's files over the download engine (docs/SPEC.md 12a "One download engine"), in both directions: a file
 * Steam hands out is fetched into the downloads area and an upload block is a PUT by the engine. Neither is a job of
 * its own in Downloads: a save sync is one action of the person's.
 */
internal class EngineCloudTransport(private val context: Context) : CloudTransport {
    override suspend fun get(url: String, headers: Map<String, String>): File =
        DownloadJobs.fetchForJob(context, url, nextName("steam-cloud"), headers, tellJob = false)

    override suspend fun put(url: String, headers: Map<String, String>, bytes: ByteArray) {
        DownloadJobs.uploadForJob(context, url, nextName("steam-cloud-put"), bytes, headers)
    }

    private companion object {
        val counter = AtomicLong()

        /** A bare file name no other transfer of this run shares. */
        fun nextName(prefix: String) = "$prefix-${System.currentTimeMillis()}-${counter.incrementAndGet()}"
    }
}
