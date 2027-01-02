package dev.droidtop.app.settings

import dev.droidtop.library.settings.CatalogPrefs
import dev.droidtop.library.settings.ChoiceItem
import dev.droidtop.library.settings.ChoiceOption
import dev.droidtop.library.settings.GamingSettingsCatalog
import dev.droidtop.library.settings.NestedScreenItem
import dev.droidtop.library.settings.ReadingPrefs
import dev.droidtop.shell.gamepad.adjustCatalogItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ReviewedSettingsTest {
    @Config(manifest = Config.NONE)
    @Test fun descriptionsDefaultToRowsButRespectSavedChoice() {
        val context = RuntimeEnvironment.getApplication()
        CatalogPrefs.prefs(context).edit().remove(ReadingPrefs.KEY_INFO_TEXT).commit()
        assertTrue(ReadingPrefs.infoUnderRows(context))
        CatalogPrefs.prefs(context).edit().putString(ReadingPrefs.KEY_INFO_TEXT, ReadingPrefs.INFO_BOTTOM).commit()
        assertFalse(ReadingPrefs.infoUnderRows(context))
    }

    @Test fun mobileModeOpensCatalogWithNativeLauncherLinks() {
        val context = RuntimeEnvironment.getApplication()
        dev.droidtop.library.settings.Words.init(context)
        val row = GamingSettingsCatalog.settingsGroups(context).flatMap { it.items }
            .filterIsInstance<NestedScreenItem>().single { it.id == GamingSettingsCatalog.ID_STANDARD_SETTINGS }
        assertEquals(DroidtopWideSettings.SCREEN_STANDARD, row.registryId)
        val screen = DroidtopWideSettings.standardScreen()
        assertFalse(screen.merged)
        val groups = runBlocking { screen.groups(context) }
        assertEquals(listOf("Display", "Home and apps"), groups.map { it.title })
        assertEquals(5, groups.flatMap { it.items }.count { it is dev.droidtop.library.settings.SubScreenItem })
    }

    @Config(manifest = Config.NONE)
    @Test fun unavailableChoiceCannotWrite() {
        val context = RuntimeEnvironment.getApplication()
        var writes = 0
        val row = ChoiceItem(
            id = "schedule", title = "Start time", subtitle = "Turn on the schedule first.",
            options = listOf(ChoiceOption("8", "8:00"), ChoiceOption("9", "9:00")),
            current = "8", onSelect = { _, _ -> writes++ }, enabled = false,
        )
        assertFalse(adjustCatalogItem(context, row, 1))
        assertEquals(0, writes)
    }
}
