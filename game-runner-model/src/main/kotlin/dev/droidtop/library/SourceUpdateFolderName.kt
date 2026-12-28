package dev.droidtop.library

import java.io.File

/** The existing version-folder naming policy, with a check that a part keeps its identity. No disk access. */
object SourceUpdateFolderName {
    fun forVersion(name: String, version: String?): String? {
        val bare = version?.trim()?.removePrefix("v")?.removePrefix("V")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val raw = "${name.trim()} v$bare"
        val clean = raw.map { if (it in "/\\:*?\"<>|" || it.code < 32) ' ' else it }.joinToString("")
            .replace(Regex("\\s+"), " ").trim().trimEnd('.')
        return clean.takeIf { it.isNotEmpty() && clean.length <= 200 }
    }

    fun forInstall(gameName: String, version: String?, previous: File): String? {
        val segment = GameNaming.derive(previous.absolutePath).segment
        val scopedName = segment?.let { "$gameName - ${it.label}" } ?: gameName
        val name = forVersion(scopedName, version) ?: return null
        if (segment != null) {
            val parent = previous.parentFile ?: return null
            val placed = GameNaming.derive(File(parent, name).absolutePath)
            val placedSegment = placed.segment ?: return null
            if (GameNaming.segmentKey(placedSegment) != GameNaming.segmentKey(segment) ||
                GameNaming.nameKey(placed.name) != GameNaming.nameKey(gameName) || placed.version.isBlank()
            ) return null
        }
        return name
    }
}
