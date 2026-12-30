package dev.droidtop.runtime

/**
 * How a stock image becomes a desktop: the distro's own package-manager
 * command that installs a compositor and [ContainerTerminal.PACKAGE], and the
 * command that then runs that compositor. Both come from the same catalog
 * entry, so the compositor that is started is always the one that was
 * installed (the two used to be separate: labwc was installed and `sway`
 * was started).
 */
data class PrimaryProvisioning(
    val installCommand: String,
    val compositorCommand: String,
    /**
     * Daemons the boot script starts before the compositor, each a command
     * that stays in the FOREGROUND (`cupsd -f`): the script puts it in the
     * background itself and never waits for it (a container has no service
     * manager to do it). A daemon's own fork-and-detach is not trusted:
     * under proot cupsd's never returned and the desktop never started.
     * Printing's `cupsd` is the one today.
     */
    val daemons: List<String> = emptyList(),
    /** Exact qualified native package series when this is a hosted Carabiner review plan. */
    val carabinerAlpineSeries: String? = null,
    /** Host-only asset directory; it is bound into the primary and never a sibling. */
    val carabinerAssetDirectory: String? = null,
    /** Exact qualified Debian major release, mutually exclusive with Alpine. */
    val carabinerDebianMajor: String? = null,
) {
    /** The managed Carabiner plan may only use a private host connection. */
    val requiresPrivateHost: Boolean get() = compositorCommand == "mytop-compositor"
    /** Explicit stock OCI tag for the exact native package series. */
    val carabinerImageTag: String? get() = when {
        carabinerAlpineSeries != null && carabinerDebianMajor == null -> carabinerAlpineSeries
        carabinerDebianMajor == "13" && carabinerAlpineSeries == null -> carabinerDebianMajor
        else -> null
    }


    fun privateAssetsUnder(cacheDir: java.io.File): java.io.File? {
        if (!requiresPrivateHost) return null
        val parent = java.io.File(cacheDir, "carabinereview").canonicalFile
        val assets = java.io.File(checkNotNull(carabinerAssetDirectory) { "No native review assets prepared" }).canonicalFile
        check(assets.isDirectory && assets.path.startsWith(parent.path + "/")) { "Private review assets are unavailable" }
        return assets
    }
}

/**
 * Maps a PRIMARY-role catalog entry's `os`/`desktopEnvironment`
 * (known-image-repositories.json) to its [PrimaryProvisioning]. A terminal
 * is part of what makes the result a desktop rather than a screen
 * (docs/SPEC.md §3d), and it is provisioned here rather than through a
 * second mechanism of its own because there is exactly one moment a stock
 * image gets its packages: the primary container's first boot
 * ([ContainerLayout.primaryInitScript]), never baked into a pre-built image
 * (docs/SPEC.md §2a: "OCI images stay stock... injected at runtime, not
 * part of any image"). This is what makes "any OCI image works" (§3a)
 * true for the PRIMARY role too.
 *
 * No seat daemon: the compositor runs on wlroots' headless backend, which
 * never opens a session (see [ContainerLayout.compositorEnvironment]).
 *
 * A font, named explicitly: Alpine's fontconfig installs none, and with no
 * font swaybar dies computing a garbage buffer height and foot refuses to
 * start ("failed to match font"), both seen running the alpine plan
 * off-device (2026-09-24). Debian's fontconfig-config already depends on
 * fonts-dejavu-core; it is named anyway so neither plan relies on it.
 *
 * Debian's command first installs a `policy-rc.d` that refuses every
 * service start. That is Debian's own documented mechanism for package
 * installation inside a chroot or container with no init (invoke-rc.d
 * consults it before starting anything): without it, a maintainer script
 * such as dbus's or polkitd's tries to start its daemon in a container
 * that has no service manager and fails the whole install.
 *
 * Only combinations droidtop actually recommends today (see each PRIMARY
 * entry's own `notes`) are covered; returning null for anything else is
 * deliberate, so an unsupported combination fails fast with a clear error
 * instead of silently doing nothing.
 */
object CompositorProvisioning {
    private const val DEBIAN_NO_SERVICE_STARTS =
        "printf '#!/bin/sh\\nexit 101\\n' > /usr/sbin/policy-rc.d && chmod 755 /usr/sbin/policy-rc.d"

    /**
     * The desktop's graphical file manager, an ordinary distro package next to the terminal
     * (docs/SPEC.md 3d, "File manager"): PCManFM, the same name in both distros, light and
     * with no desktop environment behind it. Its own `.desktop` entry puts it in the Start
     * menu, and it browses the shared-storage folder ([ContainerLayout.SHARED_STORAGE_DIR]).
     */
    const val FILE_MANAGER_PACKAGE = "pcmanfm"

    /**
     * The shared desktop's icon theme, installed with the file manager: a
     * stock image ships none, and with none GTK renders only its built-in
     * fallback icons, every file and folder in PCManFM a blank page (rig
     * fix2-u2.png in device/verify-2026-09-29, mytop-project/tracker#146).
     * Adwaita, because GTK looks in it whatever theme is selected (GTK 3's
     * gtkicontheme.c: "Always look in the Adwaita, gnome and hicolor icon
     * themes"), so the package alone is the fix, nothing selects it.
     * Alpine's package depends on glycin-svg and so on librsvg, so the
     * theme's SVG icons decode; Debian's libgtk-3-0 already depends on the
     * theme, and it is named anyway so neither plan relies on that, like
     * the font above. Same name in both distros.
     */
    const val ICON_THEME_PACKAGE = "adwaita-icon-theme"

    /**
     * sway's wallpaper program. The stock sway config sets a background,
     * which sway draws by running `swaybg`; without the package the desktop
     * stayed black and sway logged "failed to execute 'swaybg'" (rig
     * emulator-5560, 2026-10-09). Same name in both distros.
     */
    const val SWAY_BACKGROUND_PACKAGE = "swaybg"

    /** D-Bus, for the desktop's session bus ([SESSION_BUS_DAEMON]). Same name in both distros. */
    const val SESSION_BUS_PACKAGE = "dbus"

    /**
     * The desktop's session bus, a daemon beside the compositor, listening
     * in the shared socket directory ([ContainerLayout.SESSION_BUS_SOCKET];
     * clients find it through `DBUS_SESSION_BUS_ADDRESS`,
     * [ContainerLayout.clientEnvironment]). Waybar's tray and GTK programs
     * need one; with none, GLib tried to autolaunch one, needs a machine id
     * for that, and Waybar never started ("Cannot spawn a message bus
     * without a machine-id", rig emulator-5560, 2026-10-09).
     */
    const val SESSION_BUS_DAEMON =
        "dbus-daemon --session --nofork --nopidfile --address=unix:path=${ContainerLayout.SOCKET_DIR}/${ContainerLayout.SESSION_BUS_SOCKET}"

    /** CUPS's own package name, the same in both distros droidtop provisions. */
    const val PRINTING_PACKAGE = "cups"

    /** cupsd in the foreground (`-f`), which is how [PrimaryProvisioning.daemons] are given. */
    const val PRINTING_DAEMON = "cupsd -f"

    /** Where CUPS's web interface listens: a port an app may bind (Android refuses 631, below 1024). */
    const val PRINTING_WEB_PORT = 6310

    /**
     * cupsd.conf edits, idempotent so a re-provision does not repeat them:
     * cupsd also listens on [ContainerLayout.CUPS_SOCKET] in the shared
     * socket directory, which is how every container prints through the
     * primary's CUPS ([ContainerLayout.clientEnvironment] points clients
     * at it), and its web interface moves to [PRINTING_WEB_PORT].
     */
    private val CUPS_CONFIGURE =
        "sed -i 's/^Listen localhost:631\$/Listen 127.0.0.1:$PRINTING_WEB_PORT/' /etc/cups/cupsd.conf && " +
            "{ grep -q '^Listen ${ContainerLayout.SOCKET_DIR}/${ContainerLayout.CUPS_SOCKET}\$' /etc/cups/cupsd.conf || " +
            "echo 'Listen ${ContainerLayout.SOCKET_DIR}/${ContainerLayout.CUPS_SOCKET}' >> /etc/cups/cupsd.conf; }"

    /**
     * [printing] adds CUPS to the plan (docs/SPEC.md 4b, the "Printing"
     * switch on the primary's entry in the container manager): its package,
     * its configuration, and `cupsd` among the daemons. Turning it on or
     * off changes the plan, which the boot script notices and re-runs.
     */
    fun plan(
        os: String,
        desktopEnvironment: String,
        printing: Boolean = false,
        panel: DesktopPanel = DesktopPanel.SWAYBAR,
    ): PrimaryProvisioning? {
        val base = basePlan(os, desktopEnvironment) ?: return null
        return withPrinting(withPanel(base, os, desktopEnvironment, panel), os, printing)
    }

    /**
     * The catalog entries Desktop setup offers (docs/SPEC.md 7b, step 5): built for arm64, meant for the primary,
     * and with a plan here. The list used to filter on arm64 and role alone, so it offered "alpine with hyprland",
     * which has no plan: choosing it ended the first start on "This Linux system has no desktop OniiDroid can set
     * up". Pure.
     */
    fun desktopChoices(repositories: List<KnownImageRepository>): List<KnownImageRepository> =
        repositories.filter { repo ->
            repo.arm64Available &&
                (repo.role == ImageCatalogRole.PRIMARY || repo.role == ImageCatalogRole.BOTH) &&
                repo.desktopEnvironment?.let { basePlan(repo.os, it) } != null
        }

    /**
     * [DesktopPanel.NONE] and [DesktopPanel.WAYBAR] start sway with droidtop's config ([DesktopPanel.swayConfig]);
     * Waybar also adds its package to the plan. Like Printing a change of panel changes the plan, so a desktop made
     * before installs what it needs on its next start. Sway's own bar, and labwc, are the plan as it is.
     */
    private fun withPanel(base: PrimaryProvisioning, os: String, desktopEnvironment: String, panel: DesktopPanel): PrimaryProvisioning {
        if (panel == DesktopPanel.SWAYBAR || desktopEnvironment != "sway") return base
        if (panel == DesktopPanel.NONE) return base.copy(compositorCommand = DesktopPanel.DROIDTOP_SWAY)
        val install = when (os) {
            "debian" -> "${base.installCommand} && apt-get install -y --no-install-recommends ${DesktopPanel.WAYBAR_PACKAGES}"
            "alpine" -> "${base.installCommand} && apk add --no-cache ${DesktopPanel.WAYBAR_PACKAGES}"
            else -> return base
        }
        return base.copy(installCommand = install, compositorCommand = DesktopPanel.DROIDTOP_SWAY)
    }

    private fun withPrinting(base: PrimaryProvisioning, os: String, printing: Boolean): PrimaryProvisioning {
        if (!printing) return base
        val install = when (os) {
            "debian" -> "${base.installCommand} && apt-get install -y --no-install-recommends $PRINTING_PACKAGE"
            "alpine" -> "${base.installCommand} && apk add --no-cache $PRINTING_PACKAGE"
            else -> return base
        }
        return base.copy(installCommand = "$install && $CUPS_CONFIGURE", daemons = base.daemons + PRINTING_DAEMON)
    }

    /**
     * A signed native review package for Alpine 3.23. The Android review
     * APK carries both the package and its disposable key; check both again
     * from inside the guest before making changes. Trust the key only for
     * this invocation, never install it into the system key directory.
     */
    /** Review package compatibility: check the existing rootfs before stopping or modifying it. */
    val carabinerReviewSeries = setOf("3.23", "3.24")

    fun carabinerSeriesOf(alpineRelease: String): String? =
        carabinerReviewSeries.firstOrNull { alpineRelease.trim().matches(Regex(Regex.escape(it) + "[.][0-9]+")) }

    fun carabinerReviewSupports(alpineRelease: String, series: String?): Boolean =
        series != null && series == carabinerSeriesOf(alpineRelease)

    /** Read only the actual Debian ID/version; os-release is data and is never sourced as shell. */
    fun carabinerDebianSeriesOf(osRelease: String): String? {
        val lines = osRelease.lineSequence().map { it.trim() }.toList()
        fun field(name: String): String? = lines.mapNotNull { line ->
            line.takeIf { it.startsWith("$name=") }?.substringAfter('=')?.removeSurrounding("\"")
        }.singleOrNull()
        return "13".takeIf { field("ID") == "debian" && field("VERSION_ID") == it }
    }

    fun carabinerDebianPlan(
        hostAssetDirectory: String, major: String, arch: String,
        pkg: String, pkgSha: String, printing: Boolean = false,
    ): PrimaryProvisioning {
        require(hostAssetDirectory.startsWith("/"))
        require(major == "13")
        require(arch == "amd64" || arch == "arm64")
        require(pkg.matches(Regex("[A-Za-z0-9.+_-]+[.]deb")))
        require(pkgSha.matches(Regex("[0-9a-f]{64}")))
        val packages = "${ContainerTerminal.PACKAGE} $FILE_MANAGER_PACKAGE $ICON_THEME_PACKAGE " +
            "${KeyboardLayouts.CLI_PACKAGES["debian"].orEmpty()} $SESSION_BUS_PACKAGE fonts-dejavu-core xwayland" +
            if (printing) " $PRINTING_PACKAGE" else ""
        val install = carabinerDebianInstallCommand(PrimaryHostBroker.ASSET_DIRECTORY, arch, pkg, pkgSha, packages, DEBIAN_NO_SERVICE_STARTS) +
            if (printing) " && $CUPS_CONFIGURE" else ""
        return PrimaryProvisioning(install, "mytop-compositor",
            listOf(SESSION_BUS_DAEMON) + if (printing) listOf(PRINTING_DAEMON) else emptyList(),
            carabinerAssetDirectory = hostAssetDirectory, carabinerDebianMajor = major)
    }

    /** Verify the APK-embedded exact local .deb before ordinary APT resolves its distribution dependencies. */
    internal fun carabinerDebianInstallCommand(
        guestDirectory: String, arch: String, pkg: String, pkgSha: String, packages: String,
        preventServices: String,
    ): String = buildString {
        val file = "$guestDirectory/$pkg"
        append("( test \"\$(dpkg --print-architecture)\" = $arch && ")
        append("d=\$(mktemp -d) && trap 'rm -rf \"\$d\"' EXIT && chmod 700 \"\$d\" && ")
        append("cp $file \"\$d/$pkg\" && ")
        append("printf '%s  %s\\n' $pkgSha \"\$d/$pkg\" | sha256sum -c - && ")
        append("$preventServices && export DEBIAN_FRONTEND=noninteractive && apt-get update && ")
        append("apt-get install -y --no-install-recommends \"\$d/$pkg\" $packages )")
    }

    fun carabinerReviewPlan(
        hostAssetDirectory: String, series: String, arch: String, pkg: String, pkgSha: String, key: String, keySha: String,
        printing: Boolean = false,
    ): PrimaryProvisioning {
        require(hostAssetDirectory.startsWith("/"))
        require(series in carabinerReviewSeries)
        require(arch == "aarch64" || arch == "x86_64")
        require(listOf(pkg, key).all { it.matches(Regex("[A-Za-z0-9._-]+")) })
        require(listOf(pkgSha, keySha).all { it.matches(Regex("[0-9a-f]{64}")) })
        val packages = "${ContainerTerminal.PACKAGE} $FILE_MANAGER_PACKAGE $ICON_THEME_PACKAGE " +
            "${KeyboardLayouts.CLI_PACKAGES["alpine"].orEmpty()} $SESSION_BUS_PACKAGE font-dejavu" +
            if (printing) " $PRINTING_PACKAGE" else ""
        val install = carabinerInstallCommand(PrimaryHostBroker.ASSET_DIRECTORY, "/etc/apk/keys", series,
            arch, pkg, pkgSha, key, keySha, packages) + if (printing) " && $CUPS_CONFIGURE" else ""
        return PrimaryProvisioning(install, "mytop-compositor",
            listOf(SESSION_BUS_DAEMON) + if (printing) listOf(PRINTING_DAEMON) else emptyList(),
            carabinerAlpineSeries = series, carabinerAssetDirectory = hostAssetDirectory)
    }

    /** Every operation is explicitly chained: the boot script tests this compound
     * command, so shell errexit alone would ignore a failed hash or signature. */
    internal fun carabinerInstallCommand(
        guestDirectory: String, systemKeys: String, series: String, arch: String,
        pkg: String, pkgSha: String, key: String, keySha: String, packages: String,
    ): String = buildString {
        val file = "$guestDirectory/$pkg"
        val pubkey = "$guestDirectory/$key"
        append("( test \"\$(apk --print-arch)\" = $arch && ")
        append("d=\$(mktemp -d) && trap 'rm -rf \"\$d\"' EXIT && chmod 700 \"\$d\" && mkdir \"\$d/keys\" && ")
        // Copy before verifying and install only those private copies.
        append("cp $file \"\$d/$pkg\" && cp $systemKeys/*.rsa.pub \"\$d/keys/\" && cp $pubkey \"\$d/keys/$key\" && ")
        append("printf '%s  %s\\n' $pkgSha \"\$d/$pkg\" | sha256sum -c - && ")
        append("printf '%s  %s\\n' $keySha \"\$d/keys/$key\" | sha256sum -c - && ")
        append("printf '%s\\n' https://dl-cdn.alpinelinux.org/alpine/v$series/main ")
        append("https://dl-cdn.alpinelinux.org/alpine/v$series/community > \"\$d/repositories\" && ")
        append("apk verify --keys-dir \"\$d/keys\" \"\$d/$pkg\" && ")
        append("apk add --no-cache --keys-dir \"\$d/keys\" --repositories-file \"\$d/repositories\" \"\$d/$pkg\" $packages )")
    }

    private fun basePlan(os: String, desktopEnvironment: String): PrimaryProvisioning? {
        // xkbcommon's command-line tool compiles the physical keyboard's layout (KeyboardLayouts, docs/SPEC.md 6b).
        val xkbcli = KeyboardLayouts.CLI_PACKAGES[os].orEmpty()
        val terminal = "${ContainerTerminal.PACKAGE} $FILE_MANAGER_PACKAGE $ICON_THEME_PACKAGE $xkbcli $SESSION_BUS_PACKAGE".trimEnd()
        val bus = listOf(SESSION_BUS_DAEMON)
        return when (os to desktopEnvironment) {
            "debian" to "sway" -> PrimaryProvisioning(
                installCommand = "$DEBIAN_NO_SERVICE_STARTS && export DEBIAN_FRONTEND=noninteractive && " +
                    "apt-get update && apt-get install -y --no-install-recommends sway $SWAY_BACKGROUND_PACKAGE xwayland fonts-dejavu-core $terminal",
                compositorCommand = "sway",
                daemons = bus,
            )
            "alpine" to "sway" -> PrimaryProvisioning(
                installCommand = "apk add --no-cache sway $SWAY_BACKGROUND_PACKAGE xwayland font-dejavu $terminal",
                compositorCommand = "sway",
                daemons = bus,
            )
            "alpine" to "labwc" -> PrimaryProvisioning(
                installCommand = "apk add --no-cache labwc font-dejavu $terminal",
                compositorCommand = "labwc",
                daemons = bus,
            )
            else -> null
        }
    }
}
