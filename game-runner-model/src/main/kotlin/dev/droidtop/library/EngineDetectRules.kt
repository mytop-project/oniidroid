package dev.droidtop.library

import java.io.File

data class DetectRule(val all: List<DetectCondition>) {
    /**
     * Whether this rule can be satisfied by evidence sitting in a
     * subdirectory the rule never names -- i.e. it proves "some engine
     * game is somewhere under here", not "THIS folder is the game root".
     *
     * Only the game-folder detector cares, and only to order its
     * own search (docs/SPEC.md 7e2b): a wrapper folder whose real
     * markers sit one level down must resolve to the inner folder, so a
     * subtree rule matching the outer folder must not pre-empt a
     * precise match on an actual subfolder. Classification itself is
     * unaffected -- engine classification still evaluates every
     * row in file order, which stays the sole precedence rule shared
     * with enginehost.
     */
    val readsUnnamedSubtree: Boolean = all.any { it.readsUnnamedSubtree }
}

/** See [DetectRule.readsUnnamedSubtree]. */
private val DetectCondition.readsUnnamedSubtree: Boolean
    get() = when (this) {
        is DetectCondition.AnyFileExtensionDeep -> maxDepth > 0
        // The code probes that search below the folder themselves --
        // GameEngineDetector.isUnity walks 3 folders deep. Every other
        // probe reads only the folder it is given, and an unknown probe
        // is treated as direct (it fails its rule anyway).
        is DetectCondition.Builtin -> name in SUBTREE_BUILTIN_PROBES
        else -> false
    }

private val SUBTREE_BUILTIN_PROBES = setOf("unity")

sealed interface DetectCondition {
    data class DirExists(val path: String) : DetectCondition
    data class FileExists(val path: String) : DetectCondition
    data class AnyFileNameContains(val value: String) : DetectCondition
    data class AnyFileExtension(val value: String) : DetectCondition
    data class AnyFileExtensionDeep(val value: String, val maxDepth: Int) : DetectCondition
    data class AnyFileNameIn(val values: Set<String>) : DetectCondition
    data class DirNamePrefixCount(val prefix: String, val min: Int) : DetectCondition
    data class FileHeadRegex(val path: String, val regex: Regex) : DetectCondition
    data class Builtin(val name: String) : DetectCondition
}

/**
 * Evaluates one [DetectRule] list against a real game folder. Pure and
 * context-free so the JVM unit tests exercise the exact shipped JSON.
 * [builtinProbe] resolves [DetectCondition.Builtin] names; an unknown
 * name fails its rule (soundness over optimism, same as the parser's
 * unknown-type handling).
 *
 * Every condition is answered from a [FolderListing], so a caller that asks
 * several rows about one folder passes ONE facts object and the folder is
 * read once, whatever the number of rows and conditions.
 */
object EngineDetectRules {
    private const val FILE_HEAD_BYTES = 4096

    /**
     * [atThisFolderOnly] asks the narrower question "is the evidence in
     * THIS folder", which is how a caller tells a rule that names its own
     * folder from one that only proves a game is somewhere below (see
     * [DetectRule.readsUnnamedSubtree]).
     *
     * It reaches the builtin probes and nothing else, deliberately. A
     * probe knows its own engine's root layout -- Unity's
     * `UnityPlayer.dll` sits beside the executable in the game's own
     * folder, so finding it at depth 0 IS that layout, not a hit from
     * below. [DetectCondition.AnyFileExtensionDeep] is the opposite case:
     * Ren'Py keeps its `.rpa`/`.rpyc` archives in the game's `game/`
     * subfolder by that engine's own layout, so a depth-0 match there
     * would name a payload folder rather than the game, and the
     * outermost-match rule is the right one for it. Its depth stays its
     * own either way.
     */
    fun matches(
        rules: List<DetectRule>,
        facts: FolderListing,
        builtinProbe: (String, FolderListing, Boolean) -> Boolean,
        atThisFolderOnly: Boolean = false,
    ): Boolean =
        rules.any { rule -> rule.all.all { condition -> holds(condition, facts, builtinProbe, atThisFolderOnly) } }

    private fun holds(
        condition: DetectCondition,
        facts: FolderListing,
        builtinProbe: (String, FolderListing, Boolean) -> Boolean,
        atThisFolderOnly: Boolean,
    ): Boolean =
        when (condition) {
            is DetectCondition.DirExists -> facts.hasPath(condition.path, folderWanted = true)
            is DetectCondition.FileExists -> facts.hasPath(condition.path, folderWanted = false)
            is DetectCondition.AnyFileNameContains ->
                facts.hasFile { it.lowercase().contains(condition.value) }
            is DetectCondition.AnyFileExtension ->
                facts.hasFile { it.substringAfterLast('.', "").lowercase() == condition.value }
            is DetectCondition.AnyFileExtensionDeep ->
                anyFileExtensionWithin(facts, condition.value, condition.maxDepth)
            is DetectCondition.AnyFileNameIn ->
                facts.hasFile { it.lowercase() in condition.values }
            is DetectCondition.DirNamePrefixCount ->
                facts.entryNames().count { it.lowercase().startsWith(condition.prefix) && facts.isFolder(it) } >= condition.min
            is DetectCondition.FileHeadRegex -> {
                // The name is the cheap test: a file the folder does not
                // list is never opened.
                facts.hasPath(condition.path, folderWanted = false) && runCatching {
                    val head = File(facts.folder, condition.path).inputStream().use { input ->
                        String(input.readHeadBytes(FILE_HEAD_BYTES), Charsets.ISO_8859_1)
                    }
                    condition.regex.containsMatchIn(head)
                }.getOrDefault(false)
            }
            is DetectCondition.Builtin -> builtinProbe(condition.name, facts, atThisFolderOnly)
        }

    /**
     * [DetectCondition.AnyFileExtensionDeep]: like AnyFileExtension but
     * descending [maxDepth] directory levels (maxDepth 0 = root only).
     * Depth-capped for the same reason Unity's builtin probe is: this
     * runs against every scanned folder, some of which are huge. Each
     * level is one listing, and a subfolder's kind is only asked when the
     * level above did not already answer.
     */
    private fun anyFileExtensionWithin(facts: FolderListing, extension: String, maxDepth: Int): Boolean {
        if (facts.hasFile { it.substringAfterLast('.', "").lowercase() == extension }) return true
        if (maxDepth <= 0) return false
        return facts.entryNames().any { facts.isFolder(it) && anyFileExtensionWithin(facts.child(it), extension, maxDepth - 1) }
    }
}
