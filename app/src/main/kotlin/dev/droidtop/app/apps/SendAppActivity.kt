package dev.droidtop.app.apps

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import dev.droidtop.net.peer.Computer
import dev.droidtop.net.peer.Computers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import dev.droidtop.app.R
import dev.droidtop.lib.ui.format.ValueFormat
import androidx.compose.ui.res.stringResource

/**
 * "Send an app to a device" (mytop-project/tracker#1012, convergence step C2): pick an app installed here and a
 * paired computer, and send it. Nothing installs there until someone accepts it on that computer. Only the app goes:
 * its data stays here, because Android lets no app read another app's data without root.
 *
 * Reached from OniiDroid's app shortcut "Send an app" (a long press on its icon); [EXTRA_PACKAGE] preselects an app.
 */
class SendAppActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_PACKAGE = "dev.droidtop.app.extra.SEND_PACKAGE"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val preselected = intent.getStringExtra(EXTRA_PACKAGE)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) { SendScreen(preselected, onClose = ::finish) }
            }
        }
    }
}

private sealed interface Step {
    data object Choose : Step
    data class Sending(val label: String, val to: String) : Step
    data class Done(val line: String) : Step
}

@Composable
private fun SendScreen(preselected: String?, onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<AppTransfer.Installed>?>(null) }
    val computers = remember { Computers.list(context) }
    var chosenApp by remember { mutableStateOf(preselected) }
    var chosenComputer by remember { mutableStateOf(computers.firstOrNull()?.id) }
    var step by remember { mutableStateOf<Step>(Step.Choose) }
    var progress by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var cancelFile by remember { mutableStateOf<File?>(null) }
    LaunchedEffect(Unit) { apps = withContext(Dispatchers.IO) { AppTransfer.installedApps(context) } }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.apps_send_title), style = MaterialTheme.typography.headlineSmall)
        when (val s = step) {
            is Step.Choose -> {
                if (computers.isEmpty()) {
                    Text(stringResource(R.string.apps_send_pair_first))
                    OutlinedButton(onClick = onClose) { Text(stringResource(R.string.apps_close)) }
                    return@Column
                }
                Text(stringResource(R.string.apps_to), style = MaterialTheme.typography.titleSmall)
                computers.forEach { c: Computer ->
                    Row(Modifier.fillMaxWidth().clickable { chosenComputer = c.id }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = chosenComputer == c.id, onClick = { chosenComputer = c.id })
                        Text(c.name)
                    }
                }
                Text(stringResource(R.string.apps_send_data_note), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.apps_app), style = MaterialTheme.typography.titleSmall)
                val list = apps
                if (list == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    LazyColumn(Modifier.weight(1f)) {
                        items(list, key = { it.packageName }) { app ->
                            Row(
                                Modifier.fillMaxWidth().clickable { chosenApp = app.packageName }.padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                RadioButton(selected = chosenApp == app.packageName, onClick = { chosenApp = app.packageName })
                                app.icon?.let { Image(it.toBitmap(96, 96).asImageBitmap(), contentDescription = null, modifier = Modifier.size(40.dp)) }
                                Column(Modifier.weight(1f)) {
                                    Text(app.label)
                                    Text("${app.versionName ?: ""}  ${ValueFormat.size(app.bytes)}", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onClose) { Text(stringResource(R.string.apps_cancel)) }
                    val app = apps?.firstOrNull { it.packageName == chosenApp }
                    val computer = computers.firstOrNull { it.id == chosenComputer }
                    Button(enabled = app != null && computer != null, onClick = {
                        if (app == null || computer == null) return@Button
                        val cancel = File(context.cacheDir, "app-send-cancel-${System.nanoTime()}")
                        val progressFile = File(context.cacheDir, "app-send-progress-${System.nanoTime()}")
                        cancelFile = cancel
                        step = Step.Sending(app.label, computer.name)
                        scope.launch {
                            val watch = launch {
                                while (true) {
                                    progress = runCatching { org.json.JSONObject(progressFile.readText()).let { it.getLong("done") to it.getLong("total") } }.getOrNull()
                                    delay(500)
                                }
                            }
                            val result = withContext(Dispatchers.IO) { AppTransfer.send(context, computer, app.packageName, cancel, progressFile) }
                            watch.cancel()
                            cancel.delete()
                            progressFile.delete()
                            step = Step.Done(result.line)
                        }
                    }) { Text(stringResource(R.string.apps_send)) }
                }
            }
            is Step.Sending -> {
                val p = progress
                if (p == null) {
                    Text(stringResource(R.string.apps_waiting, s.to, s.label))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    Text(stringResource(R.string.apps_sending, s.label, s.to))
                    LinearProgressIndicator(progress = { if (p.second > 0) p.first.toFloat() / p.second else 0f }, modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.apps_progress, ValueFormat.size(p.first), ValueFormat.size(p.second)), style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { cancelFile?.createNewFile() }) { Text(stringResource(R.string.apps_withdraw)) }
            }
            is Step.Done -> {
                Text(s.line)
                Button(onClick = onClose) { Text(stringResource(R.string.apps_done)) }
            }
        }
    }
}
