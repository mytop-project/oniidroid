package dev.droidtop.library.stores

import android.content.Context
import dev.droidtop.library.UserFacingException
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A store sign-in the store stops accepting, a sign-out, and signing in as another account, with a fake store and a
 * synthetic token (no real account): what droidtop keeps on disk says the same thing after a restart as before it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, manifest = Config.NONE)
class StoreSessionRecoveryTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    /** A store whose server can stop accepting the token it holds, as a revoked or expired sign-in does. */
    private class FakeAccountStore(override val id: String) : StoreLibrary {
        override val label = "Synthetic"
        var token: String? = "synthetic-token-account-a"
        var serverAccepts = true
        var signOutFails = false
        override fun signedIn(context: Context) = token != null
        override val signInKind = StoreSignInKind.API_KEY
        override fun signIn(context: Context): StoreSignIn = StoreSignIn.ApiKey("https://example.invalid/keys")
        override suspend fun completeSignIn(context: Context, secret: String): Result<String?> {
            token = secret
            serverAccepts = true
            return Result.success(null)
        }
        override suspend fun signOut(context: Context): Result<Unit> =
            if (signOutFails) Result.failure(IllegalStateException("the token file is locked")) else Result.success(Unit).also { token = null }
        override suspend fun sync(context: Context): Result<Int> =
            if (serverAccepts) Result.success(3) else Result.failure(UserFacingException("Synthetic no longer accepts this sign-in"))
        override suspend fun games(context: Context) = emptyList<StoreGame>()
        override suspend fun install(context: Context, gameId: String, root: File, progress: StoreProgress) = "Installed"
        override suspend fun uninstall(context: Context, gameId: String) = Result.success(Unit)
        override fun changeStamp(context: Context) = 1L
    }

    /** What a new process reads: nothing held in memory, only what was written. */
    private fun afterRestart(storeId: String) = StoreSyncs.lastSynced(context, storeId) to StoreSyncs.lastFailure(context, storeId)

    @Test fun aSignInTheStoreStoppedAcceptingStaysVisibleAcrossARestartUntilAReadWorks() = runBlocking {
        val store = FakeAccountStore("synthetic-expired")
        assertTrue(StoreSyncs.run(context, store).isSuccess)
        val (synced, none) = afterRestart(store.id)
        assertNotNull(synced)
        assertNull(none)

        store.serverAccepts = false
        assertTrue(StoreSyncs.run(context, store).isFailure)
        val (stillSynced, failure) = afterRestart(store.id)
        assertEquals(synced, stillSynced)
        assertEquals("Synthetic no longer accepts this sign-in", failure?.reason)
        // Still signed in on the device: the token is there, the store refuses it. Both facts are shown.
        assertTrue(store.signedIn(context))

        // Signing in again (the same account or another) and a read that works clears the failure.
        store.completeSignIn(context, "synthetic-token-account-a-renewed")
        assertTrue(StoreSyncs.run(context, store).isSuccess)
        assertNull(afterRestart(store.id).second)
    }

    @Test fun signingOutForgetsTheAccountsTimesSoTheNextAccountStartsClean() = runBlocking {
        val store = FakeAccountStore("synthetic-switch")
        assertTrue(StoreSyncs.run(context, store).isSuccess)
        store.serverAccepts = false
        StoreSyncs.run(context, store)
        assertNotNull(afterRestart(store.id).second)

        assertTrue(StoreSignOut.run(context, store).isSuccess)
        assertFalse(store.signedIn(context))
        assertEquals(null to null, afterRestart(store.id))

        // Account B signs in: until its own first read, nothing of account A's history shows.
        store.completeSignIn(context, "synthetic-token-account-b")
        assertEquals(null to null, afterRestart(store.id))
        assertTrue(StoreSyncs.run(context, store).isSuccess)
        assertNotNull(afterRestart(store.id).first)
    }

    @Test fun aSignOutThatFailedKeepsEverything() = runBlocking {
        val store = FakeAccountStore("synthetic-locked")
        assertTrue(StoreSyncs.run(context, store).isSuccess)
        val before = afterRestart(store.id)
        store.signOutFails = true
        assertTrue(StoreSignOut.run(context, store).isFailure)
        assertTrue(store.signedIn(context))
        assertEquals(before, afterRestart(store.id))
    }
}
