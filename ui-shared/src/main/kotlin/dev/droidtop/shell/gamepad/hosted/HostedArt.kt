package dev.droidtop.shell.gamepad.hosted

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.droidtop.shell.gamepad.Corners
import dev.droidtop.shell.gamepad.MenuTokens

/** A square of artwork for a row's leading mark: a blank plate until the picture arrives, loaded by the image loader, never here. */
@Composable
fun HostedArt(uri: String?, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    Box(modifier.size(size).clip(Corners.Crisp).background(MenuTokens.CardInset)) {
        if (uri != null) {
            AsyncImage(
                model = uri,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
