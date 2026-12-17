package dev.droidtop.library.integrations

import android.content.Context
import dev.droidtop.pluginhost.PluginErrorCode
import dev.droidtop.pluginhost.PluginRecord
import dev.droidtop.pluginhost.PluginWebAccount
import dev.droidtop.pluginhost.SourceFailures
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What each source last needed of the person in its site: a sign-in or a browser check (the UI review, owner,
 * 2026-12-11). A search of the saved lists calls no source, so without this a source that wanted a sign-in on its last
 * live answer was listed as searched with no word of why it found nothing, and its own page said only "stopped".
 * Kept in memory for the process, by plugin id: set by each live answer ([PluginGameSource]), cleared by the next
 * answer that worked and by a sign-in that was kept ([open]). Reading it is a map lookup, safe on the main thread.
 */
object SourceAccess {
    private val needs = ConcurrentHashMap<String, PluginWebAccount.Need>()

    /** What the source with plugin id [pluginId] last needed, or null when its last answer needed nothing. */
    fun of(pluginId: String): PluginWebAccount.Need? = needs[pluginId]

    /** [of] for a search's source: null for a source that is not a plugin. */
    fun of(source: GameSourceProvider): PluginWebAccount.Need? = recordOf(source)?.let { needs[it.manifest.id] }

    /** The plugin behind a search's source, when it is one. */
    fun recordOf(source: GameSourceProvider): PluginRecord? = (source as? PluginGameSource)?.source?.record

    /** Remembers what [pluginId]'s latest answer needed; null forgets it. */
    fun note(pluginId: String, need: PluginWebAccount.Need?) {
        if (need == null) needs.remove(pluginId) else needs[pluginId] = need
    }

    /**
     * What a failed answer asks of the person, by its code first (SIGN_IN_REQUIRED, BROWSER_CHECK_REQUIRED), else
     * droidtop's own browser-check refusal handed back inside the source's own words (mytop-project/tracker#881).
     */
    fun accessOf(code: PluginErrorCode?, message: String?): PluginWebAccount.Need? = when (code) {
        PluginErrorCode.SIGN_IN_REQUIRED -> PluginWebAccount.Need.SIGN_IN
        PluginErrorCode.BROWSER_CHECK_REQUIRED -> PluginWebAccount.Need.BROWSER_CHECK
        else -> PluginWebAccount.Need.BROWSER_CHECK.takeIf { SourceFailures.plain(message) == SourceFailures.NEEDS_BROWSER_CHECK }
    }

    /** The search's sentence for [need]: "Sign in to search here", "The site checks the browser first". */
    fun sentence(need: PluginWebAccount.Need): String = when (need) {
        PluginWebAccount.Need.SIGN_IN -> SourceFailures.NEEDS_SIGN_IN
        PluginWebAccount.Need.BROWSER_CHECK -> SourceFailures.NEEDS_BROWSER_CHECK
    }

    /** The code [need] stands for, so a page words it as the source's own reply would be ([dev.droidtop.pluginhost.PluginFailureWords]). */
    fun codeOf(need: PluginWebAccount.Need): PluginErrorCode = when (need) {
        PluginWebAccount.Need.SIGN_IN -> PluginErrorCode.SIGN_IN_REQUIRED
        PluginWebAccount.Need.BROWSER_CHECK -> PluginErrorCode.BROWSER_CHECK_REQUIRED
    }

    /**
     * Whether droidtop can open [record]'s site for a sign-in or a check: it declared one. With none, the sign-in is
     * the plugin's own (its page in Plugins, or its own app), and the search says so instead of offering Try again.
     */
    fun siteKnown(record: PluginRecord?): Boolean = record != null && PluginWebAccount.checkUrl(record) != null

    /**
     * The site's page for [need] in [record]'s session ([PluginWebAccount.open]), off the main thread. A kept sign-in
     * forgets what the source needed and tells the plugin it is signed in. Returns whether a session was kept.
     */
    suspend fun open(context: Context, record: PluginRecord, need: PluginWebAccount.Need): Boolean {
        val kept = withContext(Dispatchers.IO) { PluginWebAccount.open(context, record, need) }
        if (kept) {
            note(record.manifest.id, null)
            if (need == PluginWebAccount.Need.SIGN_IN) notifyWebSignedIn(context, record)
        }
        return kept
    }
}
