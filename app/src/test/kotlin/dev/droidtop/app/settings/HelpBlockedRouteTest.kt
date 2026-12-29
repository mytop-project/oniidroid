package dev.droidtop.app.settings

import dev.droidtop.library.settings.GamingSettingsCatalog
import dev.droidtop.library.settings.NestedScreenItem
import dev.droidtop.library.settings.Place
import dev.droidtop.library.settings.WordsForTests
import dev.droidtop.runtime.R
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Settings > System > Help > Why something is blocked: plugin approval opens Plugins, a permission set to Never opens the
 * central Permissions screen, which lists approved plugin permissions as rows titled by permission (the plugin is in the
 * row's subtitle). Reads the real [HelpCatalog.screen] groups and the real English resource.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, manifest = Config.NONE)
class HelpBlockedRouteTest {
    @Before fun installWords() = WordsForTests.install()

    private fun blockedLinks(): List<NestedScreenItem> {
        val ctx = RuntimeEnvironment.getApplication()
        val pages = runBlocking { HelpCatalog.screen().groups(ctx) }.flatMap { it.items }.filterIsInstance<NestedScreenItem>()
        val blocked = pages.single { it.id == "help_blocked" }
        val screen = checkNotNull(blocked.inline)
        return runBlocking { screen.groups(ctx) }.flatMap { it.items }.filterIsInstance<NestedScreenItem>()
    }

    @Test fun approvalOpensPluginsAndPermissionOpensPermissions() {
        val links = blockedLinks()
        val plugin = links.single { it.id == "help_block_plugin" }
        val permission = links.single { it.id == "help_block_permission" }
        assertEquals(Place.ID_PLUGINS, plugin.registryId)
        assertEquals(GamingSettingsCatalog.PERMISSIONS_SCREEN_ID, permission.registryId)
        assertNotEquals(plugin.registryId, permission.registryId)
        assertEquals("permissions", permission.registryId)
        // No second row sends to either target.
        assertEquals(1, links.count { it.registryId == Place.ID_PLUGINS })
        assertEquals(1, links.count { it.registryId == GamingSettingsCatalog.PERMISSIONS_SCREEN_ID })
    }

    @Test fun permissionNoteNamesPermissionsAndTheRowsActuallyShown() {
        val permission = blockedLinks().single { it.id == "help_block_permission" }
        val note = permission.subtitle
        assertNotNull(note)
        assertEquals(dev.droidtop.library.settings.words(R.string.help_block_permission_note), note)
        // The destination groups rows by permission, with the plugin in each row's subtitle.
        assertTrue(note!!, note.contains("Permissions"))
        assertTrue(note, note.contains("choose that permission"))
        assertTrue(note, !note.contains("Plugins"))
    }
}
