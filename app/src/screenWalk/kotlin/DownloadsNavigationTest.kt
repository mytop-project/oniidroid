package dev.droidtop.app

import dev.droidtop.library.integrations.PluginJobsScreen
import dev.droidtop.library.settings.ActionItem
import dev.droidtop.library.settings.CatalogGroup
import dev.droidtop.library.settings.NestedScreenItem
import dev.droidtop.library.settings.PageHeaderItem
import dev.droidtop.shell.gamepad.WalkApplication
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = WalkApplication::class, sdk = [34])
class DownloadsNavigationTest {
    @Test fun landingAndQuickMenuUseOneUpdatesShortcutAndDeferSourceWork() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        var gets = 0
        var sources = 0
        val screen = PluginJobsScreen.screen(
            lead = { gets++; listOf(CatalogGroup("fixture_get", null, listOf(ActionItem("sample_get", "Get games")))) },
            trail = { sources++; listOf(CatalogGroup("fixture_source", null, listOf(ActionItem("sample_source", "Game folder")))) },
        )
        val items = screen.groups(context).flatMap { it.items }
        assertTrue(items.first() is PageHeaderItem)
        val header = (items.first() as PageHeaderItem).header
        assertNull(header.downloads)
        assertEquals("No active transfers", header.byline)
        assertEquals(1, items.count { it.id == PluginJobsScreen.UPDATES_LINK_ID })
        assertEquals(PluginJobsScreen.UPDATES_LINK_ID, items[1].id)
        assertTrue(items.indexOfFirst { it.id == PluginJobsScreen.UPDATES_LINK_ID } < items.indexOfFirst { it.id == "plugin_jobs_older" })
        assertEquals(1, items.count { it.id == "plugin_jobs_older" })
        assertEquals(1, items.count { it.id == "plugin_jobs_rules_link" })
        assertEquals(0, gets)
        assertEquals(0, sources)
        val content = (items.single { it.id == "plugin_jobs_get_content" } as NestedScreenItem).resolve()!!
        val contentItems = content.groups(context).flatMap { it.items }
        assertEquals(1, gets)
        assertEquals(0, sources)
        assertTrue(contentItems.any { it.id == "plugin_jobs_add_link" })
        val sourcePage = (contentItems.single { it.id == "plugin_jobs_sources" } as NestedScreenItem).resolve()!!
        assertTrue(sourcePage.groups(context).flatMap { it.items }.any { it.id == "sample_source" })
        assertEquals(1, sources)
        val quick = PluginJobsScreen.quickGroups().flatMap { it.items }
        assertEquals(1, quick.count { it.id == PluginJobsScreen.UPDATES_LINK_ID })
        assertEquals(1, quick.count { it.id == "plugin_jobs_full_link" })
    }

    @Test fun sourceFailureOffersRetryAndDoesNotHideTheManualDownloadLink() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        var fail = true
        val screen = PluginJobsScreen.screen(
            lead = { if (fail) error("fixture unavailable") else listOf(CatalogGroup("restored", null, listOf(ActionItem("get", "Get games")))) },
            trail = { emptyList() },
        )
        val link = screen.groups(context).flatMap { it.items }.single { it.id == "plugin_jobs_get_content" } as NestedScreenItem
        val content = link.resolve()!!
        val initial = content.groups(context).flatMap { it.items }
        assertTrue(initial.any { it.id == "plugin_jobs_add_link" })
        val retry = initial.single { it.id == "plugin_jobs_sources_retry" } as ActionItem
        fail = false
        retry.run(context)
        assertTrue(content.groups(context).flatMap { it.items }.any { it.id == "get" })
    }
}
