package dev.droidtop.library

import android.content.pm.LauncherApps
import android.os.Process
import android.os.UserHandle
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NativeAppRefreshTest {
    private class Provider(
        override val kinds: Set<LibraryEntryKind>,
        override val indexKey: String,
        entries: List<LibraryEntry>,
    ) : LibraryProvider {
        val data = AtomicReference(entries)
        val scans = AtomicInteger()
        override val indexed = false
        override suspend fun scan(): List<LibraryEntry> { scans.incrementAndGet(); return data.get() }
        override suspend fun launch(entry: LibraryEntry) = Unit
    }

    private fun app(id: String, title: String = id) = LibraryEntry(id, title, LibraryEntryKind.NATIVE_ANDROID_APP)

    @Test fun visibleAppListFollowsPackageInstallUpdateRemovalAndResubscription(): Unit = runBlocking<Unit> {
        val native = Provider(setOf(LibraryEntryKind.NATIVE_ANDROID_APP), "native", listOf(app("existing")))
        val remoteEntry = LibraryEntry("remote", "Remote", LibraryEntryKind.REMOTE_STREAM)
        val remote = Provider(setOf(LibraryEntryKind.REMOTE_STREAM, LibraryEntryKind.COMPUTER_GAME), "remote", listOf(remoteEntry))
        val game = Provider(setOf(LibraryEntryKind.WINE_PROFILE), "game", emptyList())
        val library = Library(listOf(native, remote, game))
        // The actual feed's process state/ordinary Apps scan, before a live UI subscribes.
        library.rescanNow(LibraryKinds.APPS)
        val state = library.backgroundScanState(LibraryKinds.APPS)
        val callbacks = Channel<LauncherApps.Callback>(Channel.UNLIMITED)
        val removedCallbacks = Channel<LauncherApps.Callback>(Channel.UNLIMITED)
        val me = Process.myUserHandle()
        val changes = nativeAppChanges(me,
            register = { callbacks.trySend(it) },
            unregister = { removedCallbacks.trySend(it) })
        library.followNativeAppChanges(changes)
        library.followNativeAppChanges(changes) // another shell must not register a second listener

        fun ids(entries: List<LibraryEntry>?) = entries.orEmpty().map { it.id }.toSet()
        suspend fun awaitIds(vararg expected: String) = withTimeout(5_000) {
            state.first { ids(it) == expected.toSet() }
        }

        val visible = launch(start = CoroutineStart.UNDISPATCHED) { state.collect {} }
        val listener = withTimeout(5_000) { callbacks.receive() }
        try {
            native.data.set(listOf(app("existing"), app("new")))
            listener.onPackageAdded("new", me)
            awaitIds("existing", "new", "remote")

            native.data.set(listOf(app("existing"), app("new", "Renamed")))
            listener.onPackageChanged("new", me)
            withTimeout(5_000) { state.first { entries -> entries.orEmpty().any { it.id == "new" && it.title == "Renamed" } } }

            native.data.set(listOf(app("existing")))
            listener.onPackageRemoved("new", me)
            awaitIds("existing", "remote")
            assertEquals(1, remote.scans.get())
            assertEquals(0, game.scans.get())
            assertNull(withTimeoutOrNull(200) { callbacks.receive() })
        } finally {
            visible.cancelAndJoin()
        }
        assertSame(listener, withTimeout(5_000) { removedCallbacks.receive() })

        // An install while no screen is collecting is found on re-entry without a manual rescan.
        native.data.set(listOf(app("existing"), app("away")))
        val returned = launch(start = CoroutineStart.UNDISPATCHED) { state.collect {} }
        try {
            val next = withTimeout(5_000) { callbacks.receive() }
            assertNotSame(listener, next)
            awaitIds("existing", "away", "remote")
            assertEquals(1, remote.scans.get())
            assertEquals(0, game.scans.get())
        } finally {
            returned.cancelAndJoin()
        }
        withTimeout(5_000) { removedCallbacks.receive() }
    }

    @Test fun launcherCallbackOnlySignalsTheProfileTheNativeProviderReads(): Unit = runBlocking<Unit> {
        val removed = Channel<LauncherApps.Callback>(1)
        val events = Channel<Unit>(Channel.UNLIMITED)
        val me = Process.myUserHandle()
        // Android allocates 100,000 UIDs per user; this synthetic UID belongs to user 10.
        val other = UserHandle.getUserHandleForUid(1_000_000)
        assertNotEquals(me, other)
        val ready = Channel<LauncherApps.Callback>(1)
        val observing = launch {
            nativeAppChanges(me, register = { ready.trySend(it) }, unregister = { removed.trySend(it) })
                .collect { events.send(Unit) }
        }
        val callback = withTimeout(5_000) { ready.receive() }
        withTimeout(5_000) { events.receive() } // registration catch-up
        callback.onPackageAdded("other", other)
        callback.onPackageRemoved("other", other)
        callback.onPackagesUnavailable(arrayOf("mine"), me, true)
        assertNull(withTimeoutOrNull(200) { events.receive() })
        callback.onPackagesAvailable(arrayOf("mine"), me, true)
        withTimeout(5_000) { events.receive() }
        callback.onPackageChanged("mine", me)
        withTimeout(5_000) { events.receive() }
        observing.cancelAndJoin()
        assertSame(callback, withTimeout(5_000) { removed.receive() })
    }
}
