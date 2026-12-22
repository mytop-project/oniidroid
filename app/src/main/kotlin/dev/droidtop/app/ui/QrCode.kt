package dev.droidtop.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import com.google.zxing.BarcodeFormat
import dev.droidtop.app.R
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [content] as a QR code [size] across, made on the device (no network):
 * dark modules on white with a quiet border whatever the theme, because a
 * phone's scanner reads that and may not read the inverse. One module per
 * pixel, scaled up without smoothing. Used by Steam's sign-in and the
 * scraper key setup.
 */
@Composable
fun QrCode(content: String, size: Dp, modifier: Modifier = Modifier) {
    var bitmap by remember(content) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(content) { mutableStateOf(false) }
    LaunchedEffect(content) {
        val generated = withContext(Dispatchers.Default) { qrBitmap(content) }
        bitmap = generated
        failed = generated == null
    }
    Box(
        modifier = modifier.size(size).background(Color.White),
        contentAlignment = Alignment.Center,
    ) {
        val current = bitmap
        if (failed) {
            Text(stringResource(R.string.qr_code_unavailable), color = Color.Black)
        } else if (current == null) {
            CircularProgressIndicator()
        } else {
            val painter = remember(current) { BitmapPainter(current.asImageBitmap(), filterQuality = FilterQuality.None) }
            Image(painter = painter, contentDescription = stringResource(R.string.qr_code_description), contentScale = ContentScale.Fit, modifier = Modifier.size(size))
        }
    }
}

/**
 * [content] as a QR image for a screen that draws a plain [androidx.compose.ui.graphics.ImageBitmap] (the shared
 * Devices invitation, docs/SPEC.md 7o): [scale] pixels per module, so smoothing when it is drawn larger cannot blur the
 * modules. Null when it cannot be encoded. Not on the main thread.
 */
internal fun qrImage(content: String, scale: Int = 8): androidx.compose.ui.graphics.ImageBitmap? {
    val small = qrBitmap(content) ?: return null
    return runCatching {
        Bitmap.createScaledBitmap(small, small.width * scale, small.height * scale, false).asImageBitmap()
    }.getOrNull()
}

private fun qrBitmap(content: String): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 0, 0)
    val pixels = IntArray(matrix.width * matrix.height) { index ->
        if (matrix.get(index % matrix.width, index / matrix.width)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
}.getOrNull()
