package dev.droidtop.app.settings

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FilterInputStream

/**
 * The red warning the different-key path shows at every step (owner, 2026-12-11: "a big warning box with scary bright
 * red letters that makes you confirm multiple times"): [warning] large, bold and red, then [details] as plain text.
 */
internal fun differentKeyWarning(warning: String, details: String): CharSequence =
    SpannableStringBuilder().apply {
        val start = length
        append(warning)
        setSpan(ForegroundColorSpan(Color.RED), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(RelativeSizeSpan(1.35f), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(StyleSpan(Typeface.BOLD), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (details.isNotEmpty()) append("\n\n").append(details)
    }

/** Private source confirmation, reached only through the provider's immutable one-shot PendingIntent. */
class MigrationApprovalActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.data?.schemeSpecificPart
        val request = id?.let(migrationApproval::find)
        if (request == null) {
            finish()
            return
        }
        val source = MigrationPeer.label(packageName)
        val destination = MigrationPeer.label(request.peer)
        val contents = if (request.credentials) {
            "Includes exportable credentials, the device sign-in and the remote desktop pairing."
        } else {
            "Excludes credentials and the remote desktop pairing."
        }
        fun finishRequest(allow: Boolean) {
            val approved = allow && runCatching {
                if (request.differentKey) {
                    check(DifferentKeyMigration.isOn(this) && MigrationPeer.isKnownPeer(this, request.peer))
                } else {
                    MigrationPeer.verify(this, request.peer)
                }
            }.isSuccess
            if (migrationApproval.decide(request.id, approved)) setResult(RESULT_OK)
            finish()
        }
        fun approve() {
            AlertDialog.Builder(this)
                .setTitle("Approve this migration transfer?")
                .setMessage("From $source (${packageName}) to $destination (${request.peer}). $contents")
                .setNegativeButton(android.R.string.cancel) { _, _ -> finishRequest(false) }
                .setOnCancelListener { finishRequest(false) }
                .setPositiveButton(android.R.string.ok) { _, _ -> finishRequest(true) }
                .show()
        }
        if (!request.differentKey) {
            approve()
            return
        }
        val theirs = runCatching { MigrationPeer.keyFingerprint(this, request.peer) }.getOrDefault("unknown")
        AlertDialog.Builder(this)
            .setTitle("$destination is signed with a different key")
            .setMessage(
                differentKeyWarning(
                    "Only send your data if you installed $destination yourself, after this app's signing key was lost.",
                    "$destination's key (SHA-256): $theirs\n\nThis app's key: ${MigrationPeer.keyFingerprint(this, packageName)}",
                ),
            )
            .setNegativeButton(android.R.string.cancel) { _, _ -> finishRequest(false) }
            .setOnCancelListener { finishRequest(false) }
            .setPositiveButton("Send anyway") { _, _ -> approve() }
            .show()
    }
}

/** A user starts the receiving side in Settings. No exported endpoint can apply a restore. */
class BackupMigrationActivity : ComponentActivity() {
    private var requestId: String? = null
    private var credentials = false
    private var differentKey = false
    private val peer by lazy { MigrationPeer.other(packageName) }
    private val approve = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val id = requestId.also { requestId = null }
        if (result.resultCode != RESULT_OK || id == null) finish() else receive(id)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestId = savedInstanceState?.getString("request")
        credentials = savedInstanceState?.getBoolean("credentials") == true
        differentKey = savedInstanceState?.getBoolean("differentKey") == true
        if (requestId != null) return
        AlertDialog.Builder(this)
            .setTitle("Import from ${MigrationPeer.label(peer)}?")
            .setMultiChoiceItems(
                arrayOf("Include exportable credentials, the device sign-in and the remote desktop pairing"),
                booleanArrayOf(credentials),
            ) { _, _, checked -> credentials = checked }
            .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .setPositiveButton(android.R.string.ok) { _, _ -> start() }
            .show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("request", requestId)
        outState.putBoolean("credentials", credentials)
        outState.putBoolean("differentKey", differentKey)
        super.onSaveInstanceState(outState)
    }

    /** The same signer takes the ordinary path; a different one, only through the red warnings and the code. */
    private fun start() {
        lifecycleScope.launch {
            val installed = withContext(Dispatchers.IO) { MigrationPeer.isKnownPeer(applicationContext, peer) }
            if (!installed) {
                showResult("${MigrationPeer.label(peer)} isn't installed on this device.")
                return@launch
            }
            val same = withContext(Dispatchers.IO) { runCatching { MigrationPeer.sharesSigner(applicationContext, peer) }.getOrDefault(false) }
            if (same) request(null) else warnDifferentKey()
        }
    }

    private fun warnDifferentKey() {
        val other = MigrationPeer.label(peer)
        AlertDialog.Builder(this)
            .setTitle("$other is signed with a different key")
            .setMessage(
                differentKeyWarning(
                    "The two apps were not signed by the same key, so Android can't prove they come from the same place.",
                    "Only continue if this app's signing key was lost and you installed both apps yourself. In $other, " +
                        "open Settings, then Allow a transfer with a different key, and turn it on to get a code." +
                        "\n\n$other's key (SHA-256): ${MigrationPeer.keyFingerprint(this, peer)}" +
                        "\n\nThis app's key: ${MigrationPeer.keyFingerprint(this, packageName)}",
                ),
            )
            .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .setPositiveButton("I understand") { _, _ -> askCode() }
            .show()
    }

    private fun askCode() {
        val field = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = "Six-digit code"
        }
        AlertDialog.Builder(this)
            .setTitle("Enter the code ${MigrationPeer.label(peer)} shows")
            .setMessage(differentKeyWarning("This brings in data from an app signed with a different key.", ""))
            .setView(field)
            .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .setPositiveButton("Import anyway") { _, _ -> request(field.text.toString().trim()) }
            .show()
    }

    @Suppress("DEPRECATION")
    private fun request(code: String?) {
        differentKey = code != null
        lifecycleScope.launch {
            val response = withContext(Dispatchers.IO) {
                runCatching {
                    val uri = if (code == null) {
                        MigrationPeer.verify(applicationContext, peer)
                        MigrationPeer.uri(peer)
                    } else {
                        MigrationPeer.verifyDifferentKey(applicationContext, peer)
                        MigrationPeer.differentKeyUri(peer)
                    }
                    contentResolver.call(uri, "request", null, Bundle().apply {
                        putBoolean("credentials", credentials)
                        if (code != null) putString("code", code)
                    })
                }.getOrNull()
            }
            val consent = response?.getParcelable<PendingIntent>("consent")
            val id = response?.getString("id")
            if (consent == null || consent.creatorPackage != peer || id == null) {
                showResult(
                    if (code == null) {
                        "Migration is unavailable. Check that the other app has the signed migration bridge."
                    } else {
                        "The other app refused the code. Check that the option is still on there and the code is right. Three wrong codes turn it off."
                    },
                )
                return@launch
            }
            requestId = id
            runCatching { approve.launch(IntentSenderRequest.Builder(consent.intentSender).build()) }
                .onFailure { showResult("Couldn’t open the migration approval.") }
        }
    }

    private fun receive(id: String) {
        lifecycleScope.launch {
            val restored = withContext(Dispatchers.IO) {
                runCatching {
                    val base: Uri = if (differentKey) {
                        MigrationPeer.verifyDifferentKey(applicationContext, peer)
                        MigrationPeer.differentKeyUri(peer)
                    } else {
                        MigrationPeer.verify(applicationContext, peer)
                        MigrationPeer.uri(peer)
                    }
                    val uri = base.buildUpon().appendPath(id).build()
                    val fd = requireNotNull(contentResolver.openFileDescriptor(uri, "r"))
                    ParcelFileDescriptor.AutoCloseInputStream(fd).use { input ->
                        DroidtopWideSettings.restoreMigration(applicationContext, object : FilterInputStream(input) {
                            override fun close() = Unit
                        }, credentials) {
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (input.read(buffer) != -1) { /* Check the reliable pipe at EOF. */ }
                            fd.checkError()
                        }
                    }
                }.getOrNull()
            }
            if (restored != null) setResult(RESULT_OK)
            showResult(
                if (restored == null) {
                    "Couldn’t import the backup. Start a new transfer and approve it again."
                } else if (restored.pluginHints.plugins.isNotEmpty() || restored.pluginHints.catalogs.isNotEmpty()) {
                    getString(dev.droidtop.runtime.R.string.plugin_restore_migration_result)
                } else {
                    "Restart the app to apply the imported library."
                },
            )
        }
    }

    private fun showResult(message: String) {
        AlertDialog.Builder(this).setMessage(message)
            .setPositiveButton(android.R.string.ok) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }
}

/**
 * The sending app's switch for the different-key transfer (Settings > Data). Two red warnings, then the code to type
 * into the other app. Opened while the option is on, it shows the time left and a way to turn it off.
 */
class DifferentKeyMigrationActivity : Activity() {
    private var credentials = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val other = MigrationPeer.other(packageName)
        val label = MigrationPeer.label(other)
        if (DifferentKeyMigration.isOn(this)) {
            val minutes = (DifferentKeyMigration.remainingMs(this) + 59_999L) / 60_000L
            AlertDialog.Builder(this)
                .setTitle("A different-key transfer is allowed")
                .setMessage(differentKeyWarning("It turns itself off in $minutes min or after one transfer.", ""))
                .setNegativeButton("Leave it on") { _, _ -> finish() }
                .setOnCancelListener { finish() }
                .setPositiveButton("Turn it off") { _, _ -> DifferentKeyMigration.turnOff(this); finish() }
                .show()
            return
        }
        if (!MigrationPeer.isKnownPeer(this, other)) {
            message("Install $label first. This option only lets $label receive a transfer from this app.")
            return
        }
        if (runCatching { MigrationPeer.sharesSigner(this, other) }.getOrDefault(false)) {
            message("$label is signed with the same key as this app, so you don't need this option. In $label, open Settings, then Import from the other installation.")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Allow a transfer with a different key?")
            .setMessage(
                differentKeyWarning(
                    "Only use this if this app's signing key was lost. It turns off the check that $label was signed by the same key as this app.",
                    "Every other check still runs. For the next ${DifferentKeyMigration.WINDOW_MS / 60_000L} minutes, $label can ask " +
                        "for your library with a code shown here, and you approve the transfer again before anything is sent.",
                ),
            )
            .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .setPositiveButton("I understand") { _, _ -> confirm(other, label) }
            .show()
    }

    private fun confirm(other: String, label: String) {
        // A dialog shows a message or a list, not both, so the warning and the box share one view.
        val pad = (20 * resources.displayMetrics.density).toInt()
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(TextView(this@DifferentKeyMigrationActivity).apply {
                setTextIsSelectable(true)
                text = differentKeyWarning(
                    "Anyone who gets the code can read your library from this app.",
                    "$label ($other), key SHA-256: ${MigrationPeer.keyFingerprint(this@DifferentKeyMigrationActivity, other)}\n\n" +
                        "This app's key: ${MigrationPeer.keyFingerprint(this@DifferentKeyMigrationActivity, packageName)}",
                )
            })
            addView(CheckBox(this@DifferentKeyMigrationActivity).apply {
                text = "Also allow saved sign-ins, the device sign-in and the remote desktop pairing"
                isChecked = credentials
                setOnCheckedChangeListener { _, checked -> credentials = checked }
            })
        }
        AlertDialog.Builder(this)
            .setTitle("Is this the $label you installed?")
            .setView(ScrollView(this).apply { addView(body) })
            .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .setPositiveButton("Turn it on") { _, _ -> showCode(label) }
            .show()
    }

    private fun showCode(label: String) {
        val code = DifferentKeyMigration.turnOn(this, credentials)
        AlertDialog.Builder(this)
            .setTitle("Code: $code")
            .setMessage(
                differentKeyWarning(
                    "In $label, open Settings, then Import from the other installation, and enter this code.",
                    "This turns itself off in ${DifferentKeyMigration.WINDOW_MS / 60_000L} min, after one transfer, or after three wrong codes.",
                ),
            )
            .setNegativeButton("Turn it off") { _, _ -> DifferentKeyMigration.turnOff(this); finish() }
            .setOnCancelListener { finish() }
            .setPositiveButton(android.R.string.ok) { _, _ -> finish() }
            .show()
    }

    private fun message(text: String) {
        AlertDialog.Builder(this).setMessage(text)
            .setPositiveButton(android.R.string.ok) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }
}
