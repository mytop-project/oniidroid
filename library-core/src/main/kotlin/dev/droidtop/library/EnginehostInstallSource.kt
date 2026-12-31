package dev.droidtop.library

import org.json.JSONObject

/** The official application download location is independent of the signed
 * Enginehost core's origin. Opening a release page does not install anything. */
class EnginehostInstallSource private constructor(val repository: String) {
    val releasesPage: String get() = "https://github.com/$repository/releases/latest"

    companion object {
        private const val REPOSITORY = "Enginehost-project/enginehost"
        private const val APK_ASSET = "^enginehost-latest\\.apk$"

        // Existing bundled/pinned databases used these exact former owners.
        // Normalize their moved application repository, never core identities.
        private val repositories = setOf(
            REPOSITORY.lowercase(), "droidtop/enginehost", "mytop-project/enginehost",
        )

        /**
         * The verified source for [engine]'s row, else the first verified row in [defs]. Every row's descriptor names
         * the same application (the Enginehost app, not a core), so Settings (no engine at all) and an engine whose row
         * lacks a descriptor (an older or partial database) get the one official page instead of a dead button.
         */
        fun of(defs: List<EngineDef>, engine: GameEngine?): EnginehostInstallSource? =
            defs.firstOrNull { engine != null && it.engine == engine }?.enginehostInstall
                ?: defs.firstNotNullOfOrNull { it.enginehostInstall }

        fun parse(engineRow: JSONObject): EnginehostInstallSource? {
            val runners = engineRow.optJSONObject("runners") ?: return null
            if (runners.opt("v") != 1) return null
            val install = runners.optJSONObject("enginehost")?.optJSONObject("install") ?: return null
            if (install.opt("v") != 1 || (install.opt("source") as? String).isNullOrBlank()) return null
            val sources = install.optJSONArray("sources") ?: return null
            for (i in 0 until sources.length()) {
                val source = sources.optJSONObject(i) ?: continue
                if (source.opt("kind") != "github" || source.opt("official") != true) continue
                val repo = source.opt("repo") as? String ?: continue
                if (repo.lowercase() !in repositories || source.opt("asset") != APK_ASSET) continue
                if (source.has("channel") && source.opt("channel") != "stable") continue
                return EnginehostInstallSource(REPOSITORY)
            }
            return null
        }
    }
}
