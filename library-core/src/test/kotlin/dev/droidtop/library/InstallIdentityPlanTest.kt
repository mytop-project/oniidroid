package dev.droidtop.library

import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class InstallIdentityPlanTest {
    private val uid = ExistingInstallIdentity("existing-uid", listOf("old-title"))
    private val id = UUID.fromString("12345678-1234-4234-9234-123456789012")
    private fun copy(entry: String, path: String?, part: Int, version: String, mods: List<String> = emptyList(), identity: ExistingInstallIdentity? = uid) =
        ExistingInstallLocator(entry, path, identity, GameNaming.Segment("Part $part", part), version, mods = mods, installed = true)

    @Test fun `multipart versions and variants preserve exact existing roots and aliases`() {
        val copies = listOf(
            copy("entry-1", "/synthetic/Series/Part_1/v1", 1, "1"),
            copy("entry-2", "/synthetic/Series/Part_2/v2", 2, "2"),
            copy("entry-3", "/synthetic/Series/Part_2/v2-modded", 2, "2", listOf("mod"))
        )
        val result = InstallIdentityPlan.preview("Full display title", copies)
        assertEquals(copies, result.copies)
        assertEquals("existing-uid", result.gameUid)
        assertEquals(listOf("old-title"), result.copies.first().registeredIdentity?.approvedAliases)
        assertEquals("Full display title", result.displayTitle)
        assertTrue(result.duplicateEntryIds.isEmpty())
        assertTrue(result.duplicatePhysicalPaths.isEmpty())
    }

    @Test fun `same displayed name never invents common identity`() {
        val first = copy("a", "/synthetic/Same Title", 1, "1")
        val different = copy("b", "/synthetic/Other/Same Title", 1, "1", identity = ExistingInstallIdentity("other", emptyList()))
        assertNull(InstallIdentityPlan.preview("Same Title", listOf(first, different)).gameUid)
        assertNull(InstallIdentityPlan.preview("Same Title", listOf(first, different.copy(registeredIdentity = null))).gameUid)
    }

    @Test fun `duplicate entry or physical locator is reported rather than silently deduplicated`() {
        val first = copy("a", "/synthetic/Target", 1, "1")
        val duplicate = copy("a", "/synthetic/Target", 2, "2")
        val result = InstallIdentityPlan.preview("Series", listOf(first, duplicate))
        assertEquals(setOf("a"), result.duplicateEntryIds)
        assertEquals(setOf("/synthetic/Target"), result.duplicatePhysicalPaths)
        assertEquals(2, result.copies.size)
    }

    @Test fun `new directory is stable independently of title version segment and mod strings`() {
        fun plan(title: String, version: String) = InstallIdentityPlan.planNew(id, "selected-root", title, "game", GameNaming.Segment("Part 2", 2), version,
            mods = listOf("../mod"), occupiedSiblingNames = emptySet(), reservedInstallIds = emptySet())
        val first = plan("Title / ../ dangerous chars", "1")!!
        val changed = plan("Renamed", "2")!!
        assertEquals("install-$id", first.relativeDirectory)
        assertEquals(first.relativeDirectory, changed.relativeDirectory)
        assertNotEquals(first.displayTitle, changed.displayTitle)
        assertEquals("selected-root", first.selectedRootId)
    }

    @Test fun `any collision even case-folded or already reserved refuses the new name`() {
        assertNull(InstallIdentityPlan.planNew(id, "root", "title", null, null, "1",
            occupiedSiblingNames = setOf("INSTALL-$id"), reservedInstallIds = emptySet()))
        assertNull(InstallIdentityPlan.planNew(id, "root", "title", null, null, "1",
            occupiedSiblingNames = emptySet(), reservedInstallIds = setOf(id)))
        assertNull(InstallIdentityPlan.planNew(id, "", "title", null, null, "1",
            occupiedSiblingNames = emptySet(), reservedInstallIds = emptySet()))
    }
}
