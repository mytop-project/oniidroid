package dev.droidtop.library.settings

import androidx.annotation.StringRes
import dev.droidtop.runtime.R

/**
 * What Help says about the kind word on a game's picture (Settings > System > Help, mytop-project/tracker#628). The
 * words are Gaming's own badge words (mytop-ui's `BadgeKind`); a test there checks this list against them, so a new kind
 * cannot reach a picture without Help saying what it means.
 */
object HelpBadges {
    /** Each kind word, in the order the badges list them, with what it means. */
    val CAPSULE_KINDS: List<Pair<String, Int>> = listOf(
        "PC" to R.string.help_kind_pc,
        "Engine" to R.string.help_kind_engine,
        "Retro" to R.string.help_kind_retro,
        "App" to R.string.help_kind_app,
    )

    /** What Help says about a row's tag; one sentence for each [RowTag], so a new tag needs one. */
    @StringRes
    fun tagMeaning(tag: RowTag): Int = when (tag) {
        RowTag.UNOFFICIAL -> R.string.help_tag_unofficial
        RowTag.ANTI_FEATURES -> R.string.help_tag_anti_features
        RowTag.SET_BY_THEME -> R.string.help_tag_set_by_theme
        RowTag.INCOMPATIBLE -> R.string.help_tag_incompatible
    }
}
