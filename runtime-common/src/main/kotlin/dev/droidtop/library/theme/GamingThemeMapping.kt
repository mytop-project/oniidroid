package dev.droidtop.library.theme

import dev.droidtop.lib.ui.tokens.defaultGamingPalette
import dev.droidtop.lib.ui.tokens.highContrastGamingPalette
import dev.droidtop.lib.ui.tokens.DeclaredGamingTheme
import dev.droidtop.lib.ui.tokens.DISABLED_TEXT_FLOOR
import dev.droidtop.lib.ui.tokens.buildGamingThemePalette
import dev.droidtop.notices.ColorMath

// The shared palette retains the old Kotlin name for the ES-DE adapter and its callers.
typealias GamingThemeColors = dev.droidtop.lib.ui.tokens.ThemePalette

/**
 * ONE mapping from the active ES-DE theme to droidtop's Gaming design
 * tokens (docs/SPEC.md "Gaming theming").
 *
 * The input is an already-parsed [EsDeTheme], so the theme's selected
 * variant, colour scheme and aspect ratio have been applied by the parser
 * before this runs: `${...}` variables are resolved, and only the blocks
 * of the chosen scheme are present. Nothing here re-reads a theme file.
 *
 * What it reads, in order, and what happens when the theme declares none
 * of it (that role keeps droidtop's own value, derived from the colours
 * that ARE declared so the set stays coherent):
 *
 * - **Ground**: an `image` named `background` that declares a colour
 *   (Art Book Next, Slate), else a full-screen opaque `image` colour, else
 *   the theme's own `backgroundColor`/`systemBackgroundColor` variable.
 * - **Text**: the colour of the `clock`, `systemstatus`, carousel text and
 *   `text` elements of the system view (the text a theme draws straight on
 *   its ground), then the help row's, then a gamelist's.
 * - **Secondary text**: the `helpsystem` `textColor`.
 * - **Menu surface**: the `helpsystem` `backgroundColor`, which is the
 *   plate ES-DE itself draws menus-and-hints on.
 * - **Accent**: the first colour with real chroma among the help icons,
 *   the list's selected and selector colours, the carousel and the text
 *   colours, else the text colour (a neutral theme gets a neutral ring).
 * - **Fonts**: the help row's `fontPath` for UI text, the carousel's or
 *   first title text's for headings.
 * - **Texture**: a tiled `image_background` path that exists on disk.
 *
 * Every text role is then forced to WCAG AA (4.5:1) over every surface it
 * is drawn on, by the smallest move toward white or black that gets there
 * ([ColorMath.ensure]); roles that are fills (launch) give way to
 * their label instead. A theme that declares nothing of the above is
 * [GamingThemeColors.DEFAULT], untouched.
 */
object GamingThemeMapping {
    /** WCAG AA for body text. */
    const val TEXT_FLOOR = ColorMath.TEXT_FLOOR

    /** Disabled labels are held to the large-text floor, as they always were. */
    const val DISABLED_FLOOR = DISABLED_TEXT_FLOOR


    /**
     * Whether the theme draws its own clock or system status in [view] (`system` or `gamelist`), docs/SPEC.md 7k2,
     * "Gaming theming". The shell's own floating status cluster yields to it there, so the two never overlap, and shows
     * on every other view: a theme with a clock only on its system view leaves the gamelist with droidtop's
     * (mytop-project/tracker#658). The `all` view's elements count for a view the theme draws; a view it does not draw
     * (droidtop's own gamelist then) has no theme status. A `scope` that keeps the element out of a plain view
     * (`menu`, `none`) does not count: it would not be on screen to overlap.
     */
    fun drawsOwnStatus(theme: EsDeTheme?, view: String): Boolean {
        val own = theme?.views?.get(view) ?: return false
        return listOfNotNull(own, theme.views["all"]).any { v ->
            v.elements.values.any {
                (it.type == "clock" || it.type == "systemstatus") && esDeScopeAllows(it, menuOpen = false)
            }
        }
    }

    /** The views of [theme] that draw their own clock or status ([drawsOwnStatus]). */
    fun ownStatusViews(theme: EsDeTheme?): Set<String> = setOf("system", "gamelist").filterTo(HashSet()) { drawsOwnStatus(theme, it) }

    const val HIGH_CONTRAST_FLOOR = dev.droidtop.lib.ui.tokens.HIGH_CONTRAST_FLOOR

    fun highContrast(colors: GamingThemeColors): GamingThemeColors = highContrastGamingPalette(colors)

    fun map(theme: EsDeTheme?, light: Boolean? = null): GamingThemeColors =
        mapEsDeGamingPalette(theme, light, ::isThemeFile)

    /**
     * [map], then High contrast when it is on: the colours a palette draws with for one parse of the active theme
     * (docs/SPEC.md 7k). [schemeNamed] is whether the person named the theme's colour scheme: a named scheme is drawn
     * as the theme wrote it; otherwise the palette follows [light]. [tintAccent], when "Tint themes to my colours" is
     * on, swaps the theme's accent and highlight ([tint]). The one place both the Gaming palette and the
     * colours outside Gaming ([ThemeColorStore]) are worked out from a theme. Pure.
     */
    fun resolved(theme: EsDeTheme?, light: Boolean, schemeNamed: Boolean, highContrast: Boolean, tintAccent: Int? = null): GamingThemeColors {
        val mapped = map(theme, light = light.takeIf { !schemeNamed })
        // A tint swaps a theme's accent and highlight; with no theme there is nothing to tint.
        val tinted = if (tintAccent == null || theme == null) mapped else tint(mapped, tintAccent)
        return if (highContrast) highContrast(tinted) else tinted
    }

    /**
     * "Tint themes to my colours" (docs/SPEC.md 7k, "Colours outside Gaming"; mytop-project/tracker#844): [colors] with only
     * its accent and highlight swapped for [accent], the active colour source's: the accent (held to 4.5:1 on the
     * theme's own surfaces by lightness alone), the ink on it, and the focused row, which is the accent at 22 percent.
     * Every other role, the grounds, surfaces, text, the primary button, typefaces and texture, stays the theme's. Pure.
     */
    fun tint(colors: GamingThemeColors, accent: Int): GamingThemeColors {
        val m = ColorMath
        val ground = colors.ground
        val ink = if (m.ratio(m.WHITE, ground) >= m.ratio(m.BLACK, ground)) m.WHITE else m.BLACK
        val surfaces = listOf(
            ground, colors.overlaySurface, colors.card, colors.cardFocused, colors.cardInset, colors.hintBar,
            m.mix(colors.overlaySurface, ink, 0.17),
        )
        val held = m.ensure(accent, surfaces, TEXT_FLOOR)
        // Marked as declared, so a theme that names no colours still draws the tint (its Material scheme from these roles).
        return colors.copy(accent = held, onAccent = m.pickOn(held), rowFillSelected = m.withAlpha(held, 0x38), declared = true)
    }

    /**
     * "Tint themes to my colours" in the theme's own views (mytop-project/tracker#844): [theme] with every colour it declares
     * in its accent swapped for [accent], so the themed gamelist and carousel, which draw the theme's own values rather
     * than droidtop's roles, change with the chrome. The theme's accent is the one [map] reads (the first declared colour
     * with real chroma); a colour is swapped when its red, green and blue are exactly that accent's, and keeps its own
     * alpha. The colour put in is the accent [tint] gives the chrome, held to the text floor on the theme's surfaces, so
     * the two agree. A theme that declares no accent is returned as it is. Pure.
     */
    fun tintTheme(theme: EsDeTheme, accent: Int): EsDeTheme {
        val own = readEsDeGamingPalette(theme, ::isThemeFile).accent ?: return theme
        val held = tint(map(theme), accent).accent
        val ownRgb = own.toLong() and RGB_MASK
        if (ownRgb == (held.toLong() and RGB_MASK)) return theme
        val heldRgba = (held.toLong() and RGB_MASK) shl 8
        val views = theme.views.mapValues { (_, view) ->
            view.copy(
                elements = view.elements.mapValues { (_, element) ->
                    element.copy(
                        properties = element.properties.mapValues { (_, value) ->
                            if (value is EsDeThemeValue.Color && ((value.argbLikeRgba ushr 8) and RGB_MASK) == ownRgb) {
                                EsDeThemeValue.Color(heldRgba or (value.argbLikeRgba and 0xFFL))
                            } else {
                                value
                            }
                        },
                    )
                },
            )
        }
        return theme.copy(views = views)
    }

    /** Red, green and blue of a colour, without its alpha. */
    private const val RGB_MASK = 0xFFFFFFL

    /**
     * Android's system palette (Android 12 and later, "Device colours"), as the tones Android publishes for its first
     * accent and first neutral family: [accent1] and [neutral1] each hold [TONES] in that order (`system_accent1_0`
     * through `system_accent1_1000`).
     */
    data class DevicePalette(val accent1: List<Int>, val neutral1: List<Int>) {
        fun accent(tone: Int): Int = accent1[TONES.indexOf(tone)]

        fun neutral(tone: Int): Int = neutral1[TONES.indexOf(tone)]

        companion object {
            /** The tones Android's system palette has, lightest first. */
            val TONES = listOf(0, 10, 50, 100, 200, 300, 400, 500, 600, 700, 800, 900, 1000)
        }
    }

    /**
     * The one mapping from Android's system palette to droidtop's roles (docs/SPEC.md 7k, "Colours outside Gaming";
     * mytop-project/tracker#844), the way Material You lays it out for [light] or dark: the ground and the sheets from the
     * neutral family (tone 50 and 100 light, 900 and 800 dark), the accent from the accent family (600 light, 200 dark),
     * and the focused row from the accent's container shade (100 light, 700 dark). Every other role is derived as a
     * theme's are ([build]): text held to 4.5:1 on every surface, the accent held by lightness alone. Pure.
     */
    fun fromDevicePalette(palette: DevicePalette, light: Boolean): GamingThemeColors {
        val built = buildGamingThemePalette(
            DeclaredGamingTheme(
                ground = palette.neutral(if (light) 50 else 900),
                surface = palette.neutral(if (light) 100 else 800),
                accent = palette.accent(if (light) 600 else 200),
            ),
        )
        return built.copy(rowFillSelected = ColorMath.withAlpha(palette.accent(if (light) 100 else 700), 0x99))
    }

    /**
     * [colors] with [accent] as its accent, every role the accent decides worked out again the way [build] does it (the
     * accent held to 4.5:1 on the surfaces by lightness alone, the focused row, the primary button and its label): the
     * Custom droidtop theme's palette (docs/SPEC.md 7k, "Colours outside Gaming"). The same accent gives [colors]
     * back unchanged. Pure.
     */
    fun withAccent(colors: GamingThemeColors, accent: Int): GamingThemeColors {
        if (accent == colors.accent) return colors
        val m = ColorMath
        val ground = colors.ground
        val ink = if (m.ratio(m.WHITE, ground) >= m.ratio(m.BLACK, ground)) m.WHITE else m.BLACK
        val surfaces = listOf(
            ground, colors.overlaySurface, colors.card, colors.cardFocused, colors.cardInset, colors.hintBar,
            m.mix(colors.overlaySurface, ink, 0.17),
        )
        val held = m.ensure(accent, surfaces, TEXT_FLOOR)
        val primary = colors.onSurface
        val awayFromInk = if (m.luminance(primary) > 0.4) m.BLACK else m.WHITE
        val launch = m.ensureFill(m.mix(ground, held, 0.40), primary, TEXT_FLOOR, awayFromInk)
        val launchFocused = m.ensureFill(m.mix(launch, primary, 0.12), primary, TEXT_FLOOR, awayFromInk)
        return colors.copy(
            accent = held,
            onAccent = m.pickOn(held),
            rowFillSelected = m.withAlpha(held, 0x38),
            launch = launch,
            launchFocused = launchFocused,
            onLaunchMuted = m.ensure(m.mix(primary, launch, 0.15), listOf(launch, launchFocused), TEXT_FLOOR),
            // Its Material scheme and notices are built from these roles, not droidtop's stock pair.
            declared = true,
        )
    }

    /**
     * droidtop's own palette where no theme declares one: [GamingThemeColors.DEFAULT], or its light twin, built the way a
     * theme's palette is (every text role held to 4.5:1) over a pale grey ground with a blue accent (docs/SPEC.md 7k,
     * "Light and dark").
     */
    fun defaultFor(light: Boolean): GamingThemeColors = defaultGamingPalette(light)
}
