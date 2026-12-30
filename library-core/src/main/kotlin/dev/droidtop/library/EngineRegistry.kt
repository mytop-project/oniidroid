package dev.droidtop.library

import org.json.JSONObject

/**
 * The engine REGISTRY model + parser for engines-database.json v4 (docs/
 * SPEC.md §7e2b, direction 2026-08-31: detection, launch routing, and
 * enginehost vocabulary all live in the database so new engines and
 * contexts ship as a data update, not an app rebuild).
 *
 * A row's detection is an ordered list of [DetectRule]s: rules OR each
 * other, the conditions inside one rule AND together, and the first
 * engine in FILE ORDER with a matching rule wins. Byte-magic probes
 * JSON cannot express (Godot's GDPC trailer, Unity's depth-limited
 * player search, the HTML root-page probe) stay code, referenced by name
 * through [DetectCondition.Builtin] -- the database still decides
 * whether and where they apply.
 */
data class EngineDef(
    val id: String,
    /**
     * The compiled-in engine this row maps to, or null for a row this
     * app version doesn't know yet (a future database against an older
     * app). Null rows still parse -- they are skipped at detection time
     * rather than failing the whole registry.
     */
    val engine: GameEngine?,
    val detect: List<DetectRule>,
    val strategies: List<GameLaunchStrategy>,
    val enginehost: EnginehostTarget?,
    /** The row's optional `saves` object: where the engine keeps a game's saves (docs/SPEC.md 7o "Saves"). */
    val saves: dev.droidtop.library.saves.EngineSaves? = null,
    val enginehostInstall: EnginehostInstallSource? = null,
)

object EngineRegistryParser {

    /** The database's engine ids to this app's compiled-in engines. */
    val ENGINE_IDS: Map<String, GameEngine> = mapOf(
        "renpy" to GameEngine.RENPY,
        "rpgmaker-mv" to GameEngine.RPG_MAKER_MV,
        "rpgmaker-mz" to GameEngine.RPG_MAKER_MZ,
        "rpgmaker-vxace" to GameEngine.RPG_MAKER_VX_ACE,
        "rpgmaker-vx" to GameEngine.RPG_MAKER_VX,
        "rpgmaker-xp" to GameEngine.RPG_MAKER_XP,
        "rpgmaker-2000-2003" to GameEngine.RPG_MAKER_2000_2003,
        "kirikiri" to GameEngine.KIRIKIRI,
        "august" to GameEngine.AUGUST,
        "buriko" to GameEngine.BURIKO,
        "catsystem2" to GameEngine.CATSYSTEM2,
        "cmvs" to GameEngine.CMVS,
        // Generation-specific CMVS rows (v5): same compiled engine, but
        // the row carries the ps3/ps2 context enginehost needs.
        "cmvs-ps3" to GameEngine.CMVS,
        "cmvs-ps2" to GameEngine.CMVS,
        "flash-air" to GameEngine.FLASH_AIR,
        "html" to GameEngine.HTML,
        // The same row's pre-rename id, so an older database (or a
        // user's pinned copy) still resolves to the same engine.
        "twine" to GameEngine.HTML,
        "godot" to GameEngine.GODOT,
        // Late compiled-files fallback row (v5) -- same engine, looser
        // evidence, deliberately ordered after every richer signature.
        "renpy-fallback" to GameEngine.RENPY,
        "unreal" to GameEngine.UNREAL,
        "unity" to GameEngine.UNITY,
        "love2d" to GameEngine.LOVE2D,
        "ags" to GameEngine.AGS,
    )

    /**
     * Parses a v4 registry. Throws on structural garbage (the caller's
     * validate-before-replace contract); an individual unknown condition
     * type or engine id is skipped, never fatal, so a NEWER database
     * still loads on an older app.
     */
    fun parse(text: String): List<EngineDef> {
        val engines = JSONObject(text).getJSONArray("engines")
        val result = ArrayList<EngineDef>(engines.length())
        for (i in 0 until engines.length()) {
            val row = engines.getJSONObject(i)
            val id = row.getString("id")
            result += EngineDef(
                id = id,
                engine = ENGINE_IDS[id],
                detect = parseDetect(row),
                strategies = parseStrategies(row),
                enginehost = parseEnginehost(row),
                saves = dev.droidtop.library.saves.EngineSaves.parse(row.optJSONObject("saves")),
                enginehostInstall = EnginehostInstallSource.parse(row),
            )
        }
        return result
    }

    private fun parseDetect(row: JSONObject): List<DetectRule> {
        val detect = row.optJSONArray("detect") ?: return emptyList()
        val rules = ArrayList<DetectRule>(detect.length())
        for (i in 0 until detect.length()) {
            val all = detect.getJSONObject(i).getJSONArray("all")
            val conditions = ArrayList<DetectCondition>(all.length())
            var unknown = false
            for (j in 0 until all.length()) {
                val c = all.getJSONObject(j)
                val parsed: DetectCondition? = when (c.getString("type")) {
                    "dirExists" -> DetectCondition.DirExists(c.getString("path"))
                    "fileExists" -> DetectCondition.FileExists(c.getString("path"))
                    "anyFileNameContains" -> DetectCondition.AnyFileNameContains(c.getString("value").lowercase())
                    "anyFileExtension" -> DetectCondition.AnyFileExtension(c.getString("value").lowercase())
                    "anyFileExtensionDeep" -> DetectCondition.AnyFileExtensionDeep(c.getString("value").lowercase(), c.getInt("maxDepth"))
                    "anyFileNameIn" -> DetectCondition.AnyFileNameIn(
                        buildSet {
                            val values = c.getJSONArray("values")
                            for (k in 0 until values.length()) add(values.getString(k).lowercase())
                        },
                    )
                    "dirNamePrefixCount" -> DetectCondition.DirNamePrefixCount(c.getString("prefix").lowercase(), c.getInt("min"))
                    "fileHeadRegex" -> DetectCondition.FileHeadRegex(
                        c.getString("path"),
                        Regex(c.getString("regex"), RegexOption.IGNORE_CASE),
                    )
                    "builtin" -> DetectCondition.Builtin(c.getString("name"))
                    // A future condition type this app doesn't know: the
                    // RULE cannot be evaluated soundly, so the whole rule
                    // is dropped (never "condition ignored, rule matches
                    // anyway" -- that would misdetect).
                    else -> null
                }
                if (parsed == null) {
                    unknown = true
                    break
                }
                conditions += parsed
            }
            if (!unknown && conditions.isNotEmpty()) rules += DetectRule(conditions)
        }
        return rules
    }

    private fun parseStrategies(row: JSONObject): List<GameLaunchStrategy> {
        val strategies = row.optJSONArray("strategies") ?: return emptyList()
        return buildList {
            for (i in 0 until strategies.length()) {
                runCatching { GameLaunchStrategy.valueOf(strategies.getString(i)) }.getOrNull()?.let(::add)
            }
        }
    }

    private fun parseEnginehost(row: JSONObject): EnginehostTarget? {
        val eh = row.optJSONObject("enginehost") ?: return null
        val extras = eh.optJSONObject("extras")?.let { json ->
            buildMap { json.keys().forEach { key -> put(key, json.getString(key)) } }
        } ?: emptyMap()
        return EnginehostTarget(
            engine = eh.getString("family"),
            engineContext = if (eh.isNull("context")) null else eh.getString("context"),
            runtimeRequirements = extras,
            versionSelectorFallback = eh.optString("versionSelectorFallback").ifEmpty { null },
        )
    }
}
