package dev.droidtop.app.settings

import dev.droidtop.library.settings.SubScreenItem
import dev.droidtop.library.settings.launchIntent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, manifest = Config.NONE)
class SharedSettingsEntryTest {
    @Test fun mobilePreferenceLinksOpenExactExistingNativeFragments() {
        val ctx = RuntimeEnvironment.getApplication()
        val rows = runBlocking { DroidtopWideSettings.standardScreen().groups(ctx) }.flatMap { it.items }
        val links = rows.filterIsInstance<SubScreenItem>()
        assertEquals(listOf("SettingsIconsFragment", "SettingsHomeFragment", "SettingsDrawerFragment", "SettingsQsbFragment", "SettingsMiscFragment"),
            links.map { it.fragmentClassName.substringAfterLast('.') })
        assertEquals(links.size, links.map { it.id }.distinct().size)
        for (link in links) {
            assertTrue(Class.forName(link.fragmentClassName).name == link.fragmentClassName)
            val intent = link.launchIntent(ctx)
            assertEquals("com.android.launcher3.settings.SettingsActivity", intent.component?.className)
            assertEquals(link.fragmentClassName, intent.getStringExtra(":settings:fragment"))
        }
    }
}
