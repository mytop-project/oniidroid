package dev.droidtop.runtime.windows.redist

import android.app.Activity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import dev.droidtop.runtime.windows.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RedistPrerequisitesTest {
    private fun views(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) yieldAll(views(view.getChildAt(i)))
        }
    }

    @Test
    fun unverifiedPrerequisitesOfferOnlyContinueWithoutInstallingOrCancel() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val activity = controller.get()
            val root = FrameLayout(activity)
            activity.setContentView(root)
            val answers = mutableListOf<Boolean>()
            val notice = RedistPrerequisites(activity, root) { null }
            notice.show(listOf("Example prerequisite", "Example prerequisite"), answers::add)
            val buttons = views(root).filterIsInstance<Button>().toList()
            assertEquals(listOf(activity.getString(R.string.redist_prerequisites_continue),
                activity.getString(R.string.redist_prerequisites_cancel)), buttons.map { it.text.toString() })
            val body = views(root).filterIsInstance<TextView>().map { it.text.toString() }.first { it.contains("Example prerequisite") }
            assertTrue(body.contains("will not be installed"))
            assertEquals(1, Regex("Example prerequisite").findAll(body).count())
            assertTrue(answers.isEmpty())

            buttons.first().performClick()
            buttons.first().performClick()
            assertEquals(listOf(true), answers)
            assertEquals(0, root.childCount)
        }
    }

    @Test
    fun controllerBackAndDestructionNeverStartAnUnresolvedLaunch() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val activity = controller.get()
            val root = FrameLayout(activity)
            activity.setContentView(root)
            val answers = mutableListOf<Boolean>()
            val notice = RedistPrerequisites(activity, root) { null }
            notice.show(listOf("Example prerequisite"), answers::add)
            assertTrue(notice.onKey(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_B)))
            assertTrue(answers.isEmpty())
            assertTrue(notice.onKey(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BUTTON_B)))
            assertEquals(listOf(false), answers)

            notice.show(listOf("Example prerequisite"), answers::add)
            val detachedButton = views(root).filterIsInstance<Button>().first()
            notice.close()
            detachedButton.performClick()
            assertFalse(notice.dismiss())
            assertEquals(listOf(false), answers)
            assertEquals(0, root.childCount)
        }
    }
}
