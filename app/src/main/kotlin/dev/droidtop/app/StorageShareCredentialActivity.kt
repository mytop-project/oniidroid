package dev.droidtop.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.autofill.AutofillManager
import android.widget.EditText
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import dev.droidtop.app.ui.DroidtopTheme
import dev.droidtop.library.storage.StorageShare
import dev.droidtop.library.storage.StorageShares
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The user selects a password for one already verified destination, never for an editable network address. */
class StorageShareCredentialActivity : AppCompatActivity() {
    private var expected by mutableStateOf<StorageShare?>(null)
    private var message by mutableStateOf("")
    private var busy by mutableStateOf(false)
    private var field: EditText? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        message = getString(R.string.share_credential_checking)
        val id = intent.getStringExtra(EXTRA_SHARE).orEmpty()
        lifecycleScope.launch {
            val share = withContext(Dispatchers.IO) { StorageShares.get(applicationContext, id) }
            if (share?.canUsePasswordManager() == true) {
                expected = share
                message = getString(R.string.share_credential_select_entry)
            } else message = getString(R.string.share_credential_verify_first)
        }
        setContent {
            DroidtopTheme(gamingThemed = dev.droidtop.app.ui.rememberGamingThemed()) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.share_credential_title), style = MaterialTheme.typography.headlineSmall)
                    val share = expected
                    if (share != null) {
                        Text(share.name, style = MaterialTheme.typography.titleMedium)
                        Text("${share.kind.uppercase()} · ${share.url}${if (share.port > 0) ":${share.port}" else ""}")
                        Text(if (share.domain.isBlank()) share.user else share.domain + "\\" + share.user)
                        Text(message)
                        AndroidView(
                            modifier = Modifier.fillMaxWidth(),
                            factory = { context ->
                                EditText(context).apply {
                                    hint = getString(R.string.share_credential_password)
                                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                                    setSingleLine(true)
                                    isSaveEnabled = false
                                    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                                    field = this
                                }
                            },
                        )
                        Button(enabled = !busy, onClick = { requestPassword(share) }) { Text(stringResource(R.string.share_credential_manager)) }
                        Button(enabled = !busy, onClick = { savePassword(share) }) { Text(stringResource(R.string.share_credential_use_password)) }
                    } else Text(message)
                    TextButton(onClick = { finish() }) { Text(stringResource(R.string.share_credential_cancel)) }
                }
            }
        }
    }

    private fun requestPassword(share: StorageShare) {
        busy = true
        lifecycleScope.launch {
            val allowed = withContext(Dispatchers.IO) { StorageShares.canUsePasswordManager(applicationContext, share) }
            busy = false
            val view = field ?: return@launch
            val manager = getSystemService(AutofillManager::class.java)
            if (!allowed) {
                view.text.clear()
                message = getString(R.string.share_credential_changed)
            } else if (manager?.isEnabled != true) {
                message = getString(R.string.share_credential_enable_manager)
            } else {
                // User initiated the request. No claimed web origin or automatic lookup for another destination.
                view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
                view.setAutofillHints(View.AUTOFILL_HINT_PASSWORD)
                view.requestFocus()
                manager.requestAutofill(view)
            }
        }
    }

    private fun savePassword(share: StorageShare) {
        val view = field ?: return
        val password = view.text.toString()
        if (password.isEmpty()) {
            message = getString(R.string.share_credential_enter_password)
            return
        }
        getSystemService(AutofillManager::class.java)?.cancel()
        view.text.clear()
        view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        busy = true
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) { StorageShares.setPasswordFromManager(applicationContext, share, password) }
            busy = false
            if (saved) finish() else message = getString(R.string.share_credential_not_saved)
        }
    }

    override fun finish() {
        getSystemService(AutofillManager::class.java)?.cancel()
        field?.text?.clear()
        super.finish()
    }

    override fun onDestroy() {
        getSystemService(AutofillManager::class.java)?.cancel()
        field?.text?.clear()
        field = null
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_SHARE = "share"
        fun intent(context: Context, id: String): Intent = Intent(context, StorageShareCredentialActivity::class.java)
            .putExtra(EXTRA_SHARE, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
