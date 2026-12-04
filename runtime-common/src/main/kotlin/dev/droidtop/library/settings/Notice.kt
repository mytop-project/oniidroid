package dev.droidtop.library.settings

import android.content.Context

typealias Notice = dev.droidtop.lib.plugins.ui.Notice<Context>
typealias NoticeAction = dev.droidtop.lib.plugins.ui.NoticeAction<Context>
typealias NoticePlacement = dev.droidtop.lib.plugins.ui.NoticePlacement
typealias NoticePress = dev.droidtop.lib.plugins.ui.NoticePress
typealias NoticeTone = dev.droidtop.lib.plugins.ui.NoticeTone
typealias StatusMark = dev.droidtop.lib.plugins.ui.StatusMark

/**
 * A [Notice] as a catalog row (docs/SPEC.md 7k, "Notices"): every settings
 * renderer draws it as the one notice card, in the [placement] it asks for.
 * Its subtitle is the body, so settings search and the Info sheet read the
 * same words the card shows.
 */
class NoticeItem(
    override val id: String,
    val notice: Notice,
    val placement: NoticePlacement = NoticePlacement.Row,
    /**
     * A screen the notice's action opens in the same surface, as a [NestedScreenItem] would (a plugin notice whose
     * action is a `view`, a "not allowed" notice opening Permissions). When set, the action's [NoticeAction.run] is
     * not called; the label still names the press.
     */
    val opens: CatalogScreen? = null,
) : CatalogItem {
    override val title: String get() = notice.title
    override val subtitle: String? get() = notice.body
}
