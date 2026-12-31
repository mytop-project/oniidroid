package dev.droidtop.app.settings

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dev.droidtop.library.EngineHost
import dev.droidtop.library.EnginehostInstallHandoff
import dev.droidtop.library.EnginehostInstallSource
import dev.droidtop.library.settings.AsyncActionItem
import dev.droidtop.library.settings.CatalogItem
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities

/**
 * Settings > Enginehost's Install Enginehost, pressed through the real screen with a synthetic database row: the
 * official release page opens only when Enginehost is missing, a source is confirmed, the device is online and a
 * browser can take it. Every other state says why, and nothing is started.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, manifest = Config.NONE)
class EnginehostInstallSettingsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val page = "https://github.com/Enginehost-project/enginehost/releases/latest"

    // A synthetic engines-database row in the shape the platforms database ships (runners.enginehost.install v1).
    private val verified: EnginehostInstallSource = checkNotNull(EnginehostInstallSource.parse(JSONObject("""
        {"runners":{"v":1,"enginehost":{"install":{"v":1,"source":"synthetic fixture",
          "sources":[{"kind":"github","repo":"Enginehost-project/enginehost","official":true,
                      "asset":"^enginehost-latest\\.apk$"}]}}}}
    """.trimIndent())))

    @Before fun startOnlyWhatResolves() {
        // An intent nothing answers throws ActivityNotFoundException, as it does on a device.
        shadowOf(app).checkActivities(true)
    }

    private fun rows(source: EnginehostInstallSource?): List<CatalogItem> =
        runBlocking { AppSettingsCatalogs.enginehostScreen { source }.groups(app) }.flatMap { it.items }

    private fun pressInstall(source: EnginehostInstallSource?): String {
        val row = rows(source).single { it.id == "enginehost_missing" } as AsyncActionItem
        assertEquals("Install Enginehost", row.title)
        return runBlocking { row.run(app) {} }
    }

    private fun online(on: Boolean) {
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        if (!on) {
            shadowOf(connectivity).setDefaultNetworkActive(false)
            return
        }
        val capabilities = ShadowNetworkCapabilities.newInstance()
        shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(connectivity).setNetworkCapabilities(checkNotNull(connectivity.activeNetwork), capabilities)
    }

    private fun answer(component: ComponentName, filter: IntentFilter) {
        val packages = shadowOf(app.packageManager)
        packages.addActivityIfNotPresent(component)
        packages.addIntentFilterForActivity(component, filter.apply { addCategory(Intent.CATEGORY_DEFAULT) })
    }

    private fun installBrowser() = answer(
        ComponentName("org.example.browser", "org.example.browser.ViewActivity"),
        IntentFilter(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addDataScheme("https")
        },
    )

    private fun installEnginehost() = answer(
        ComponentName(EngineHost.PACKAGE_NAME, "${EngineHost.PACKAGE_NAME}.LaunchActivity"),
        IntentFilter(checkNotNull(EngineHost.launchIntent().action)),
    )

    @Test fun missingEnginehostOpensTheOfficialReleasePageOnly() {
        online(true)
        installBrowser()
        assertEquals(EnginehostInstallHandoff.Outcome.OPENED.line, pressInstall(verified))
        val started = checkNotNull(shadowOf(app).nextStartedActivity)
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals(page, started.dataString)
        assertTrue(started.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        // A page, not a store and not a download: nothing else was started.
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test fun noBrowserSaysSoInsteadOfCrashing() {
        online(true)
        assertEquals(EnginehostInstallHandoff.Outcome.NO_HANDLER.line, pressInstall(verified))
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test fun offlineSaysSoAndOpensNothing() {
        online(false)
        installBrowser()
        assertEquals(EnginehostInstallHandoff.Outcome.OFFLINE.line, pressInstall(verified))
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test fun noConfirmedSourceOpensNothing() {
        online(true)
        installBrowser()
        assertEquals(EnginehostInstallHandoff.Outcome.NO_SOURCE.line, pressInstall(null))
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test fun installedEnginehostHasNoInstallRowAndTheHandoffRefuses() {
        online(true)
        installBrowser()
        installEnginehost()
        assertTrue(EngineHost.isInstalled(app))
        val ids = rows(verified).map { it.id }
        assertTrue("enginehost_missing" !in ids)
        assertNotNull(ids.singleOrNull { it == "enginehost_settings" })
        // A stale PC-runner row pressed after the install: told, not sent to a page.
        assertEquals(EnginehostInstallHandoff.Outcome.ALREADY_INSTALLED, EnginehostInstallHandoff.open(app, verified))
        assertNull(shadowOf(app).nextStartedActivity)
    }
}
