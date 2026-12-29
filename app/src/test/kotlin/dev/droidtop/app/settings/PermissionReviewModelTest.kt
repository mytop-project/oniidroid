package dev.droidtop.app.settings

import dev.droidtop.library.settings.CatalogLayout
import dev.droidtop.library.integrations.AcquireContentSources
import dev.droidtop.pluginhost.GrantState
import dev.droidtop.pluginhost.PermissionTier
import dev.droidtop.pluginhost.PluginGrants
import dev.droidtop.pluginhost.PluginRecord
import dev.droidtop.pluginhost.PluginManifest
import dev.droidtop.pluginhost.PluginKind
import dev.droidtop.pluginhost.PluginTrustState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionReviewModelTest {
    @Test fun configuredChoiceIsNotPresentedAsEffectiveAccessWhenPluginIsOff() {
        val row = PermissionRow("fixture", "Read synthetic data", "fixture", PermissionTier.DANGEROUS, GrantState.GRANTED)
        val projection = permissionReviewPresentation(row, PluginGrants.Snapshot(states = mapOf("fixture" to GrantState.GRANTED)), "Plugin is turned off.")
        assertEquals("Unavailable", projection.effective)
        assertEquals("Saved choice", projection.savedChoice)
        assertEquals("Plugin is turned off.", projection.explanation)
    }

    @Test fun manifestDefaultIsNotAnExplicitGrantAndNewPermissionRemainsAskFirst() {
        val row = PermissionRow("fixture", "Read synthetic data", null, PermissionTier.DANGEROUS, GrantState.ASK)
        val default = permissionReviewPresentation(row, PluginGrants.Snapshot(), null)
        assertEquals("Ask first", default.effective)
        assertEquals("Default for this declared access", default.savedChoice)
        val updated = permissionReviewPresentation(row, PluginGrants.Snapshot(states = mapOf("fixture" to GrantState.ASK), fresh = setOf("fixture")), null)
        assertEquals("New access from an update", updated.savedChoice)
        assertTrue(updated.explanation!!.contains("nothing is granted"))
    }

    @Test fun fullAccessBrokerChoiceIsNotClaimedAsContainment() {
        val row = PermissionRow("fixture", "Read synthetic data", null, PermissionTier.DANGEROUS, GrantState.DENIED)
        val projection = permissionReviewPresentation(row, PluginGrants.Snapshot(states = mapOf("fixture" to GrantState.DENIED)), null, fullAccess = true)
        assertEquals("Blocked by broker", projection.effective)
        assertTrue(projection.explanation!!.contains("may bypass broker restrictions"))
        val corrupt = permissionReviewPresentation(row, PluginGrants.Snapshot(corrupt = true), null)
        assertEquals("Unavailable", corrupt.effective)
    }

    @Test fun approvalOrPackageReplacementWithdrawsOldPermissionReview() {
        val manifest = PluginManifest(id = "synthetic.plugin", origin = "synthetic", label = "Synthetic",
            description = null, version = "1", kind = PluginKind.NATIVE_BUNDLE, capabilities = emptySet(),
            contractVersion = 2, requestsRoot = false, abis = emptySet(), entryClass = "fixture.Plugin",
            payload = emptyList())
        val reviewed = PluginRecord(manifest, "a".repeat(64), "b".repeat(64),
            PluginTrustState.APPROVED, enabled = true, rootApproved = false, disabledReason = null)
        assertTrue(samePermissionReview(reviewed, reviewed))
        assertFalse(samePermissionReview(reviewed, reviewed.copy(archiveDigest = "c".repeat(64))))
        assertFalse(samePermissionReview(reviewed, reviewed.copy(approvedKeySha256 = "d".repeat(64))))
        assertFalse(samePermissionReview(reviewed, reviewed.copy(trust = PluginTrustState.PENDING)))
        assertFalse(samePermissionReview(reviewed, reviewed.copy(trust = PluginTrustState.DENIED)))
    }

    @Test fun actualPluginDeepLinksChooseFullReviewLayout() {
        val root = AppSettingsCatalogs.pluginsScreen()
        val review = root.forDeepLink!!(AcquireContentSources.PERMISSIONS_LINK)
        val editor = root.forDeepLink!!(AcquireContentSources.PERMISSIONS_LINK + "synthetic.plugin")
        assertEquals(dev.droidtop.library.settings.GamingSettingsCatalog.PERMISSIONS_SCREEN_ID, review.id)
        assertEquals(editor.id, review.forDeepLink!!("synthetic.plugin").id)
        assertEquals(CatalogLayout.PERMISSION_REVIEW, review.layout)
        assertEquals(CatalogLayout.PERMISSION_REVIEW, editor.layout)
    }
}
