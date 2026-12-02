package dev.droidtop.runtime

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn

fun isDisplayAvailable(context: Context, displayId: Int): Boolean =
    context.getSystemService(DisplayManager::class.java)?.getDisplay(displayId)?.isValid == true

/** Observe only the selected Android display, with a listener scoped to the collector. */
fun displayAvailability(context: Context, displayId: Int): Flow<Boolean> = callbackFlow {
    val displays = context.getSystemService(DisplayManager::class.java)
    if (displays == null) {
        trySend(false)
        close()
        return@callbackFlow
    }
    val listener = object : DisplayManager.DisplayListener {
        private fun update(changedId: Int) {
            if (changedId == displayId) trySend(displays.getDisplay(displayId)?.isValid == true)
        }

        override fun onDisplayAdded(displayId: Int) = update(displayId)
        override fun onDisplayChanged(displayId: Int) = update(displayId)
        override fun onDisplayRemoved(displayId: Int) = update(displayId)
    }
    displays.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
    trySend(displays.getDisplay(displayId)?.isValid == true)
    awaitClose { displays.unregisterDisplayListener(listener) }
}.conflate()
    .distinctUntilChanged()
    // Read the initial state on the same looper that delivers changes.
    .flowOn(Dispatchers.Main.immediate)
