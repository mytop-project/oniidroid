package dev.droidtop.pluginhost

import android.os.IBinder
import android.os.ParcelFileDescriptor

internal const val BODY_RESERVATION_CAPABILITY = "web.download.reserve.v1"

/** Response ownership independent of any embedded view or Android 30 surface type. */
internal interface BrowserBodyTransport {
    val binder: IBinder
    val runtime: IBinder
    val supportsReservation: Boolean get() = false
    fun reserve(token: String, offerId: String): Long = 0L
    fun download(token: String, offerId: String): ParcelFileDescriptor?
    fun cancel(token: String, offerId: String)
    fun acknowledge(token: String, offerId: String, accepted: Boolean)
}

internal class DownloadBodyTransport(
    private val provider: IWebDownloadProvider,
    override val runtime: IBinder,
    override val supportsReservation: Boolean,
) : BrowserBodyTransport {
    override fun reserve(token: String, offerId: String) = provider.reserveDownload(token, offerId)
    override val binder: IBinder get() = provider.asBinder()
    override fun download(token: String, offerId: String) = provider.download(token, offerId)
    override fun cancel(token: String, offerId: String) = provider.cancelDownload(token, offerId)
    override fun acknowledge(token: String, offerId: String, accepted: Boolean) = provider.offerResult(token, offerId, accepted)
}
