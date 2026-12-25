package dev.droidtop.library.integrations

import dev.droidtop.library.settings.ActionItem
import dev.droidtop.library.settings.AsyncActionItem
import dev.droidtop.library.settings.TextBlockItem
import dev.droidtop.library.settings.WordsForTests
import dev.droidtop.pluginhost.UserOriginKey
import dev.droidtop.pluginhost.UserOriginKeys
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The same catalog proposal rows rendered by each shell. No catalog is fetched or accepted. */
class PluginCatalogReviewCopyTest {
    @Before fun installWords() = WordsForTests.install()

    private fun key(): String = Base64.getEncoder().encodeToString(
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair().public.encoded,
    )

    @Test fun `unsigned and verified catalog signatures are clearly distinguished`() {
        val published = key()
        val existing = key()
        val proposal = PluginCatalog.Proposal(
            indexUrl = "https://example.invalid/index.json",
            text = "",
            info = PluginCatalogInfo("example/catalog", "Test catalog", null, "unofficial", published),
            disclaimer = PluginCatalogDisclaimer(1, "Read this synthetic notice."),
            signed = false,
            origins = listOf(
                PluginCatalog.ProposedOrigin("new", published, null),
                PluginCatalog.ProposedOrigin("same", published, UserOriginKey("same", published, null)),
                PluginCatalog.ProposedOrigin("changed", published, UserOriginKey("changed", existing, null)),
                PluginCatalog.ProposedOrigin("missing", null, null),
            ),
        )
        val unsigned = PluginCatalogScreen.proposalGroup(proposal)
        val signed = PluginCatalogScreen.proposalGroup(proposal.copy(signed = true))
        fun item(group: dev.droidtop.library.settings.CatalogGroup, id: String) =
            group.items.single { it.id == id } as ActionItem
        assertEquals("Unsigned", item(unsigned, "plugins_catalogs_proposal_signed").value)
        assertEquals("Verified", item(signed, "plugins_catalogs_proposal_signed").value)
        assertTrue(item(signed, "plugins_catalogs_proposal_signed").subtitle.orEmpty().contains("published key"))
        val new = item(unsigned, "plugins_catalogs_proposal_origin_new")
        assertEquals(UserOriginKeys.fingerprint(published), new.value)
        assertTrue(new.subtitle.orEmpty().contains("trust this new key"))
        assertTrue(item(unsigned, "plugins_catalogs_proposal_origin_same").subtitle.orEmpty().contains("already trust"))
        assertTrue(item(unsigned, "plugins_catalogs_proposal_origin_changed").subtitle.orEmpty().contains(UserOriginKeys.fingerprint(existing)!!))
        assertTrue(item(unsigned, "plugins_catalogs_proposal_origin_missing").subtitle.orEmpty().contains("No usable key"))
        val accept = unsigned.items.single { it.id == "plugins_catalogs_proposal_accept" } as AsyncActionItem
        val notice = unsigned.items.filterIsInstance<TextBlockItem>().last()
        assertNotNull(accept.gate)
        assertEquals(notice.gate, accept.gate)
        assertTrue(accept.confirmTitle.orEmpty().contains("trust its 1 publisher"))
        assertEquals("Adding the catalog does not approve its plugins.", accept.subtitle)
    }
}
