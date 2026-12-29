package dev.droidtop.app.settings

import dev.droidtop.library.integrations.PluginJobsScreen
import dev.droidtop.library.settings.ActionItem
import dev.droidtop.library.settings.CatalogGroup
import dev.droidtop.library.settings.CatalogItem
import dev.droidtop.library.settings.CatalogScreen
import dev.droidtop.library.settings.GamingSettingsCatalog
import dev.droidtop.library.settings.HelpBadges
import dev.droidtop.library.settings.NestedScreenItem
import dev.droidtop.library.settings.Place
import dev.droidtop.library.settings.RowTag
import dev.droidtop.library.settings.TextBlockItem
import dev.droidtop.library.settings.words
import dev.droidtop.pluginhost.PluginTrustState
import dev.droidtop.runtime.R
import dev.droidtop.shell.gamepad.input.GamepadAction
import dev.droidtop.shell.gamepad.input.GamepadKeyMap

/**
 * Settings > System > Help (mytop-project/tracker#628; the owner chose option 2 on 2026-12-11: this page, and a "Where to
 * start" chip on an empty library). Four short pages in the catalog's own form. What can drift is read from the code
 * that draws it: the row tags from [RowTag] and the plugin states from [PluginTrustState] through exhaustive `when`s, the
 * kind words from [HelpBadges] (checked against Gaming's badge words), and the buttons from [GamepadKeyMap], so they name
 * the controller in use, swapped face buttons and "Hold Select" included. Each block row opens the place that lifts it.
 */
object HelpCatalog {
    const val SCREEN_ID = GamingSettingsCatalog.HELP_SCREEN_ID

    fun screen() = CatalogScreen(
        id = SCREEN_ID,
        title = words(R.string.help_title),
        subtitle = words(R.string.help_summary),
        groups = { _ -> listOf(CatalogGroup(id = "help_pages", title = null, items = pages())) },
        indexesItsPages = true,
    )

    private fun pages(): List<CatalogItem> = listOf(
        page("help_start", R.string.help_where_to_start, R.string.help_where_to_start_summary) { whereToStart() },
        page("help_badges", R.string.help_badges, R.string.help_badges_summary) { badges() },
        page("help_blocked", R.string.help_blocked, R.string.help_blocked_summary) { blocked() },
        page("help_buttons", R.string.help_buttons, R.string.help_buttons_summary) { buttons() },
    )

    private fun page(id: String, title: Int, summary: Int, groups: () -> List<CatalogGroup>) = NestedScreenItem(
        id = id,
        title = words(title),
        subtitle = words(summary),
        inline = CatalogScreen(id = id, title = words(title), groups = { _ -> groups() }),
    )

    private fun label(action: GamepadAction): String = GamepadKeyMap.labelFor(action)

    private fun whereToStart(): List<CatalogGroup> = listOf(
        CatalogGroup(
            id = "help_start_add",
            title = null,
            items = listOf(
                TextBlockItem(id = "help_start_add_text", text = words(R.string.help_start_add)),
                link("help_start_folders", words(R.string.gaming_game_folders), R.string.help_start_folders_summary, GamingSettingsCatalog.GAME_FOLDERS_SCREEN),
                link("help_start_stores", Place.STORES.title, R.string.help_start_stores_summary, Place.ID_STORES),
            ),
        ),
        CatalogGroup(
            id = "help_start_play",
            title = null,
            items = listOf(
                TextBlockItem(id = "help_start_play_text", text = words(R.string.help_start_play, label(GamepadAction.A), label(GamepadAction.B))),
                TextBlockItem(id = "help_start_menus_text", text = words(R.string.help_start_menus, label(GamepadAction.START), label(GamepadAction.R2))),
                TextBlockItem(id = "help_start_companion_text", text = words(R.string.help_start_companion)),
            ),
        ),
    )

    private fun badges(): List<CatalogGroup> = listOf(
        CatalogGroup(
            id = "help_badges_kinds",
            title = words(R.string.help_badges_kinds),
            items = listOf(TextBlockItem(id = "help_badges_kinds_note", text = words(R.string.help_badges_kinds_note))) +
                HelpBadges.CAPSULE_KINDS.map { (word, meaning) ->
                    fact("help_kind_${word.lowercase()}", word, words(meaning))
                },
        ),
        CatalogGroup(
            id = "help_badges_tags",
            title = words(R.string.help_badges_tags),
            // Headed with the tag's own word ([RowTag.label]), the one a row shows.
            items = RowTag.entries.map { tag ->
                fact("help_tag_${tag.name.lowercase()}", tag.label, words(HelpBadges.tagMeaning(tag)))
            },
        ),
        CatalogGroup(
            id = "help_badges_plugins",
            title = words(R.string.help_badges_plugins),
            items = PluginTrustState.entries.map { state ->
                val (title, note) = trustWords(state)
                fact("help_trust_${state.name.lowercase()}", words(title), words(note))
            },
        ),
    )

    private fun trustWords(state: PluginTrustState): Pair<Int, Int> = when (state) {
        PluginTrustState.PENDING -> R.string.help_trust_pending to R.string.help_trust_pending_note
        PluginTrustState.APPROVED -> R.string.help_trust_approved to R.string.help_trust_approved_note
        PluginTrustState.DENIED -> R.string.help_trust_denied to R.string.help_trust_denied_note
    }

    private fun blocked(): List<CatalogGroup> = listOf(
        CatalogGroup(
            id = "help_blocked",
            title = null,
            items = listOf(
                TextBlockItem(id = "help_blocked_intro", text = words(R.string.help_blocked_intro)),
                link("help_block_plugin", words(R.string.help_block_plugin), R.string.help_block_plugin_note, Place.ID_PLUGINS),
                link("help_block_permission", words(R.string.help_block_permission), R.string.help_block_permission_note, GamingSettingsCatalog.PERMISSIONS_SCREEN_ID),
                link("help_block_risky", words(R.string.help_block_risky), R.string.help_block_risky_note, RiskyActionsCatalog.SCREEN_ID),
                link("help_block_metered", words(R.string.help_block_metered), R.string.help_block_metered_note, PluginJobsScreen.METERED_SCREEN_ID),
                fact("help_block_mode", words(R.string.help_block_mode), words(R.string.help_block_mode_note)),
                fact("help_block_sandbox", words(R.string.help_block_sandbox), words(R.string.help_block_sandbox_note)),
            ),
        ),
    )

    private fun buttons(): List<CatalogGroup> = listOf(
        CatalogGroup(
            id = "help_buttons",
            title = null,
            items = listOf(
                button(GamepadAction.A, R.string.help_button_a),
                button(GamepadAction.B, R.string.help_button_b),
                button(GamepadAction.X, R.string.help_button_x),
                button(GamepadAction.Y, R.string.help_button_y),
                button(GamepadAction.L2, R.string.help_button_l2),
                button(GamepadAction.SELECT, R.string.help_button_select),
                button(GamepadAction.START, R.string.help_button_start),
                button(GamepadAction.R2, R.string.help_button_r2),
                ActionItem(
                    id = "help_button_shoulders",
                    title = words(R.string.help_button_shoulders),
                    value = "${label(GamepadAction.L)} / ${label(GamepadAction.R)}",
                ),
            ),
        ),
    )

    private fun button(action: GamepadAction, meaning: Int) =
        ActionItem(id = "help_button_${action.name.lowercase()}", title = words(meaning), value = label(action))

    /** A paragraph under its own heading, shown whole: the text is the point, not a subtitle kept for the focus line. */
    private fun fact(id: String, title: String, note: String) = TextBlockItem(id = id, text = note, title = title)

    private fun link(id: String, title: String, summary: Int, screenId: String) =
        NestedScreenItem(id = id, title = title, subtitle = words(summary), registryId = screenId)
}
