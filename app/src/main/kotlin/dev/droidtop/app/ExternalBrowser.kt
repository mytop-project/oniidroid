package dev.droidtop.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri

/** Hand off to the person's browser, not this app's generic HTTPS link handler. */
internal object ExternalBrowser {
    fun open(context: Context, address: String): Boolean {
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(address))
            .addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org/")).addCategory(Intent.CATEGORY_BROWSABLE)
        val default = context.packageManager.resolveActivity(probe, 0)?.activityInfo
        if (default != null && default.packageName != context.packageName && default.packageName != "android") {
            if (runCatching { context.startActivity(Intent(view).setComponent(ComponentName(default.packageName, default.name))) }.isSuccess) {
                return true
            }
        }
        val chooser = Intent.createChooser(view, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        chooser.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, LinkActivity::class.java)))
        return runCatching { context.startActivity(chooser) }.isSuccess
    }
}
