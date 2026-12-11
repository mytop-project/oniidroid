package dev.droidtop.library.integrations

import dev.droidtop.library.UpdateSources
import dev.droidtop.pluginhost.PluginReply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A source's `check` reply (docs/plugin-api.md 3 A6, `library.updates`: `check {ids}` -> `{answers: [{id, version?,
 * url?, gone?}]}`), read as a plugin's reply text is read, through [PluginReply.parse]. Folder-game updates rely on it
 * (UI review 2026-12-11 item 17).
 */
class PluginUpdateSourcesCheckTest {
    private val asked = listOf("18978", "77", "5")

    private fun answers(reply: String) = PluginUpdateSources.checkAnswers("threads", asked, PluginReply.parse(reply))

    private fun fails(reply: PluginReply?): String? = runCatching { PluginUpdateSources.checkAnswers("threads", asked, reply) }
        .exceptionOrNull()?.also { assertTrue(it is java.io.IOException) }?.message

    @Test
    fun `an ok reply gives each asked id its version and link, or gone`() {
        val read = answers(
            """{"ok":true,"data":{"answers":[
                {"id":"18978","version":" v0.6 ","url":"https://example.com/threads/18978/"},
                {"id":"77","gone":true},
                {"id":"5","version":"","url":null}
            ]}}""",
        )
        assertEquals(UpdateSources.Answer.Version("v0.6", "https://example.com/threads/18978/"), read["18978"])
        assertEquals(UpdateSources.Answer.Gone, read["77"])
        // Empty or null fields are no answer for that field, not an empty version.
        assertEquals(UpdateSources.Answer.Version(null, null), read["5"])
    }

    @Test
    fun `an id left out keeps its last answer, and one never asked is not taken`() {
        val read = answers("""{"ok":true,"data":{"answers":[{"id":"18978","version":"1.0"},{"id":"999","version":"2.0"},"not a row"]}}""")
        assertEquals(setOf("18978"), read.keys)
    }

    @Test
    fun `an id answered two different ways is dropped, and the same answer twice is kept`() {
        val read = answers(
            """{"ok":true,"data":{"answers":[
                {"id":"18978","version":"0.6"},
                {"id":"18978","version":"0.7"},
                {"id":"18978","version":"0.6"},
                {"id":"77","version":"1.0"},
                {"id":"77","version":"1.0"},
                {"id":"5","version":"1.0"},
                {"id":"5","gone":true}
            ]}}""",
        )
        assertEquals(mapOf<String, UpdateSources.Answer>("77" to UpdateSources.Answer.Version("1.0", null)), read)
    }

    @Test
    fun `no answers list, a failed reply or no reply is a failed check, never an empty one`() {
        assertEquals("The source did not return an update results list", fails(PluginReply.parse("""{"ok":true,"data":{}}""")))
        assertEquals("The source did not return an update results list", fails(PluginReply.parse("""{"ok":true,"data":{"answers":{}}}""")))
        assertEquals("The source threads is not installed or not running", fails(null))
        assertEquals("the site is down", fails(PluginReply.parse("""{"ok":false,"error":{"code":"FAILED","message":"the site is down"}}""")))
        // An empty list is an answer: nothing new for any of them.
        assertTrue(answers("""{"ok":true,"data":{"answers":[]}}""").isEmpty())
    }
}
