package dev.droidtop.library

import java.util.UUID

/** Existing identity from the library's canonical game/claim/locator store, not inferred from a title. */
data class ExistingInstallIdentity(val gameUid: String, val approvedAliases: List<String>)

/** One existing version/copy. Entry key and physical location have different meanings. */
data class ExistingInstallLocator(
    val entryId: String,
    val physicalPath: String?,
    val registeredIdentity: ExistingInstallIdentity?,
    val segment: GameNaming.Segment?,
    val version: String,
    val mods: List<String> = emptyList(),
    val language: String? = null,
    val platforms: List<String> = emptyList(),
    val source: String? = null,
    val installed: Boolean,
)

data class InstallIdentityPreview(
    val displayTitle: String,
    val copies: List<ExistingInstallLocator>,
    /** No common identity is claimed while any copy is unknown or the existing UIDs differ. */
    val gameUid: String?,
    val duplicateEntryIds: Set<String>,
    val duplicatePhysicalPaths: Set<String>,
)

/** A proposed name only. It is not a filesystem reservation, installation or game identity assignment. */
data class NewInstallDirectory(
    val installId: UUID,
    val selectedRootId: String,
    val relativeDirectory: String,
    val displayTitle: String,
    val gameUid: String?,
    val segment: GameNaming.Segment?,
    val version: String,
    val mods: List<String>,
    val language: String?,
    val platforms: List<String>,
    val source: String?,
)

object InstallIdentityPlan {
    /** Preserve exact source locators and per-copy metadata, including unknown/contradictory identities. */
    fun preview(displayTitle: String, copies: List<ExistingInstallLocator>): InstallIdentityPreview {
        val commonUid = copies.map { it.registeredIdentity?.gameUid }.distinct().singleOrNull()
        return InstallIdentityPreview(
            displayTitle = displayTitle,
            copies = copies.toList(),
            gameUid = commonUid,
            duplicateEntryIds = copies.groupingBy { it.entryId }.eachCount().filterValues { it > 1 }.keys,
            duplicatePhysicalPaths = copies.mapNotNull { it.physicalPath }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys,
        )
    }

    /**
     * Plan an ID-based relative directory for a NEW copy. The caller supplies the already-selected root identity,
     * an independently minted install ID, observed sibling names and reserved IDs. It must atomically reserve
     * the directory without following links or clobbering any existing entry before executing an import.
     * No title, alias, version or provider pathname is interpolated into this directory name.
     */
    fun planNew(
        installId: UUID,
        selectedRootId: String,
        displayTitle: String,
        gameUid: String?,
        segment: GameNaming.Segment?,
        version: String,
        mods: List<String> = emptyList(),
        language: String? = null,
        platforms: List<String> = emptyList(),
        source: String? = null,
        occupiedSiblingNames: Set<String>,
        reservedInstallIds: Set<UUID>,
    ): NewInstallDirectory? {
        if (selectedRootId.isBlank() || displayTitle.isBlank() || installId.version() != 4 || installId.variant() != 2 || installId in reservedInstallIds) return null
        val directory = "install-$installId"
        // Also refuse case-only aliases: a cross-device target may use exFAT rather than a case-sensitive filesystem.
        if (occupiedSiblingNames.any { it.equals(directory, ignoreCase = true) }) return null
        return NewInstallDirectory(installId, selectedRootId, directory, displayTitle, gameUid, segment, version, mods.toList(), language, platforms.toList(), source)
    }
}
