package dev.droidtop.library

import android.content.Context
import android.content.pm.LauncherApps
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow

/** Same Android profile as NativeAppProvider: events never widen its package visibility. */
fun nativeAppChanges(context: Context): Flow<Unit> {
    val app = context.applicationContext
    val launcherApps = app.getSystemService(LauncherApps::class.java)
    return nativeAppChanges(
        user = Process.myUserHandle(),
        register = { callback -> launcherApps.registerCallback(callback, Handler(Looper.getMainLooper())) },
        unregister = launcherApps::unregisterCallback,
    )
}

/** Register before the first read, then read again after any in-flight change. No polling. */
internal fun nativeAppChanges(
    user: UserHandle,
    register: (LauncherApps.Callback) -> Unit,
    unregister: (LauncherApps.Callback) -> Unit,
): Flow<Unit> = callbackFlow {
    val callback = object : LauncherApps.Callback() {
        private fun changed(changedUser: UserHandle) {
            if (changedUser == user) trySend(Unit)
        }
        override fun onPackageAdded(packageName: String, user: UserHandle) = changed(user)
        override fun onPackageRemoved(packageName: String, user: UserHandle) = changed(user)
        override fun onPackageChanged(packageName: String, user: UserHandle) = changed(user)
        override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = changed(user)
        override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) {
            // During an update the existing package is not a genuine uninstall.
            if (!replacing) changed(user)
        }
        override fun onPackagesSuspended(packageNames: Array<out String>, user: UserHandle) = changed(user)
        override fun onPackagesUnsuspended(packageNames: Array<out String>, user: UserHandle) = changed(user)
    }
    try {
        register(callback)
    } catch (failure: SecurityException) {
        // Android can refuse launcher observation for a profile. The normal scan still works;
        // never broaden visibility or replace it with a polling loop.
        android.util.Log.w("droidtop.NativeApps", "Cannot observe launcher apps", failure)
        trySend(Unit)
        close()
        return@callbackFlow
    }
    trySend(Unit)
    awaitClose { unregister(callback) }
}.buffer(Channel.CONFLATED)
