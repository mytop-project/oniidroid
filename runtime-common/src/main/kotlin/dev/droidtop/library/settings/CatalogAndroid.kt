package dev.droidtop.library.settings

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * The Android half of the shared settings model (mytop-ui's SettingsCatalog.kt, tracker #1002, Design A, step A2).
 * On Android a catalog's [CatalogContext] is the [Context] itself; the model's other platform parts are here: the
 * intents of the two pick rows, the picked [CatalogUri] as a [Uri], and the file catalogs store their values in.
 */
typealias CatalogContext = Context

/** The picked folder or document as the Android [Uri] it was made from ([CatalogUri] carries its text). */
fun CatalogUri.toUri(): Uri = Uri.parse(value)

/** The system picker for a [DocumentPickItem]: create a document when it names one, else open one. */
fun DocumentPickItem.pickerIntent(): Intent =
    Intent(if (createName != null) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = mimeType
        createName?.let { putExtra(Intent.EXTRA_TITLE, it) }
        startIn?.let {
            putExtra(
                android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$it"),
            )
        }
    }

/** Opens the unified SettingsActivity at this row's fragment (Android's own settings surface). */
fun SubScreenItem.launchIntent(context: Context): Intent = Intent(Intent.ACTION_MAIN).apply {
    component = ComponentName(context.packageName, "com.android.launcher3.settings.SettingsActivity")
    putExtra(":settings:fragment", fragmentClassName)
    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

/** Shared helpers for catalogs storing into the launcher prefs file. */
object CatalogPrefs {
    const val PREFS_NAME = LAUNCHER_PREFS_FILE_NAME

    fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}

/** One diagnostic line from catalog code; mytop-ui declares it `expect` for the programs that compile all of it. */
fun catalogLog(tag: String, line: String) {
    // runCatching: a JVM unit test has no android.util.Log.
    runCatching { android.util.Log.i(tag, line) }
}

/** Where a catalog's blocking reads run; mytop-ui declares it `expect` for the programs that compile all of it. */
val catalogIoDispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.IO
