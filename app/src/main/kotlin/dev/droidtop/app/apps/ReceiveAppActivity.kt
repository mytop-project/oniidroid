package dev.droidtop.app.apps

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.droidtop.net.peer.Computers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * An app a paired computer offers this device (mytop-project/tracker#1012, convergence step C2), opened from its
 * notification: what it is and where from, then Install (Android's own installer asks again) or Decline.
 */
class ReceiveAppActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_COMPUTER = "dev.droidtop.app.extra.OFFER_COMPUTER"
        const val EXTRA_OFFER = "dev.droidtop.app.extra.OFFER"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val computer = Computers.devices(this).firstOrNull { it.id == intent.getStringExtra(EXTRA_COMPUTER) }
        val json = runCatching { JSONObject(intent.getStringExtra(EXTRA_OFFER).orEmpty()) }.getOrNull()
        val offer = if (computer != null && json != null) AppTransfer.Offer(computer, json) else null
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) { ReceiveScreen(offer, onClose = ::finish) }
            }
        }
    }
}

@Composable
private fun ReceiveScreen(offer: AppTransfer.Offer?, onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (offer == null) {
            Text("This offer is no longer here: the device that made it is not paired, or the offer was not readable.")
            Button(onClick = onClose) { Text("Close") }
            return@Column
        }
        Text("${offer.computer.name} wants to send you ${offer.label}", style = MaterialTheme.typography.headlineSmall)
        Text(listOfNotNull(offer.versionName?.let { "Version $it" }, AppTransfer.size(offer.bytes)).joinToString(", "))
        Text(offer.packageName + (offer.signer?.let { ", signed by ${it.take(16)}…" } ?: ""), style = MaterialTheme.typography.bodySmall)
        if (offer.withData) {
            Text("It was sent with its data, but only the app will be installed: Android needs root to restore another app's data.", style = MaterialTheme.typography.bodySmall)
        }
        Text("Android will ask you once more before it installs.", style = MaterialTheme.typography.bodySmall)
        val r = result
        val w = working
        when {
            r != null -> {
                Text(r)
                Button(onClick = onClose) { Text("Done") }
            }
            w != null -> {
                Text(w)
                val p = progress
                if (p != null && p.second > 0) {
                    LinearProgressIndicator(progress = { p.first.toFloat() / p.second }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    working = "Declining…"
                    scope.launch {
                        withContext(Dispatchers.IO) { AppTransfer.decline(context, offer) }
                        result = "Declined ${offer.label}."
                    }
                }) { Text("Decline") }
                Button(onClick = {
                    working = "Fetching ${offer.label} from ${offer.computer.name}…"
                    val progressFile = File(context.cacheDir, "app-receive-progress-${System.nanoTime()}")
                    scope.launch {
                        val watch = launch {
                            while (true) {
                                progress = runCatching { JSONObject(progressFile.readText()).let { it.getLong("done") to it.getLong("total") } }.getOrNull()
                                delay(500)
                            }
                        }
                        val done = withContext(Dispatchers.IO) { AppTransfer.install(context, offer, progressFile) }
                        watch.cancel()
                        progressFile.delete()
                        result = done.line
                    }
                }) { Text("Install") }
            }
        }
    }
}
