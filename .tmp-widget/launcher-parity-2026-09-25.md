# Launcher parity backlog (agent `launcher`, 2026-09-25)

Source: docs/SPEC.md, Launcher mode section, ""Full computer", and where
Launcher mode stands against Nova/Apex" (survey table + decisions). Read
that section first — this file only turns its LACK rows and its "full
computer" direction into worker-sized tasks. No status ledger here beyond
what each row needs to move; state lives in the code and in SPEC as usual.

Repo: github.com/Droidtop/droidtop, remote `github`, branch `main`. Worktree
convention: `git -C /root/droidtop worktree add /root/wt-<id> github/main -b <id>`.

## Landed this pass (commit references go in the commit messages, not here)

- `ContinuePlayingWidgetProvider`: a home-screen widget listing the
  library's most recently played games, tap-to-launch through
  `GameLaunchActivity.intentFor`. SPEC citation: Launcher mode, "Built
  this change: the 'Continue playing' home-screen widget."
  Acceptance check: place the widget from Launcher mode's stock widget
  picker (long-press home screen > Widgets > droidtop), confirm it lists
  played games most-recent-first and a tap launches the right one; with
  no play history yet it shows "No games played yet" instead of a blank
  card.

## Backlog, prioritised

### 1. Library-aware app-drawer/QSB search

**SPEC citation:** Launcher mode survey table, row "App-drawer/QSB search
over droidtop's own library... LACK ... `DefaultAppSearchAlgorithm.java`
only ever produces `AdapterItem.asApp`."

**What:** searching the drawer (or the QSB) for a game's title should
surface it alongside matching apps, tap to launch through
`GameLaunchActivity.intentFor` (or `Library.launch` directly, matching
however `LauncherGamesActivity`'s own grid launches).
`DefaultAppSearchAlgorithm.getTitleMatchResult` currently only walks
`apps.data: List<AppInfo>` and only ever emits `AdapterItem.asApp(info)`;
this needs a second source (the library's in-RAM index, same
`Library.backgroundScanState(LibraryKinds.GAMES)` the widget above reads
— no folder walk from the search path) and a second `AdapterItem`/view
type so the search results recycler can bind and render a game row
distinctly from an app row (icon comes from `LibraryEntry.artworkUri`,
not `IconCache`). `SearchAdapterProvider`/`DefaultSearchAdapterProvider`
is the extension point Launcher3 already has for this — check whether a
second provider composes with Murine's, or whether
`DefaultAppSearchAlgorithm` itself needs the second source merged in
before adapter binding.

**Why it's worker-sized but not tiny:** touches
`allapps/search/DefaultAppSearchAlgorithm.java`,
`allapps/BaseAllAppsAdapter` (a new `AdapterItem` view type),
`SearchAdapterProvider`/`DefaultSearchAdapterProvider`, and whatever
binds a view holder for the new type — real Launcher3 plumbing, not a
one-file change. Read `com.android.launcher3.allapps.search.*` and
`com.android.launcher3.allapps.BaseAllAppsAdapter` fully before starting;
this is exactly the kind of vendored-tree code the project rule says to
hook or extend, not rewrite, so match its existing adapter-item pattern
rather than inventing a parallel one.

**Acceptance check:** open the app drawer, type part of a played game's
title, confirm it appears in results with its own row (title + artwork,
not an app icon) and launches on tap; confirm ordinary app search still
works unchanged; confirm no per-keystroke disk read (index only).

### 2. Assignable gesture actions (Nova's "map any gesture to any action")

**SPEC citation:** Launcher mode survey table, row "Assignable gesture
*actions*... LACK ... no such mapping layer exists."

**What:** today `WorkspaceTouchListener`/`NotificationSwipeController`
each hardcode one gesture to one fixed action (double-tap → lock,
swipe-down → notifications), toggleable on/off but not reassignable.
Nova/Apex let a person point several gestures (double-tap, swipe up,
swipe down, pinch in, pinch out, two-finger swipe if the device
reports it) at a chosen action from a fixed action list (open app,
open notifications, open drawer, lock, open a specific shortcut). Scope
this pass to: a small `GestureAction` enum (start with the actions
already real in code — lock screen, open notifications, open drawer,
launch a chosen app/game via `GameLaunchActivity` — do not invent
actions with no real handler behind them, per the project's
no-fabricated-content rule), a `LauncherPrefs` entry per gesture slot
(replacing the two booleans, backward-compatible with existing
installs), and a settings screen (new `SettingsGesturesFragment`,
listed from `SettingsHomeFragment` or its own catalog row) to assign
them.

**Acceptance check:** reassign swipe-down from "notifications" to "open
drawer" in settings, confirm swipe-down on the home screen now opens the
drawer and no longer opens notifications; confirm an upgrade from the
current two-boolean prefs preserves whichever gesture was already on.

### 3. Recent/frequently-used apps row in the drawer

**Not yet confirmed present or absent** — the survey did not check this
row specifically (Nova/Apex both have it; stock Launcher3 does not by
default). Before scoping this as a build task, `grep -rn "predicted\|frequent"
shell-default/src/com/android/launcher3` to see whether Launcher3's own
predicted-apps row is already wired in this fork, and check
`SettingsDrawerFragment.kt` for a toggle. If it's already present, drop
this row and note so in SPEC next time this file is revisited; if it's
absent, scope it the same shape as row 1 above (a `PredictedAppIcon`-style
row seeded from `LauncherAppsCompat` usage stats, not a droidtop
invention).

### 4. Plugin-fed launcher surfaces (status tiles, search providers, app
actions, launcher widgets)

**Blocked on agent `plugins`' §12a API**, not worker-sized yet. SPEC
already names the seam (Launcher mode, "How plugin contributions reach
the launcher"): a registry both `:shell-default`'s QSB/search and a
future launcher widget slot read from, populated from installed plugins
the same way `DroidtopWideSettings`/`SettingsScreenRegistry` already
model a shared catalog. Once §12a lands a real plugin manifest/API,
split this into: (a) plugin search results merged into row 1's search
source; (b) a plugin status-tile row somewhere on droidtop's own home
surface (not Murine's workspace grid — a droidtop-drawn row, so it can
carry droidtop's own design tokens per §7k); (c) plugin app actions
surfaced in the long-press menu Launcher3 already has for
dynamic-shortcuts-style actions. Do not start any of this before
checking with agent `plugins` that the manifest shape is real.

## Explicitly not backlogged (checked, already present — do not re-add)

Dock, folders, widgets in general, icon packs (incl. per-app), grid size,
rotation, notification badges, hidden apps/app lock, backup/restore,
smartspace/clock, configurable web search providers, double-tap-to-sleep,
swipe-down-to-notifications. See the SPEC survey table for citations. Global
and Desktop settings already render through the shell's own pad-navigable
row component (H4, fixed 2026-09-24/25) — the remaining stock-Material
settings pages (icon packs, hidden apps, misc, QSB, home/drawer/root) are
*meant* to stay stock per that same fix's own text; do not "fix" them again.
