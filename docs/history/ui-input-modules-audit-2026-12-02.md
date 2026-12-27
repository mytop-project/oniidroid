# UI, input and library-model module audit, 2026-12-02

Lane: mytop-project/tracker#184 (modularisation master), #206, #207, #208, #960 step 1. Base: droidtop
`review/android-baseline` @ `d93bfe881`. Method: a script over `git ls-files` (one regex pass, not a compiler), so every
count is an upper bound on what is portable. Nothing here was built.

## The numbers in #206/#208 are stale

The issues cite `ui-shared` 56 of 61 and `shell-gamepad` 83 of 92 files with Android edges. At this base:

| Module | main `.kt` | import Android or host types | no such import | of those, also tied to no Android-edged symbol of the module |
|---|---|---|---|---|
| `:ui-shared` | 60 | 35 | 25 | 9 |
| `:shell-gamepad` | 100 | 66 | 34 | 15 |
| `:library-core` | 333 | 261 | 72 | not traced |
| `:stores` | 121 | 91 | 30 | not traced |
| `:input-mapping` | 6 | 0 | 6 | 6 (moved, see below) |
| `:input-seat` | 12 | 4 | 8 | not traced |
| `:input-keyboard` | 69 | 44 | 25 | not traced |
| `:shell-desktop` | 10 | 8 | 2 | not traced |

Reason the counts moved: most of `ui-shared`'s Compose components are already in `mytop-ui` and `mytop-input`, and
droidtop compiles them from the `vendor/mytop-ui` and `vendor/mytop-input` submodules by source directory
(`ui-shared/build.gradle.kts`, `runtime-common/build.gradle.kts`). What is still local in `ui-shared` is the Android
adapter layer plus files whose blockers `mytop-ui` 0.5.0's CHANGELOG lists.

Android edge here means an import of `android.*`, `androidx.{activity,core,lifecycle,work,datastore,room,appcompat,
fragment,documentfile,window}`, `androidx.compose.ui.{platform,input.key}`, `dalvik.*`, or `dev.droidtop.{app,pluginhost}`.
Caveats: Android resources (`R.string`, `painterResource`) are not counted as edges, and 42 of `:shell-gamepad`'s 100
files and 4 of `:ui-shared`'s use them, so a CLEAN file may still need a string-lookup interface; `java.*` and
`org.json` use is not counted.

## Candidates

CLEAN = no Android import and no reference to a symbol declared in an Android-edged file of the same module.
TIED = no Android import, but needs the named symbol first.

### `:ui-shared` (pad-navigation and dialogs; target `mytop-ui` components)

CLEAN: `ui/shared/Page.kt` (329), `shell/gamepad/CatalogGlyph.kt` (178), `input/PadOwnership.kt` (93),
`input/OverlayKeys.kt` (76), `input/HintFit.kt` (69), `DialogChoices.kt` (67), `input/KeySettle.kt` (60),
`hosted/HostedArt.kt` (30), `SettingsRoot.kt` (28).

TIED: `MenuRow.kt` (635; `CompactValue`, `JobIconGlyph`), `MenuPanel.kt` (282; `AnchoredMenu`, `UiSound`,
`EsDeNavigationSounds`), `input/HintBindings.kt` (270; `TouchHintBar`), `DangerDialog.kt` (219), `ActionSheet.kt`
(217), `SidePanel.kt` (199), `SettingsCategories.kt` (187; `CatalogNavigator`), `WavNormalize.kt` (81; `WavInfo`),
`ConfirmDialog.kt` (76), `CatalogChoicePopup.kt` (75), `CatalogPopup.kt` (68), `NoticePalette.kt` (52),
`StatusGlyph.kt` (46), `hosted/PadLegend.kt` (36; `GamepadKeyMap`), `input/SlabCaps.kt` (21; `ControllerLayouts`),
`input/PressWords.kt` (18; `GamepadKeyMap`).

The recurring tie is `GamepadKeyMap` (Android key codes to `GamepadAction`) and `ControllerLayouts`. `mytop-ui` already has
`PadKeyMap` over Compose's `Key` and `PadKeyHooks`; the switch notes in its 0.5.0 CHANGELOG say how droidtop's
`GamepadAction.kt` shrinks to `GamepadKeyMap` only.

### `:shell-gamepad`

CLEAN, theme engine side (target `mytop-themes`, #960): `theme/EsDeViewTransitions.kt` (197), `theme/ShellAudio.kt`
(131), `theme/GameSelector.kt` (98). TIED: `theme/EsDeSystemElementLayer.kt` (90), `theme/EsDeSpoken.kt` (45).
CLEAN, dialogs: `ModeSwitcherSheet.kt`, `EnginehostChoiceDialog.kt`, `LaunchFailureDialog.kt`, `OfferDialog.kt`,
`ScrapeOfferDialog.kt`, `ThemeReadyDialog.kt`, `EmptyLibrary.kt`, `FocusLift.kt`; `pc/CardTitle.kt`, `pc/PcSurface.kt`,
`pc/GridFollow.kt`. TIED to the library model: `pc/PcShelves.kt`, `pc/PcCollections.kt`, `pc/HomeModel.kt`,
`pc/HomeRanking.kt`, `query/AppsViews.kt` (`Collection`, `Entry`, `LibraryFacet`, `LibraryQuery`, `NamedLibraryView`): these
wait for the library record model (`mytop-library`), which `lib-split` has queued (`GameRecord`, `StoreIdentity`).

### Input

- `:input-mapping`: pure Kotlin, 6 files (about 830 lines) plus 4 test classes, no Android import. **Slice 1, done**:
  now `mytop-input` `:mapping`.
- `:input-seat`: `EvdevKeys.kt` (192), `PointerTransform.kt` (113), `DirectTouchGestures.kt` (146) and
  `InputSeats.kt` are Android-import-free and have tests; they feed `DesktopInputRouter`, which stays. Candidate for the
  next `mytop-input` module (`:seat`), after checking each against Linux evdev needs.
- `GamepadAction.kt`/`GamepadKeyMap` (#208's table): the enum already lives in `mytop-ui` `components/.../input/GamepadAction.kt`;
  droidtop's copy of the enum and the Android-code table are the unswitched half (see `mytop-ui` 0.5.0 "Switching droidtop").

## Not mine

Plumbing libraries (`mytop-archives`, `-downloads`, `-net`, `-http`, `-system`, `-secrets`, `-trust`, `-updates`,
`-metadata`, `-syncthing`): `lib-split`'s audit (`review/library-split-audit`).

## Next slices, in order

1. **Done** `:input-mapping` to `mytop-input :mapping` (this branch family).
2. `ui-shared` `input/{PadOwnership,OverlayKeys,HintFit,KeySettle}.kt` to `mytop-ui` components (all Compose-only; the
   tests that exist for them move along). Needs `GamepadAction` import to resolve from the library copy.
3. Switch droidtop's `GamepadAction.kt` enum onto `mytop-ui`'s (the 0.5.0 "Switching droidtop" list), after the AGP 9 move
   the CHANGELOG mentions is confirmed on this base.
4. `ui/shared/Page.kt`, `CatalogGlyph.kt`, `DialogChoices.kt`, the six `shell-gamepad` dialogs.
5. `:input-seat` pure math (`EvdevKeys`, `PointerTransform`, `DirectTouchGestures`) to `mytop-input :seat`.
6. ES-DE theme engine pure files to `mytop-themes`, once a platform interface for audio and image loading exists.
7. #207 module layout: `:runtime-common` carries packages named `library.theme`/`library.settings`; write the rule first.
8. Design tokens #206: `mytop-ui` `DesignTokens.kt` is already the Compose half; the Enginehost XML half and the reconcile
   table are what remain, and need the owner for any colour change (2F5DC8 vs 2F62D8).
