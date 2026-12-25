// These tests render the actual welcome, Home and import composables using the
// same Robolectric Compose source set as the Gaming screen walk.
package dev.droidtop.app

import dev.droidtop.app.ui.DroidtopTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createComposeRule
import dev.droidtop.app.settings.DroidtopWideSettings
import dev.droidtop.library.settings.Mode
import dev.droidtop.shell.gamepad.WalkApplication
import dev.droidtop.shell.standard.HomeRolePrefs.HomeImplementation
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = WalkApplication::class, sdk = [34], qualifiers = "en-rUS-w960dp-h540dp-land-hdpi")
class OnboardingEntryTest {
    @get:Rule val compose = createComposeRule()

    @Test fun welcomeOffersThreeModesAndImportAndOneTouchOrPadActivation() {
        var primary by mutableStateOf(Mode.GAMING)
        var extras by mutableStateOf(emptySet<Mode>())
        var changes = 0
        var imports = 0
        compose.setContent {
            DroidtopTheme {
                ModeStep(StepProgress(1, 6), null, false, primary, extras,
                    onOpensInto = { primary = it; changes++ },
                    onToggleAdditional = { extras = extras + it },
                    onImport = { imports++ }, onContinue = {})
            }
        }
        compose.onNodeWithText("Mobile").assertExists().assertIsNotSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        compose.onNodeWithText("Gaming").assertExists().assertIsSelected()
        compose.onNodeWithText("Desktop").assertExists()
        compose.onNodeWithText("Import").assertIsDisplayed()
        // D-pad selection moves/activates the same focusable row as touch, once.
        compose.onNodeWithText("Mobile").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus)
        compose.onNodeWithText("Mobile").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(Mode.LAUNCHER, primary)
            assertEquals(1, changes)
        }
        compose.onNodeWithText("Enable Desktop").performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            .assertIsOff().performClick().assertIsOn()
        compose.runOnIdle { assertEquals(setOf(Mode.DESKTOP), extras) }
        compose.onNodeWithText("Import").performClick()
        compose.runOnIdle { assertEquals(1, imports) }
    }

    @Test fun mobileHomeDoesNotRepeatModeChoiceAndRequiresRole() {
        var held by mutableStateOf(false)
        var requested = 0
        var advanced = 0
        compose.setContent {
            DroidtopTheme {
                HomeStep(StepProgress(2, 3), {}, false, Mode.LAUNCHER, HomeImplementation.DROIDTOP,
                    true, held, onSelect = { _, _ -> error("Mobile must not expose duplicate Home choices") },
                    onContinue = { if (held) advanced++ else requested++ })
            }
        }
        compose.onNodeWithText("Keep my current Android home").assertDoesNotExist()
        compose.onNodeWithText("Open the Mobile home screen").assertDoesNotExist()
        compose.onNodeWithText("Choose Android Home app").performClick()
        compose.runOnIdle {
            assertEquals(1, requested)
            assertEquals(0, advanced)
            held = true
        }
        compose.onNodeWithText("Next").performClick()
        compose.runOnIdle { assertEquals(1, advanced) }
    }

    @Test fun actualBackupReaderDoesNotMarkAnIncompleteSetupComplete() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val prefs = dev.droidtop.library.settings.CatalogPrefs.prefs(context)
        prefs.edit().clear().commit()
        val backup = java.io.File(context.cacheDir, "synthetic-onboarding.json")
        try {
            backup.writeText("""{"onboarding_test_fixture":true}""")
            val restored = DroidtopWideSettings.restorePickedBackup(context, android.net.Uri.fromFile(backup))
            assertEquals(true, restored.success)
            assertEquals(true, prefs.getBoolean("onboarding_test_fixture", false))
            assertEquals(false, GamesRootPrefs.isOnboardingComplete(context))
            backup.writeText("""{"droidtop_onboarding_complete":true,"droidtop_default_mode":"gaming"}""")
            val completed = DroidtopWideSettings.restorePickedBackup(context, android.net.Uri.fromFile(backup))
            assertEquals(true, completed.success)
            assertEquals(true, GamesRootPrefs.isOnboardingComplete(context))
            assertEquals("gaming", dev.droidtop.library.settings.Modes.defaultMode(context))
            backup.writeText("not a backup")
            assertEquals(false, DroidtopWideSettings.restorePickedBackup(context, android.net.Uri.fromFile(backup)).success)
        } finally {
            backup.delete()
            prefs.edit().clear().commit()
        }
    }

    @Test fun importHasDistinctSourcesAndRequiresConfirmationBeforeRestore() {
        var picked by mutableStateOf(false)
        var result by mutableStateOf<DroidtopWideSettings.RestoreResult?>(null)
        var transfers = 0
        var restores = 0
        var backs = 0
        compose.setContent {
            DroidtopTheme {
                OnboardingImportStep(picked, false, result,
                    onBack = { backs++ }, onTransfer = { transfers++ },
                    onPick = { picked = true }, onRestore = {
                        restores++
                        result = DroidtopWideSettings.RestoreResult(true, "Restart OniiDroid")
                        picked = false
                    })
            }
        }
        compose.onNodeWithText("Transfer from another installation").performClick()
        compose.runOnIdle { assertEquals(1, transfers) }
        compose.onNodeWithText("Restore from a backup file").performClick()
        compose.onNodeWithText("Restore this backup? It can replace library data, settings and any credentials included in the backup.").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, restores) }
        compose.onNodeWithText("Restore").performClick()
        compose.onNodeWithText("Restart OniiDroid").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, restores) }
        compose.onNodeWithText("Done").performClick()
        compose.runOnIdle { assertEquals(1, backs) }
    }
}
