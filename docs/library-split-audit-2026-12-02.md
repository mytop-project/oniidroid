# Library split audit: droidtop modules to shared repos

Audit of `develop` at `c469d67b8` (2026-12-02), for mytop-project/tracker#184 (modularisation master), #960 (step 1: libraries) and #986.
Nothing was built or run for this document; every figure comes from reading the tree (`git ls-files`, `wc -l`, `grep` for imports and Gradle `project(...)` edges).

How the numbers were taken:

- **LOC** is non-test `.kt` lines under the module (Java and Rust are named separately).
- **Android files** is the count of non-test files with a direct `import android.*` or `import androidx.*`, over all `.kt` files of the module or package. It is a floor for coupling: a file with no such import can still depend on an Android-only type through a same-module class, and a pure file may sit beside coupled ones.
- **Consumers** are the Gradle project dependencies declared in each consumer's `build.gradle.kts`. Transitive consumers are not listed.
- **Target** is a proposal from the library list in #960 step 1.0; it is a decision for the owner, not a fact.

## How droidtop consumes shared code today

Existing libraries are pinned as git submodules under `vendor/mytop-*` and compiled in as extra source roots, for example `runtime-common/build.gradle.kts` adds `../vendor/mytop-naming/version/src/main/kotlin`, `../vendor/mytop-net/trust/src/main/kotlin` and `../vendor/mytop-containers/engine-contract/src/main/kotlin`. `net-core` does the same for `vendor/mytop-net/net` and `sitecheck`. So an extraction here means: put the source in the shared repo, pin it as `vendor/mytop-<name>`, add a `kotlin.srcDir` to the module that used it, delete the local copy (or keep a thin adapter), and rely on the existing droidtop CI. Library repos hold no Android-only code (#960 standing constraints), so anything needing `android.*` stays in droidtop as an adapter.

Libraries that already hold code (scope check before moving anything into them): `mytop-net` (94 files: remote storage and tailscale Rust crates, `launch-contract`, `net`, `sitecheck`, `trust`), `mytop-http` (GitHub client, sitecheck), `mytop-trust` (BundleTar, ChainSignature, KeyRotation, PublishedKeys, Sha256, TestPki), `mytop-naming` (`Version`, `Versions`), `mytop-i18n` (`ValueFormat`), `mytop-ui`, `mytop-input`, `mytop-plugins`, `mytop-runners`, `mytop-containers`. Note that droidtop still pins `vendor/mytop-net` for `trust` and `launch-contract`, while `mytop-trust` and `mytop-http` hold copies of the same code (migrated "plain commits, no history" on 2026-11-21 per #960 task 1.0.4); the source copy in `mytop-net` goes when each program moves its pin. That pin move is a separate, low-risk first slice for the already-populated repos, not covered here.

The libraries that are still empty scaffolds (README, LICENSE, CHANGELOG): `mytop-system`, `mytop-themes`, `mytop-keyboard`, `mytop-secrets`, `mytop-library`, `mytop-stores`, `mytop-metadata`, `mytop-syncthing`, `mytop-downloads`, `mytop-archives`, `mytop-play`; `mytop-mods` has no commits at all.

## Module table

| Module | Kt files / LOC | Android files | Consumers (project deps) | Target repo(s) | Notes |
|---|---|---|---|---|---|
| `game-runner-model` | 11 / 2,077 | 0 / 11 | `library-core` | `mytop-library` (title and key rules), `mytop-naming` (GameNaming, GameTitleParser, TitleKeys), `mytop-runners` (RunnerAvailability, GameLaunchStrategy*) | Already Android-free JVM; the cleanest candidate after the path guard. Needs a split by job, not a single move |
| `input-mapping` | 11 / 1,484 | 0 / 11 | `runtime-windows`, `input-seat` | `mytop-input` | Pure JVM; check overlap with `vendor/mytop-input/pads` first |
| `net-core` | 37 / 5,338 | 11 / 37 | `app`, `runtime-common`, `library-core`, `stores`, `plugin-host`, `shell-gamepad`, `runtime-windows` | `mytop-http` (HTTP, GitHub, sitecheck), `mytop-downloads` (`net/engine` aria2 bridge), `mytop-secrets` (`GitHubTokenStore`), lib-sync / lib-kdeconnect (`net/peer`, `net/kdeconnect`; no `mytop-*` scaffold yet) | Everything depends on it; move by sub-package, behind its current interface (#189, #194) |
| `library-core` / `dev.droidtop.library` root | 99 / 18,200 | 51 / 99 | `app`, `runtime-windows`, `stores`, `shell-gamepad`, `shell-desktop` | `mytop-library` (GameRecord, StoreIdentity, LibraryIndex model), `mytop-naming` | Record model and ids first (see GameRecord: imports only `AtomicWrite`, `Sha256`, serialization). Room/SQLite pieces (`RoomLibraryIndexStore`, `LibraryIndexDatabase`) stay as an Android adapter |
| `library-core` / `integrations` | 78 / 17,383 | 61 / 78 | same as above | stays in droidtop, then split per feature (`mytop-stores`, `mytop-downloads`, `mytop-metadata`) | Mixed bag of app-facing integrations; most Android-bound; no single target |
| `library-core` / `scraper` | 39 / 6,918 | 20 / 39 | same | `mytop-metadata` | Scrapers and artwork; half the files are Android-free |
| `library-core` / `consoles` | 30 / 5,890 | 26 / 30 | same | stays (platform data) or `mytop-runners` | Console facts tied to Android |
| `library-core` / `stores` | 13 / 2,151 | 12 / 13 | same | `mytop-stores` | Library-side store glue |
| `library-core` / `saves` | 12 / 1,578 | 6 / 12 | same | lib-saves (named in #960; no `mytop-saves` repo checked) | SaveTemplates, SaveFacts, SaveCopies; path guards here count towards the archives slice follow-up |
| `library-core` / `romdetect`, `lutris`, `credentials/handoff`, `achievements/hash`, `imports` | 22 / 4,000 | 1 / 22 | same | `mytop-library` + `lib-scan` (lutris, romdetect), `mytop-play` (achievements) | Almost all Android-free; `achievements/hash` (1,157 LOC) is pure JVM |
| `library-core` / `computers`, `identity`, `social`, `diagnostics`, `profile`, others | ~45 / 6,000 | mostly | same | lib-sync (computers, identity), reports lib (diagnostics) | Pairing and identity belong with the sync library |
| `stores` | 155 / 27,789 | 77 / 155 | `app` (depends on `library-core`, `net-core`, `runtime-common`) | `mytop-stores` | One store per task (#960 1.4.3). `epic/manifest` (1,476 LOC, 0 Android) and `gog/api` (1,584 LOC) are the cleanest pieces. Steam is 35 files, 22 Android, and uses `vendor/javasteam` |
| `plugin-host` / `DownloadJobs.kt` and `JobModel.kt` | 2 / 1,856 | 1 / 2 | `provider-host`, `library-core`, `runtime-windows`, `app` | `mytop-downloads` | Job model, resume and unpack; unpack calls `ArchiveExtractor` (see below) |
| `plugin-host` (rest) | 283 / 43,700 | 68 / 283 | `provider-host`, `library-core`, `app` | `mytop-plugins` (manifest, permissions, grants), plugin-host adapter repo for Android | Android-heavy by design (AIDL); manifest and broker rules are pure |
| `provider-host`, `sandbox-host` | 2+2 / 235 | small | `app`; `runtime-windows` | stay | Thin Android service shells |
| `runtime-common` / `runtime/util/ArchiveExtractor.kt` | 1 / 462 | 0 / 1 (but `me.zhanghai.android.libarchive`) | `plugin-host`, `stores` | `mytop-archives` | **Slice 1.** Path guard is pure JVM and independent of libarchive; the libarchive reader stays as a marked Android adapter |
| `runtime-common` / `runtime` | 80 / 11,573 | 20 / 80 | `host-bridge`, `display`, `input-seat`, `shell-*`, `runtime-*`, `plugin-host`, `stores`, `library-core`, `app` | `mytop-containers` (OCI, layout, flatteners), `mytop-runners` | Containers already partly extracted (engine-contract, arch) |
| `runtime-common` / `library/theme` | 35 / 7,744 | 8 / 35 | all shells | `mytop-themes` | ES-DE theme engine for droidtop and Pythia (#920); shell-gamepad/theme (11 files, 7,475 LOC, 10 Android) is the Compose consumer |
| `runtime-common` / `library/settings` | 43 / 7,456 | 37 / 43 | `app`, shells | stays; `PlayTime` and models to `mytop-play` | Settings UI plumbing is app policy |
| `runtime-common` / `systemstatus`, `power`, `overlay`, `tasks` | 43 / 5,100 | 25 / 43 | shells, `app` | `mytop-system` | Power, status and notifications; mobile Linux needs backends, so only the model/interfaces move |
| `runtime-common` / `launcherimport`, `keyboard` | 16 / 1,900 | 5 / 16 | `app`, shells | stays; `keyboard` to `mytop-keyboard` | `launcherimport` has 0 Android files (BackupReader etc.) |
| `runtime-windows` | 129 / 19,495 + 219 Java | high | `app` | stays (PC game runtime) / `mytop-runners` | Not a shared library candidate yet |
| `runtime-linux-root`, `runtime-linux-noroot` | 9+16 / 4,074 | small | `app` | `mytop-containers`; `RootfsTarExtractor` and `RootTarUnpacker` to `mytop-archives` (tar) | Tar reading duplicates the path guard; follow-up to slice 1 |
| `host-bridge`, `input-seat`, `display` | 22+26+14 / 9,488 | 7, 9 / | `app`, `shell-desktop` | stay (Android host glue) | `host-bridge` is only used with `runtime-common` |
| `input-keyboard` | 112 / 17,448 + 47 Java | 54 / 112 | `ui-shared`, `library-core`, `shell-gamepad`, `input-japanese`, `input-chinese`, `app` | `mytop-keyboard` | Hacker's Keyboard fork; Android InputMethodService; extraction means defining an engine interface first (#903) |
| `input-japanese`, `input-chinese` | 11+18 / 3,972 | n/a | `app` | `mytop-keyboard` | RIME and Mozc bridges and data loaders (tar and zip use) |
| `ui-shared` | 75 / 11,943 | 59 / 75 | `app`, `shell-gamepad`, `shell-desktop`, `shell-default-hooks` | `mytop-ui` (Compose Multiplatform) | Most files import `android.*`; the Compose components that do not need it already come from `vendor/mytop-ui` |
| `shell-gamepad` | 186 / 46,779 | 107 / 186 | `app` | stays; shared parts to `mytop-ui` and `mytop-themes` | Product shell |
| `shell-desktop`, `shell-default-hooks` | 12+17 / 5,613 | | `app` | stay | |
| `native` | 4 Rust files | n/a | `app` | lib-sync (agent crates), `mytop-net` (net-remote already by tag `v0.2.6`) | Cargo already depends on `mytop-net` by tag |
| `test-pki`, `plugin-host-testing`, `rigtest-throwaway`, `baselineprofile` | tiny | | test only | `mytop-trust` (TestPki already there) | |
| `app` | 294 / 55,572 | | | stays | The product |

Not in the library scope: `shell-default` (forked Murine launcher submodule), `termux-terminal` (vendor), `IconLoader`, `Animation`, `Shared`, `WMShared`, `msdl`, `flags`, `HiddenApi`, `SettingsLib-*`, `systemUIPluginCore` (AOSP-derived launcher bits).

## Risk ranking of first slices

1. **Archive path guard** (`ArchiveExtractor`'s `safeDestination`, `isUnsafeArchivePath`, `normalizeArchivePath` and limits; about 60 lines, pure JVM, one in-module caller, security-relevant, already described by #960 task 1.7.1 as "the one path guard"). Highest value per risk; has no Android types, no database, no UI. Chosen as slice 1.
2. `game-runner-model` naming rules to `mytop-naming` (pure JVM, but 11 files with `library-core` fan-out and title-key behaviour that persists into stored library data, so migration risk is higher; #960 1.3.1 requires a key migration).
3. `mytop-library` record model (`GameRecord`, `StoreIdentity`): pure data but persisted JSON and Room schema; needs parity on serialized form.
4. `mytop-downloads` job model: `DownloadJobs.kt` is 1,687 lines mixed with Android.
5. `mytop-stores`: large, per store, Android-heavy.

## Other path guards still hand-written

`git grep` finds about twenty independent `".."`/leading-slash guards, listed here for the follow-up that routes them through the shared guard (not all are archive entries; some are plugin-bundle, saves or container paths and need their own semantics):
`app/.../settings/DroidtopBackup.kt:52`, `plugin-host/.../PluginBundleInstaller.kt:411`, `PluginStore.kt:180`, `RuntimeArtifactInstaller.kt:31`, `HostFileApis.kt:84`, `debrid/DebridStep.kt:149`, `library-core/.../saves/SaveTemplates.kt:47`, `saves/SaveCopies.kt:183`, `integrations/PluginStores.kt:159`, `runtime-common/.../LibraryPaths.kt:195`, `ContainerLauncher.kt:262`, `input-chinese/.../RimeManifest.kt:50`.
