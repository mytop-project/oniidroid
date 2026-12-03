package dev.droidtop.pluginhost

import dev.droidtop.shared.net.BoundedStreamCopy
import dev.droidtop.shared.net.BoundedStreamCopy.FailureKind
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

internal class BrowserDownloadDestinationFailure(message: String, cause: IOException? = null) : IOException(message, cause)

/** Copy the already-owned response, with no retry or network request when a body is incomplete. */
internal object BrowserBodyCopy {
    fun receive(input: InputStream, output: OutputStream, declared: Long, limit: Long, beforeRead: () -> Unit = {}, beforeWrite: (Int) -> Unit = {}, progress: (Long) -> Unit = {}): Long {
        require(declared >= -1 && limit > 0 && declared <= limit)
        return try {
            BoundedStreamCopy.copy(input, output, limit, declared, beforeRead, beforeWrite, progress)
        } catch (failure: BoundedStreamCopy.Failure) {
            throw when (failure.kind) {
                FailureKind.READ -> IOException(
                    "Droidtop could not read the download from the browser. Open the page and start it again.",
                    failure.cause,
                )
                FailureKind.WRITE -> BrowserDownloadDestinationFailure(
                    "Droidtop could not write the download. Check available space and start the download again.",
                    failure.cause as? IOException,
                )
                FailureKind.BYTE_LIMIT -> IllegalStateException("The browser download exceeds its size limit")
                FailureKind.DECLARED_LENGTH_EXCEEDED -> IllegalStateException(
                    "The browser sent more bytes than it declared. Open the page and start the download again.",
                )
                FailureKind.DECLARED_LENGTH_SHORT -> IllegalStateException(
                    "The browser download ended before all bytes arrived. Open the page and start the download again.",
                )
            }
        }
    }
}
