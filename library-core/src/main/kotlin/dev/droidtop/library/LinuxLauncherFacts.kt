package dev.droidtop.library

import dev.droidtop.shared.containers.ContainerArch
import dev.droidtop.shared.runners.ElfHeader
import dev.droidtop.shared.runners.RenPyLinuxLaunch
import java.io.File

/** Inspect the selected launcher once using the same rules for setup and launch. */
data class LinuxLauncherFacts(val renPyBuilds: List<String>, val elfArch: ContainerArch?) {
    companion object {
        fun read(program: File, gameRoot: File): LinuxLauncherFacts {
            val builds = if (program.extension.equals("sh", ignoreCase = true)) {
                File(gameRoot, "lib").list()?.filter(RenPyLinuxLaunch::isLinuxLibFolder).orEmpty()
            } else emptyList()
            val arch = if (builds.isEmpty()) {
                program.inputStream().use { ElfHeader.arch(it.readHeadBytes(ElfHeader.SIZE)) }
            } else null
            return LinuxLauncherFacts(builds, arch)
        }
    }
}
