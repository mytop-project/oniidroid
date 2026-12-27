package dev.droidtop.library.stores

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Synthetic conflicts; no game files, accounts, or network are needed. */
@OptIn(ExperimentalCoroutinesApi::class)
class SaveConflictPromptsTest {
    private val conflict = SaveConflict(SaveSide(1000, 2, 40), SaveSide(2000, 3, 50))

    @Before
    fun attachHost() {
        SaveConflictPrompts.resolver = SaveConflictPrompts
    }

    @After
    fun detachHost() {
        SaveConflictPrompts.resolver = null
    }

    @Test
    fun questionsWaitTheirTurnAndOldChoiceCannotResolveNext() = runTest {
        val first = async { SaveConflictPrompts.resolve("First game", conflict) }
        runCurrent()
        val firstPrompt = SaveConflictPrompts.pending.value!!
        val second = async { SaveConflictPrompts.resolve("Second game", conflict) }
        runCurrent()

        assertSame(firstPrompt, SaveConflictPrompts.pending.value)
        assertFalse(first.isCompleted)
        assertFalse(second.isCompleted)

        // Only this explicit test answer picks a side.
        firstPrompt.settle(SaveChoice.LOCAL)
        runCurrent()
        assertEquals(SaveChoice.LOCAL, first.await())
        val secondPrompt = SaveConflictPrompts.pending.value!!
        assertEquals("Second game", secondPrompt.title)
        assertNotSame(firstPrompt, secondPrompt)
        firstPrompt.settle(SaveChoice.CLOUD) // stale UI callback
        assertFalse(second.isCompleted)

        secondPrompt.settle(null) // Decide later
        runCurrent()
        assertNull(second.await())
        assertNull(SaveConflictPrompts.pending.value)
    }

    @Test
    fun leavingGamingDefersVisibleAndQueuedQuestions() = runTest {
        val first = async { SaveConflictPrompts.resolve("First", conflict) }
        val second = async { SaveConflictPrompts.resolve("Second", conflict) }
        runCurrent()
        val oldPrompt = SaveConflictPrompts.pending.value!!

        SaveConflictPrompts.resolver = null
        assertNull(SaveConflictPrompts.pending.value)
        oldPrompt.settle(SaveChoice.CLOUD)
        runCurrent()
        assertNull(first.await())
        assertNull(second.await())
        assertNull(SaveConflictPrompts.resolve("No host", conflict))

        SaveConflictPrompts.resolver = SaveConflictPrompts
        val new = async { SaveConflictPrompts.resolve("New host", conflict) }
        runCurrent()
        val prompt = SaveConflictPrompts.pending.value!!
        assertEquals("New host", prompt.title)
        oldPrompt.settle(SaveChoice.LOCAL)
        assertFalse(new.isCompleted)
        prompt.settle(null)
        runCurrent()
        assertNull(new.await())
    }

    @Test
    fun cancelledQuestionsDoNotLeaveTheQueueStuck() = runTest {
        val first = async { SaveConflictPrompts.resolve("First", conflict) }
        val cancelled = async { SaveConflictPrompts.resolve("Second", conflict) }
        val third = async { SaveConflictPrompts.resolve("Third", conflict) }
        runCurrent()
        val oldPrompt = SaveConflictPrompts.pending.value!!

        cancelled.cancelAndJoin()
        assertSame(oldPrompt, SaveConflictPrompts.pending.value)
        first.cancelAndJoin()
        runCurrent()
        val nextPrompt = SaveConflictPrompts.pending.value!!
        assertEquals("Third", nextPrompt.title)
        oldPrompt.settle(SaveChoice.LOCAL)
        assertFalse(third.isCompleted)
        nextPrompt.settle(null)
        runCurrent()
        assertNull(third.await())
        assertNull(SaveConflictPrompts.pending.value)
    }

    @Test
    fun unrelatedConflictDoesNotSuspendTheLaunchDeadline() = runTest {
        val other = async { SaveConflictPrompts.resolve("Other game", conflict) }
        runCurrent()
        val otherPrompt = SaveConflictPrompts.pending.value!!
        val launch = async {
            awaitBeforeLaunch(SaveConflictPrompts, timeoutMs = 100) {
                delay(1_000)
                SaveSyncResult("Should not finish")
            }
        }
        runCurrent()
        advanceTimeBy(100)
        runCurrent()

        assertTrue(launch.isCompleted)
        val outcome = launch.await()!!
        assertEquals("Save sync timed out. Continuing with this device's files.", outcome.line)
        assertTrue(outcome.incomplete)
        assertFalse(outcome.failed)
        assertSame(otherPrompt, SaveConflictPrompts.pending.value)
        assertFalse(other.isCompleted)
        otherPrompt.settle(null)
        runCurrent()
        assertNull(other.await())
    }

    @Test
    fun launchWaitsForItsOwnQuestionEvenWhileQueued() = runTest {
        val other = async { SaveConflictPrompts.resolve("Other game", conflict) }
        runCurrent()
        val launch = async {
            awaitBeforeLaunch(SaveConflictPrompts, timeoutMs = 100) { resolver ->
                val choice = resolver!!.resolve("Launching game", conflict)
                SaveSyncResult("Saves differ", unresolved = choice == null)
            }
        }
        runCurrent()
        assertEquals("Other game", SaveConflictPrompts.pending.value!!.title)
        advanceTimeBy(500)
        runCurrent()
        assertFalse(launch.isCompleted)

        SaveConflictPrompts.pending.value!!.settle(null)
        runCurrent()
        assertNull(other.await())
        assertEquals("Launching game", SaveConflictPrompts.pending.value!!.title)
        // Leaving the shell is equivalent to Decide later, not a destructive choice.
        SaveConflictPrompts.resolver = null
        runCurrent()
        val outcome = launch.await()!!
        assertEquals("Saves differ", outcome.line)
        assertTrue(outcome.unresolved)
        assertNull(SaveConflictPrompts.pending.value)
    }

    @Test
    fun normalOfflineOutcomeIsShownButAnUnchangedSyncIsQuiet() = runTest {
        val offline = SaveSyncResult("Computer did not answer", incomplete = true)
        assertEquals(offline, awaitBeforeLaunch(null, 100) { offline })
        assertNull(awaitBeforeLaunch(null, 100) { SaveSyncResult("Saves match") })
        val transfer = SaveSyncResult("One save received", downloaded = 1)
        assertEquals(transfer, awaitBeforeLaunch(null, 100) { transfer })
    }
}
