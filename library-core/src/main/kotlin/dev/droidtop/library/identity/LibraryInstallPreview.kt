package dev.droidtop.library.identity

import android.content.Context
import dev.droidtop.library.ExistingInstallLocator
import dev.droidtop.library.GameNaming
import dev.droidtop.library.GameVersion
import dev.droidtop.library.InstallIdentityPlan
import dev.droidtop.library.InstallIdentityPreview
import dev.droidtop.library.LibraryGameGroup
import dev.droidtop.library.groupingPath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Read-only preview of the existing library, layered over its real UID, locator and version/copy model. */
object LibraryInstallPreview {
    suspend fun read(context: Context, group: LibraryGameGroup): InstallIdentityPreview = withContext(Dispatchers.IO) {
        val identity = LibraryIdentities.of(context)
        suspend fun fromVersions(segment: GameNaming.Segment?, versions: List<GameVersion>): List<ExistingInstallLocator> {
            val rows = ArrayList<ExistingInstallLocator>()
            for (version in versions) {
                for (copy in version.copies) {
                    val entry = group.entriesByPath[copy.path]
                    rows += ExistingInstallLocator(
                        entryId = copy.path,
                        physicalPath = entry?.groupingPath(),
                        registeredIdentity = identity.existingInstallIdentity(GameIdentities.THIS_DEVICE, copy.path),
                        segment = segment,
                        version = version.version,
                        mods = copy.mods,
                        language = copy.language,
                        platforms = copy.platforms,
                        source = copy.source,
                        installed = copy.installed && entry != null && !entry.missing,
                    )
                }
            }
            return rows
        }
        val rows = fromVersions(null, group.game.versions).toMutableList()
        for (segment in group.game.segments) {
            rows += fromVersions(GameNaming.Segment(segment.label, segment.order), segment.versions)
        }
        InstallIdentityPlan.preview(group.game.name, rows)
    }
}
