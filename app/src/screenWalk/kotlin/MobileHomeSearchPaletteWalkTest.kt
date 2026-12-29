package dev.droidtop.app

import android.app.Activity
import android.content.Context
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import app.murinelauncher.hooks.MurineHooks
import app.murinelauncher.hooks.ThemeHooks
import app.murinelauncher.widget.search.MurineSearchBarView
import com.android.launcher3.R as LauncherR
import dev.droidtop.library.settings.AppearancePrefs
import dev.droidtop.library.settings.CatalogPrefs
import dev.droidtop.library.theme.OutsideGamingColors
import dev.droidtop.library.theme.ThemeColorStore
import dev.droidtop.shell.gamepad.WalkApplication
import dev.droidtop.shell.standard.hooks.ShellDefaultHooks
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Exercise the real Murine home search bar and its native background, not a draw-alike Compose fixture. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = WalkApplication::class, sdk = [34], qualifiers = "en-rUS-w360dp-h640dp-port-mdpi")
class MobileHomeSearchPaletteWalkTest {
    private val outer = LauncherR.id.murine_search_container_bg
    private val inner = LauncherR.id.murine_search_bar_bg
    private val circle = LauncherR.id.murine_search_circle_bg
    private val hint = LauncherR.id.murine_search_hint
    private val icons = listOf(
        LauncherR.id.murine_search_logo,
        LauncherR.id.murine_search_mic_btn,
        LauncherR.id.murine_search_lens_btn,
        LauncherR.id.murine_assistant_search_btn,
    )

    private fun withBar(test: (FrameLayout, MurineSearchBarView) -> Unit) {
        val ctl = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val ctx = ContextThemeWrapper(ctl.get(), LauncherR.style.LauncherTheme)
            val root = FrameLayout(ctx)
            ctl.get().setContentView(root)
            val bar = MurineSearchBarView(ctx)
            root.addView(bar)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("Native search bar is attached to its Activity window", bar.isAttachedToWindow)
            test(root, bar)
        } finally {
            ctl.pause().stop().destroy()
        }
    }

    private fun assertColors(bar: MurineSearchBarView, colors: ThemeHooks.SearchBarColors) {
        assertEquals(colors.outer, bar.findViewById<View>(outer).backgroundTintList?.defaultColor)
        assertEquals(colors.inner, bar.findViewById<View>(inner).backgroundTintList?.defaultColor)
        assertEquals(colors.inner, bar.findViewById<View>(circle).backgroundTintList?.defaultColor)
        assertEquals(colors.text, bar.findViewById<TextView>(hint).currentTextColor)
        icons.forEach {
            assertEquals(colors.icon, bar.findViewById<ImageView>(it).imageTintList?.defaultColor)
        }
    }

    private fun waitForColors(bar: MurineSearchBarView, colors: ThemeHooks.SearchBarColors) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (bar.findViewById<ImageView>(icons.first()).imageTintList?.defaultColor == colors.icon &&
                bar.findViewById<View>(outer).backgroundTintList?.defaultColor == colors.outer) break
            Thread.sleep(10)
        }
        assertColors(bar, colors)
    }

    @Test fun standaloneAndRetiredSubscriptionsKeepNativeAppearance() {
        val previous = MurineHooks.theme
        try {
            MurineHooks.theme = ThemeHooks.DEFAULT
            withBar { root, bar ->
                val backgrounds = listOf(outer, inner, circle).map { bar.findViewById<View>(it) }
                val nativeFills = backgrounds.map { it.backgroundTintList }
                val shapeClasses = backgrounds.map { it.background.javaClass }
                val alpha = backgrounds.map { it.alpha }
                val originalBarAlpha = bar.alpha
                val nativeHint = bar.findViewById<TextView>(hint).textColors
                val nativeIconTints = icons.map { bar.findViewById<ImageView>(it).imageTintList }
                val first = ThemeHooks.SearchBarColors(0xff112233.toInt(), 0xff223344.toInt(), 0xffeeeeee.toInt(), 0xff44aaff.toInt())
                val next = ThemeHooks.SearchBarColors(0xfff2f3f5.toInt(), 0xffe1e4e6.toInt(), 0xff10151b.toInt(), 0xff1f5fd1.toInt())
                var closes = 0
                val observers = mutableListOf<(ThemeHooks.SearchBarColors) -> Unit>()
                root.removeView(bar)
                MurineHooks.theme = object : ThemeHooks by ThemeHooks.DEFAULT {
                    override fun observeSearchBarColors(context: Context, onColors: (ThemeHooks.SearchBarColors) -> Unit): AutoCloseable {
                        observers += onColors
                        onColors(first)
                        return AutoCloseable { closes++ }
                    }
                }
                root.addView(bar)
                assertColors(bar, first)
                observers.single()(next)
                assertColors(bar, next)
                // Detaching ends the first subscription; a delayed event cannot tint the next attachment.
                root.removeView(bar)
                assertFalse(bar.isAttachedToWindow)
                assertEquals(1, closes)
                observers.single()(first)
                assertColors(bar, next)
                root.addView(bar)
                assertColors(bar, first)
                observers.first()(next)
                assertColors(bar, first)
                observers.last()(next)
                assertColors(bar, next)
                assertEquals(shapeClasses, backgrounds.map { it.background.javaClass })
                assertEquals(alpha, backgrounds.map { it.alpha })
                assertEquals(originalBarAlpha, bar.alpha, 0f)
                root.removeView(bar)
                assertEquals(2, closes)
                MurineHooks.theme = ThemeHooks.DEFAULT
                root.addView(bar)
                assertEquals(nativeFills, backgrounds.map { it.backgroundTintList })
                assertEquals(nativeHint, bar.findViewById<TextView>(hint).textColors)
                assertEquals(nativeIconTints, icons.map { bar.findViewById<ImageView>(it).imageTintList })
                observers.last()(first)
                assertEquals(nativeFills, backgrounds.map { it.backgroundTintList })
            }
        } finally {
            MurineHooks.theme = previous
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w800dp-h480dp-land-mdpi")
    fun actualOniiHostUsesTheSameCustomPaletteAndRefreshesIt() {
        val context = RuntimeEnvironment.getApplication()
        val previousTheme = MurineHooks.theme
        val previousActions = MurineHooks.actions
        val previousApps = MurineHooks.apps
        val previousHome = MurineHooks.home
        val previousMenus = MurineHooks.menus
        val previousNotices = MurineHooks.notices
        val previousSearch = MurineHooks.search
        val previousSettings = MurineHooks.settings
        val prefs = CatalogPrefs.prefs(context)
        val keys = listOf(AppearancePrefs.KEY_APPEARANCE, AppearancePrefs.KEY_OUTSIDE_GAMING, AppearancePrefs.KEY_CUSTOM_ACCENT)
        val before = keys.associateWith { prefs.getString(it, null) }
        try {
            ShellDefaultHooks.install(context)
            prefs.edit().putString(AppearancePrefs.KEY_APPEARANCE, AppearancePrefs.DARK)
                .putString(AppearancePrefs.KEY_OUTSIDE_GAMING, AppearancePrefs.CUSTOM)
                .putString(AppearancePrefs.KEY_CUSTOM_ACCENT, "green").commit()
            ThemeColorStore.install(context)

            fun expected(id: String, light: Boolean): ThemeHooks.SearchBarColors {
                val c = OutsideGamingColors.custom(OutsideGamingColors.accentOf(id), light,
                    ThemeColorStore.highContrast(context))
                return ThemeHooks.SearchBarColors(c.overlaySurface, c.card, c.onSurface, c.accent)
            }
            assertNotSame("Onii installs its real theme hook", ThemeHooks.DEFAULT, MurineHooks.theme)
            assertEquals("Explicit choice remains dark", AppearancePrefs.DARK, AppearancePrefs.choice(context))
            assertEquals("Explicit colour source is Custom", AppearancePrefs.CUSTOM, AppearancePrefs.colourSource(context))
            fun waitForPublished(colors: ThemeHooks.SearchBarColors) {
                val deadline = System.nanoTime() + 10_000_000_000L
                while (System.nanoTime() < deadline) {
                    shadowOf(Looper.getMainLooper()).idle()
                    val current = OutsideGamingColors.current(context)
                    if (current.overlaySurface == colors.outer && current.accent == colors.icon) return
                    Thread.sleep(10)
                }
                val current = OutsideGamingColors.current(context)
                val errors = org.robolectric.shadows.ShadowLog.getLogsForTag("droidtop.work")
                    .joinToString("\n") { "${it.msg} ${it.throwable}" }
                assertEquals("Shared palette did not publish the selected appearance; background errors: $errors",
                    colors.outer, current.overlaySurface)
                assertEquals("Shared palette did not publish the selected accent; background errors: $errors",
                    colors.icon, current.accent)
            }
            withBar { _, bar ->
                waitForPublished(expected("green", false))
                waitForColors(bar, expected("green", false))
                prefs.edit().putString(AppearancePrefs.KEY_CUSTOM_ACCENT, "violet")
                    .putString(AppearancePrefs.KEY_APPEARANCE, AppearancePrefs.LIGHT).commit()
                waitForPublished(expected("violet", true))
                waitForColors(bar, expected("violet", true))
            }
        } finally {
            MurineHooks.theme = previousTheme
            MurineHooks.actions = previousActions
            MurineHooks.apps = previousApps
            MurineHooks.home = previousHome
            MurineHooks.menus = previousMenus
            MurineHooks.notices = previousNotices
            MurineHooks.search = previousSearch
            MurineHooks.settings = previousSettings
            prefs.edit().apply {
                for ((key, value) in before) {
                    if (value == null) remove(key) else putString(key, value)
                }
            }.commit()
        }
    }
}
