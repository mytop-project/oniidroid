package dev.droidtop.library

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.droidtop.net.DownloadPolicy
import dev.droidtop.net.NetworkClass

/**
 * The one way droidtop hands somebody to Enginehost's installer: the PC runner's Install Enginehost and
 * Settings > Enginehost both come here (docs/SPEC.md, "Install sources"). It opens the official release page
 * from a verified [EnginehostInstallSource] and nothing else: no store guess, no download, no silent side-load.
 * Android's own installer asks the person once they pick the APK on that page.
 *
 * The checks run in the order a person would want them answered: an app that is already there needs no page, a
 * database with no confirmed source has nothing safe to open, an offline device would open a browser error, and a
 * device with no browser gets told so instead of a crash.
 */
object EnginehostInstallHandoff {
    enum class Outcome(val line: String) {
        OPENED("Opened Enginehost's official release page"),
        ALREADY_INSTALLED("Enginehost is already installed"),
        NO_SOURCE("No confirmed Enginehost download source. Refresh the platforms database."),
        OFFLINE("You're offline. Connect to the internet to download Enginehost."),
        NO_HANDLER("No browser on this device could open the Enginehost release page."),
        ;

        /** Null when the page opened, else the line that says why it did not: the PC runner's failure contract. */
        val failure: String? get() = line.takeUnless { this == OPENED }
    }

    fun open(context: Context, source: EnginehostInstallSource?): Outcome {
        if (EngineHost.isInstalled(context)) return Outcome.ALREADY_INSTALLED
        if (source == null) return Outcome.NO_SOURCE
        if (DownloadPolicy.networkNow(context) == NetworkClass.OFFLINE) return Outcome.OFFLINE
        return try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(source.releasesPage)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            Outcome.OPENED
        } catch (_: ActivityNotFoundException) {
            Outcome.NO_HANDLER
        } catch (_: SecurityException) {
            Outcome.NO_HANDLER
        }
    }
}
