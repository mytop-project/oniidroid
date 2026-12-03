# Runtime breakout audit (2026-12-02)

Scope: `:runtime-common`, `:runtime-linux-noroot`, `:runtime-linux-root`, `:runtime-windows`, `:sandbox-host`,
`:host-bridge`, `:display`, `:provider-host`, `:plugin-host`, `:plugin-host-testing`, and `:termux-terminal`
(mytop-project/tracker#184, #204, #322, #960 step 1.10). Base: `review/android-baseline-launcher-search`
(`dfd4ed4a0`). Method: file counts, `import android.*`/`androidx.*` per file, and the module graph in each
`build.gradle.kts`. **Not done:** no file was read end to end except where a slice below says so; "pure" below means
"no android/androidx import", which is necessary for a move, not sufficient (Winlator and gamenative types, `java.io.File`
paths and Android-only assumptions in comments still need reading per slice).

## Module graph (project dependencies)

| Module | Depends on | Kotlin/Java files, lines | Files with an Android import |
|---|---|---|---|
| `:runtime-common` | `:net-core`, `:test-pki` | 414, 51k (a third is `library/settings` and `library/theme`, which are UI-side) | 107 |
| `:runtime-linux-noroot` | runtime-common | 16, 2.8k | 6 |
| `:runtime-linux-root` | runtime-common | 9, 1.3k | 4 |
| `:runtime-windows` | input-mapping, library-core, net-core, runtime-common, sandbox-host | 348, 54k (a large share is the vendored Winlator `com.winlator.*` tree) | 151 |
| `:sandbox-host` | none | 2, 151 | 0 |
| `:host-bridge` | runtime-common | 22, 3.3k | 6 |
| `:display` | runtime-common | 14, 1.7k | 10 |
| `:provider-host` | plugin-host | 2, 84 | 2 |
| `:plugin-host` | net-core, plugin-host-testing, runtime-common, test-pki | 285, 46k | 69 |
| `:plugin-host-testing` | plugin-host, runtime-common | 7, 683 | 0 |
| `:termux-terminal` | not a module: `termux-terminal/` holds a README and the `terminal-emulator`/`terminal-view` modules | n/a | n/a |

Findings: `:plugin-host` and `:plugin-host-testing` depend on each other (as declared in their `build.gradle.kts`; how Gradle
resolves it was not checked); `:runtime-common` carries UI-side `library/settings` and `library/theme` packages
(`droidtop-modules` territory, not touched here).

## Already shared (nothing to do)

- `:launch-contract` exists: `mytop-net/launch-contract` (`EnginehostIntents`, `EnginehostConfig`), compiled into
  `:runtime-common` and used by `library-core`'s `EngineHost.kt`. The tracker#204 literals are already replaced.
- `mytop-containers` `arch` and `engine-contract`, `mytop-runners` `launch` (`ElfHeader`, `TranslatedCommand`,
  `RenPyLinuxLaunch`) are compiled by `:runtime-common`.

## Slices, in order

1. **Done in this lane: Wine build and option rules to `mytop-runners` `:wine`.** `WineBuildRules` (150 lines) and
   `WineOptionPlan` (177 lines) plus their tests; no Android import; consumers: `WineBuilds`, `WineOptions`,
   `WineInstalledComponents`, `DroidtopPcGameRuntime`.
   Duplicate to resolve later: `WineBuildRules.elf` parses ELF machine and interpreter, while `mytop-runners`
   `:launch` `ElfHeader.arch` parses ELF machine for `ContainerArch`. They answer different questions (interpreter,
   big-endian handling), so they were not merged without a parity test.
2. **Done in this lane: `WineIcu`, `WineXAudioRegistry`, `WinePrefixSaves`** (java.io/nio only) to `:wine`.
   **Still to do: `WineVcRuntimes`, `WineKeyNames`, `PrefixDrives`,
   `redist/{PeInfo,RedistTable,RedistFinder}`** (pure by import, 40 to 190 lines each). `WineVcRuntimes` depends on the
   vendored `com.winlator.core.WineRegistryEditor`, so it moves only after that editor does, or with the registry
   write behind an interface. `WineKeyNames` needs the vendored `XKeycode` enum; `PrefixDrives` needs
   `runtime-common`'s `EnvironmentMounts.WINE_DRIVE_LETTERS`; the redist files share a package and one test file
   (`RedistTest`) with Android-coupled `RedistPlan`/`RedistInstall`, so they move with a test split. `RedistTable` is data and is the cleanest "launch templates as data" candidate.
3. **`:runtime-linux-noroot` pure files** `RootfsTarExtractor` (207), `ProotProcesses` (134), `TreeDelete`, `ProcStandIns`
   to `mytop-containers`. `RootfsTarExtractor` overlaps the `lib-split` lane's tar member-name rule in `mytop-archives`
   (`review/archive-tar-paths`); coordinate with that lane instead of moving it first.
4. **Owned elsewhere for now.** `mytop-containers` develop already carries `engine-contract` (including
   `dev.droidtop.runtime.ContainerUser`, `EngineHttp`, `EngineTime`, `LogTimes`) and the daemon (`container-agent`), which
   the `daemon-kvm` session owns; contract needs go to it through LANES.md. The list below is a candidate list only.
   **`:runtime-common` container stack, pure by import:** `DockerApi` (838), `LibpodApi` (739), `EngineCli` (830),
   `Container` (476), `ContainerLayout` (467), `OciFlattener` (327), `ContainerLauncher` (309), `ContainerNames`,
   `ContainerExports`, `EngineInspect`, `CraneRootfsPuller` to `mytop-containers`. That repo's daemon and Lavender
   packaging are another session's; these would go on their own branch from `develop` into a new module, not into the
   daemon. Largest reuse (Lavender, Lilac) and largest risk; needs a read of each for `Context`-free paths and
   droid-specific `RootProcess` assumptions.
5. **Plugin side:** `:plugin-host` pure files (`PluginBroker` 1122, `Facets` 679, `PluginBundleInstaller` 434,
   `PluginDeclarations`, `PluginManifest` 323) against `mytop-plugins` (Rust crates plus Android) and
   `mytop-plugin-host`; first check what `mytop-plugins` already carries so the manifest has one definition.
6. **`:host-bridge`** `WindowControls`, `SwayFrames`, `DesktopOutputs`, `KeyboardModifiers` (sway IPC logic, no Android
   import) to `mytop-containers` or a Lavender host library.
7. **`:sandbox-host`, `:display`, `:provider-host`:** tiny; `:display` is 10 of 14 files Android-coupled (presentation API)
   and stays in droidtop; `CompanionCover` (35) is the only pure file.

## Not covered

Android-coupled files (the Winlator tree, `android.*` users), anything under `library/settings` and `library/theme`, the
Rust `native/` crates, and rewrite of dead or duplicated code: none identified yet without reading, so none attempted.
