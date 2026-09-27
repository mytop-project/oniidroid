package dev.droidtop.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.util.Log
import androidx.core.content.FileProvider
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.svg.SvgDecoder
import com.android.launcher3.LauncherApplication
import dev.droidtop.library.Mode
import dev.droidtop.library.Modes
import dev.droidtop.library.ScanLog
import dev.droidtop.library.consoles.PlatformDatabaseSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Real fix for a real, confirmed-on-device bug: theme decorative art
 * (DEcaffe's own carousel outline/fade images, `carborout.svg`/
 * `carborin.svg`) rendered as broken/garbled shapes instead of the real
 * artwork. `coil-svg` was already a dependency (`shell-gamepad/build.
 * gradle.kts`, added specifically for this), but Coil3 doesn't
 * auto-discover decoder artifacts the way Coil2 did with its
 * ContentProvider-based `ImageLoaderFactory` — a decoder has to be
 * explicitly added to a real [ImageLoader]'s component registry, which
 * nothing in the app ever did. Every `AsyncImage` call anywhere in the
 * app uses Coil3's default [SingletonImageLoader] unless one is supplied
 * explicitly, so this is the one real place to fix it app-wide rather
 * than threading an `imageLoader` param through every themed image call
 * site.
 *
 * Extends [LauncherApplication] (`shell-default`'s own forked-in Murine
 * Launcher `Application` subclass, declared as `android:name` in that
 * module's own manifest) rather than plain `android.app.Application` --
 * it does real, load-bearing init (Bugsink crash reporting, backup
 * restore, night-mode sync, first-run onboarding gate) that must keep
 * running when `shell-default`'s Standard shell is active. The manifest
 * merger needs `android:name` added to `:app`'s own `tools:replace` list
 * (see AndroidManifest.xml) so this subclass wins over the plain
 * `LauncherApplication` declaration merged in from that module.
 */
// Also the app's Hilt application: the vendored gamenative tree's
// activities are @AndroidEntryPoint and need the object graph rooted
// here. Hilt's bytecode transform works over any base class, so
// extending LauncherApplication is not a conflict. gamenative's own
// PluviaApp process bootstrap is reached through the fork's single
// static init path (PluviaApp.bootstrap) from ModeStartup, instead of
// inheriting an onCreate written for a different app's lifecycle.
@dagger.hilt.android.HiltAndroidApp
class DroidtopApplication : LauncherApplication(), SingletonImageLoader.Factory {

    private var defaultUncaughtExceptionHandler: Thread.UncaughtExceptionHandler? = null

    override fun onCreate() {
        super.onCreate()
        installCrashHandler()
        // The scan log goes to logcat AND to a file droidtop owns, and
        // says which build is writing it -- shared core, every mode, so
        // a scan is diagnosable from a rig whatever the device's logcat
        // buffer did with the lines (see ScanLog).
        ScanLog.install(this)
        // Everything mode-specific this process starts, and nothing else:
        // the mode snapshot was already taken by
        // SettingsCatalogInitProvider (a ContentProvider's onCreate runs
        // before this), and ModeStartup turns it into what actually runs.
        // The vendored gamenative backbone used to be bootstrapped here
        // unconditionally, in every mode; it now starts only for the two
        // modes that use it. See ModeStartup.
        ModeStartup.install(this)
        // Shared core too: a games folder added in onboarding or Settings
        // is walked at once, not when Gaming first opens (SPEC 2c).
        LibraryCore.followGamesRoots(this)
    }

    private fun installCrashHandler() {
        defaultUncaughtExceptionHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            writeCrashNote(throwable)
            scheduleRestart()
            defaultUncaughtExceptionHandler?.uncaughtException(thread, throwable)
        }
    }

    private fun writeCrashNote(throwable: Throwable) {
        val crashDir = getExternalFilesDir(null)?.let { File(it, "logs") } ?: filesDir
        crashDir.mkdirs()
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val crashFile = File(crashDir, "crash-$timestamp.txt")
        val versionName = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (e: PackageManager.NameNotFoundException) {
            "unknown"
        }
        val mode = when {
            Modes.isEnabled(Mode.GAMING) -> "GAMING"
            Modes.isEnabled(Mode.DESKTOP) -> "DESKTOP"
            else -> "LAUNCHER"
        }
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val stackTrace = sw.toString()
        val scanLogLines = readLastScanLogLines(100)
        crashFile.writeText(buildString {
            append("Build: $versionName\n")
            append("Timestamp: $timestamp\n")
            append("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n")
            append("Device: ${Build.MANUFACTURER} ${Build.MODEL}\n")
            append("Mode: $mode\n")
            append("Exception: ${throwable.javaClass.name}: ${throwable.message}\n")
            append("Stack trace:\n$stackTrace\n")
            append("Last 100 lines of scan.log:\n")
            append(scanLogLines.joinToString("\n") { it })
        })
        pruneOldCrashNotes(crashDir)
    }

    private fun readLastScanLogLines(maxLines: Int): List<String> {
        val scanLogFile = getExternalFilesDir(null)?.let { File(it, "logs/scan.log") }
        return if (scanLogFile?.exists() == true) {
            scanLogFile.readLines().takeLast(maxLines)
        } else {
            emptyList()
        }
    }

    private fun pruneOldCrashNotes(crashDir: File) {
        val crashFiles = crashDir.listFiles { _, name -> name.startsWith("crash-") && name.endsWith(".txt") }
                ?.sortedByDescending { it.lastModified() }
                ?.drop(10)
        crashFiles?.forEach { it.delete() }
    }

    private fun scheduleRestart() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            putExtra("droidtop.restartAfterCrash", true)
        }
        val pendingIntent = android.app.PendingIntent.getActivity(
            this, 0, intent,
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )
        val alarmManager = getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager
        alarmManager.setExactAndAllowWhileIdle(
            android.app.AlarmManager.RTC_WAKEUP,
            System.currentTimeMillis() + 500,
            pendingIntent
        )
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        return ImageLoader.Builder(context)
            .components { add(SvgDecoder.Factory()) }
            .build()
    }
}

/**
 * Share diagnostics (SPEC 10c): zips the logs folder, settings export,
 * platform-database snapshot ids, installed theme names and enginehost version,
 * and opens the system share sheet with the archive.
 */
fun shareDiagnostics(context: Context) {
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)
    scope.launch {
        val zipFile = createDiagnosticsZip(context)
        if (zipFile != null) {
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                zipFile
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(Intent.EXTRA_SUBJECT, "droidtop diagnostics")
                putExtra(Intent.EXTRA_TEXT, "droidtop diagnostics archive from ${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())}")
            }
            val chooser = Intent.createChooser(shareIntent, "Share diagnostics via")
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        }
    }
}

private fun createDiagnosticsZip(context: Context): File? {
    val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    val zipFile = File(context.cacheDir, "droidtop-diagnostics-$timestamp.zip")
    val zipOut = java.util.zip.ZipOutputStream(zipFile.outputStream())
    try {
        // 1. Logs folder
        val logsDir = context.getExternalFilesDir(null)?.let { File(it, "logs") }
        if (logsDir?.exists() == true) {
            logsDir.walkTopDown().forEach { file ->
                if (file.isFile) {
                    val relativePath = "logs/${logsDir.toPath().relativize(file.toPath())}"
                    zipOut.putNextEntry(java.util.zip.ZipEntry(relativePath))
                    file.inputStream().copyTo(zipOut)
                    zipOut.closeEntry()
                }
            }
        }
        // 2. Settings export (without credentials)
        val settingsJson = exportSettings(context)
        zipOut.putNextEntry(java.util.zip.ZipEntry("settings.json"))
        zipOut.write(settingsJson.toByteArray())
        zipOut.closeEntry()
        // 3. Platform database snapshot ids
        val platformSnapshot = dev.droidtop.library.consoles.PlatformDatabaseSnapshot.shortCommit(context) ?: "unknown"
        zipOut.putNextEntry(java.util.zip.ZipEntry("platform-db-snapshot.txt"))
        zipOut.write(platformSnapshot.toByteArray())
        zipOut.closeEntry()
        // 4. Installed theme names
        val themeNames = getInstalledThemeNames(context)
        zipOut.putNextEntry(java.util.zip.ZipEntry("themes.txt"))
        zipOut.write(themeNames.joinToString("\n").toByteArray())
        zipOut.closeEntry()
        // 5. Enginehost version
        val enginehostVersion = getEnginehostVersion(context)
        zipOut.putNextEntry(java.util.zip.ZipEntry("enginehost-version.txt"))
        zipOut.write(enginehostVersion.toByteArray())
        zipOut.closeEntry()
        zipOut.finish()
        return zipFile
    } catch (e: Exception) {
        android.util.Log.e("droidtop.shareDiagnostics", "Failed to create diagnostics zip", e)
        zipFile.delete()
        return null
    }
}

private fun exportSettings(context: Context): String {
    val prefs = context.getSharedPreferences(dev.droidtop.library.settings.LAUNCHER_PREFS_FILE_NAME, Context.MODE_PRIVATE)
    val map = prefs.all
    val filtered = map.entries.filter { !it.key.startsWith("droidtop_credential_") && !it.key.contains("secret") && !it.key.contains("token") && !it.key.contains("password") }
    return kotlinx.serialization.json.Json.encodeToString(
        kotlinx.serialization.json.JsonObject(filtered.associate { it.key to kotlinx.serialization.json.JsonPrimitive(it.value.toString()) })
    )
}

private fun getInstalledThemeNames(context: Context): List<String> {
    val themesDir = context.getExternalFilesDir(null)?.let { File(it, "themes") }
    return themesDir?.listFiles()?.filter { it.isDirectory }?.map { it.name } ?: emptyList()
}

private fun getEnginehostVersion(context: Context): String {
    return try {
        context.packageManager.getPackageInfo("dev.droidtop.enginehost", 0).versionName
    } catch (e: PackageManager.NameNotFoundException) {
        "not installed"
    }
}
