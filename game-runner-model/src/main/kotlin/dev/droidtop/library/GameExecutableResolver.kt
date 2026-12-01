package dev.droidtop.library

import java.io.File

/**
 * Picks the file a PC launch strategy should actually run out of a game
 * folder. droidtop's engine detection proves an engine is *present*; it
 * never had to name the launchable file, because nothing consumed one
 * until the runtimes were wired up.
 *
 * Deliberately conservative -- it returns null rather than guessing when
 * a folder has several equally plausible candidates, so the caller can
 * say "several executables here, pick one" instead of silently starting
 * the wrong thing (a patcher, an uninstaller, a crash reporter).
 */
object GameExecutableResolver {

    // Which programs sit beside a game's own executable and must never be
    // mistaken for it is [PcFolderClassifier]'s answer (docs/SPEC.md 7n):
    // one list, shared with the page's alternatives, not a prefix list here.

    /**
     * Whether [gameRoot] directly holds anything runnable at all --
     * "is this folder a PC game" rather than "which file do I run",
     * which is what the PC folder scanner needs and what [windowsExecutable]
     * deliberately will not answer: a folder with three equally
     * plausible `.exe` files IS a game, it just cannot be launched
     * without the user naming one.
     */
    fun hasExecutable(gameRoot: File): Boolean =
        // One listing, not four: both walks ask this of every folder
        // they touch, and a directory listing over a slow share is the
        // expensive part of a scan.
        (gameRoot.listFiles() ?: emptyArray()).any { it.isFile && isProgram(it) }

    /**
     * [hasExecutable] for a caller that holds the folder's [FolderListing]:
     * only a name that could be a program (a program extension, or none) is
     * `stat`ed, and the kinds are kept for the rules asked after it.
     */
    fun hasExecutable(facts: FolderListing): Boolean =
        facts.entryNames().any { name ->
            val extension = name.substringAfterLast('.', "").lowercase()
            (extension == "exe" || extension == "sh" || extension in LINUX_ELF_EXTENSIONS || extension.isEmpty()) &&
                facts.isFile(name) && isProgram(File(facts.folder, name))
        }

    /**
     * Whether [file], a plain file, is a program a game folder can hold:
     * the one test [hasExecutable] and the PC folder scanner's own listing share,
     * so a scan that already has a folder's entries in hand does not list
     * the folder a second time to ask it. Installers, uninstallers,
     * redistributables and crash handlers are not ([PcFolderClassifier]).
     * The name is read first and the execute bit only for a name with no
     * extension: that is a `stat` more, which is the expensive part.
     */
    fun isProgram(file: File): Boolean {
        val extension = file.extension.lowercase()
        val program = extension == "exe" ||
            extension == "sh" ||
            extension in LINUX_ELF_EXTENSIONS ||
            (extension.isEmpty() && file.canExecute())
        return program && !PcFolderClassifier.roleOf(file.name).collapsed
    }

    /** Whether a folder can offer Wine, including folders that need a manual executable choice. */
    fun hasWindowsCandidate(gameRoot: File): Boolean =
        if (gameRoot.isFile) {
            gameRoot.extension.equals("exe", ignoreCase = true)
        } else {
            candidates(gameRoot) { it.extension.equals("exe", ignoreCase = true) }.isNotEmpty() ||
                PcFolderClassifier.read(gameRoot).any { it.extension == "exe" && !PcFolderClassifier.roleOf(it.path).collapsed }
        }

    fun windowsExecutable(gameRoot: File): File? {
        val top = candidates(gameRoot) { it.extension.equals("exe", ignoreCase = true) }
        if (top.isNotEmpty()) return pickOne(top, gameRoot)
        // Nothing runnable at the top: the `Game/Binaries/Win64/Game.exe`
        // and `bin/` payload shapes. The classifier reads a bounded listing
        // and takes the shallowest program that is the game.
        val listed = PcFolderClassifier.read(gameRoot).filter { it.extension == "exe" }
        val main = PcFolderClassifier.classify(listed, gameRoot.name).main ?: return null
        return File(gameRoot, main)
    }

    /**
     * A native Linux launcher, in the order the real shapes should win:
     *
     * 1. `<GameName>.sh` -- Ren'Py and most engines that ship a Linux
     *    build put a shell wrapper beside the Windows `.exe`, and when
     *    one exists it is the entry point the build intends (it sets up
     *    the environment before exec'ing the ELF next to it).
     * 2. `<GameName>.x86_64` / `<GameName>.x86` -- the conventional
     *    extension for a bare Linux ELF launcher, and the shape this
     *    resolver used to miss entirely. Nothing engine-specific: it is
     *    what Godot's Linux export template produces (see
     *    the GDPC engine probe, which already knew these
     *    two extensions) and what most other exporters emit for a
     *    64-bit Linux build. Deliberately NOT gated on [File.canExecute]:
     *    the games live on removable storage, and exFAT/FAT32 carry no
     *    execute bit at all, so requiring one would reject every real
     *    SD-card install.
     * 3. An extensionless executable -- the remaining real shape, and the
     *    only one where the execute bit is the only evidence the file is
     *    a program rather than a data blob, so it stays required there.
     */
    fun linuxExecutable(gameRoot: File): File? {
        val shell = candidates(gameRoot) { it.extension.equals("sh", ignoreCase = true) }
        if (shell.isNotEmpty()) return pickOne(shell, gameRoot)
        val elf = candidates(gameRoot) { it.extension.lowercase() in LINUX_ELF_EXTENSIONS }
        if (elf.isNotEmpty()) return pickOne(elf, gameRoot)
        return pickOne(candidates(gameRoot) { it.extension.isEmpty() && it.canExecute() }, gameRoot)
    }

    /** Conventional extensions for a native Linux ELF launcher. */
    private val LINUX_ELF_EXTENSIONS = setOf("x86_64", "x86", "aarch64", "arm64")

    fun hasLinuxElfExtension(extension: String): Boolean = extension.lowercase() in LINUX_ELF_EXTENSIONS

    private fun candidates(gameRoot: File, matches: (File) -> Boolean): List<File> =
        (gameRoot.listFiles() ?: emptyArray())
            .filter { it.isFile && matches(it) }
            .filterNot { file -> PcFolderClassifier.roleOf(file.name).collapsed }

    /**
     * The one of [candidates] that is the game, or null when nothing says
     * which: [PcFolderClassifier.classify]'s answer (one program wins
     * outright; several are told apart by the folder's own title, else
     * none is guessed).
     */
    private fun pickOne(candidates: List<File>, gameRoot: File): File? {
        if (candidates.isEmpty()) return null
        val main = PcFolderClassifier.classify(candidates.map { ListedFile(it.name, it.length()) }, gameRoot.name).main
        return candidates.firstOrNull { it.name == main }
    }
}
