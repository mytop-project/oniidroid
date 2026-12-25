# Plugin UI and user-facing copy review

Source review of OniiDroid develop `ede8e6f8eead7453ce2205cdd4cdf108e90d167b`, its mounted mytop-ui `059620a33e62f6c1f9cd0b684602a7d26bbfbed5` and Mobile fork `d15aa64f0ab4d93568db25832c33730a9470f901`. Applied the UI design and interaction review, gaming UX, development and human-facing-copy skills. This is source evidence and staged regression coverage, not a rendered-device result or a release announcement. See the Gaming journey review for non-plugin controller and save-sync findings.

## Plugin journeys

| Route or state | Source and finding | Acceptance |
|---|---|---|
| Mobile, Gaming, Desktop entry | `AppSettingsCatalogs`, `PluginStandardHooks`, `PluginHub`, Desktop Start menu/taskbar, Gaming Quick Menu and Settings. Registry and catalog pages are shared, not independent settings implementations. | Reach installed/available plugins in each mode, return to the original screen. |
| Installed/search/filter | `PluginsCatalog.kt` renders cached records, matches, filters, absent records and Get plugins. Missing record must not become a successful action. | Empty, loading, offline, no matches, repair, populated, selected filter. |
| Catalog discovery | `PluginCatalogScreen.kt` handles known list, typed address and QR; removal is distinct from uninstalling installed plugins. | All entry paths; invalid URL, unavailable catalog, cancel/remove, retained installed state. |
| Catalog signature and origin | Proposal signed flag proves index signature against the presented published key, not official developer identity; unsigned catalog is a separate state. | Verify exact signed/unsigned/new/matching/changed key cases; both fingerprints and review gate. |
| Install and update | `PluginCatalogScreen.kt` batch operations report progress and use action serialization and pending-review rows. Worker changes in catalog/installer bind the exact authenticated offer, release and digest. | Failed download, incompatible package, selected channel, install/update, cancel, pending review; never report success before backend outcome. |
| Installed plugin trust | `PluginsCatalog.kt`, brokers and account catalog say “Verified by” for manually added key provenance. Origin/key source is not a verified signature or identity. | Distinguish key added from a source, signature verified, unknown key, independent user trust. |
| Signer change | Approval worker binds review to digest and anchor and requires fresh consent on change; catalog refresh can follow explicit key supersession. | Changed signer shows old/new fingerprints; stale decision rejected; no silent widening. |
| Permission review | Existing and widened scopes differ; worker binds approved selected permissions to reviewed artifact. “Allow ticked” is not ordinary wording. | New or wider access requires approval; clear selected permission text and conservative default; reject stale review. |
| Runtime request/secret | `PluginGrantSheetActivity` defaults to Not now on dismiss; secret sheet protects its view. | Pad/touch/Back/dismiss parity; request purpose and consequences visible; no bypass. |
| Enable, disable, retry, remove | `PluginStatus.kt` previously says Running for an enabled record, not a currently running process. Retry must describe actual verification/re-enable and missing record is not success. Uninstall's delete-data option is separate. | Enabled vs running, crashes, missing files, retry failure, removal with/without retained data. |
| Kind-specific actions | `PluginManifest`, provider source and engine runtime integration, APP_INTERFACE and plugin panels. A source/sign-in plugin is not an engine, and external Android app access differs from a native plugin. | Correct labels and actions by actual kind, no blanket privilege or identity language. |
| Standalone plugin/page dialogs | `PluginHubActivity.kt` and `CatalogScreenActivity.kt` advertised A Select / B Back / Y Info even on inert rows. `CatalogNavigator.kt` already declares actual focused actions, but hosts had no focused-hint provider. | Inert row only offers applicable actions; active rows offer Select/Info only where applicable; modal overrides, focus restoration, physical and on-screen buttons, keyboard/touch. |
| Plugin panels and overlay | `PluginHub` processes page tokens; expired pages close honestly; separate UI hosts use actual catalog navigator. | Entry from panel/app/window action, expired token, return to prior mode, overlay behavior. |
| Layout and accessibility | Existing shared catalog controls, focus line, status rows, permission sheets and safe decisions are preferable to duplicate bespoke controls. | 540p handheld text/focus, larger layouts, accessible roles and names, long translated labels, controller-only completion, no duplicate stop or activation. |

The standalone host fix uses a single FocusedHints provider and FocusedHintRow with an honest Back-only fallback. It preserves lifecycle, refresh keys, physical input routing, consent and token expiry. Two screen-walk regressions cover inert and actionable rows. They still need native execution. The plugin trust worker's separate candidate at `d02445e930388ef5de64551813c424f24c4e256f` covers admission and consent/lifecycle; do not replace state labels independently of that source.

## Copy inventory

Inventory of actual mounted first-party production sources plus inherited/mixed sources for classification; test/gallery trees excluded. Default resource values include string, array and plural entries. Literal counts are lexical *candidates*, not a count of confirmed visible strings or defects. They include technical labels and machine identifiers that must be reviewed in context. This scan is not a complete compiler-level data-flow analysis.

| Scope | Default first-party entries | Potentially visible first-party literals |
|---|---:|---:|
| App and own modules | 754 | 2,464 |
| Mounted shared UI | 205 | 669 |
| Own Mobile fork | 213 | 2 |
| Total | 1,172 | 3,135 |

242 localized first-party Mobile fork entries were left intact; 29,236 inherited/mixed resource entries and 139 inherited/ported/mixed literal candidates are not blanket rewrite targets. Inventory records span 631 files. First-party literal families: Settings 1,044, plugin 539, Gaming UI 447, library/search 361, other 179, onboarding 99, store/sign-in 97, downloads/update 86, devices/remote 66, game detail/play 48, launch/mode 44, companion 42, saves/sync 34, desktop 25, pairing 17, Mobile 6, input 1. Flagged long, passive-error, trust-state, semicolon, self-description and input-specific phrases were checked for actual meaning before edits; matches alone are not defects. Familiar game terms and technical identifiers remain where they convey real information.

Representative corrections staged, from actual user-visible routes:

| Before / problem | After / correction |
|---|---|
| Duplicate metered-network subtitle | One localized explanation of download behavior, no repeated label. |
| Unofficial plugin “It can still be fine” | From a third-party catalog or app. Check the publisher before approving. |
| “A later copy under another key is refused” | Checked when catalog is refreshed. Supersession may be explicit; do not overpromise. |
| Implicitly trusted signed catalog | Catalog signature: Verified; the signature matches the catalog's published key. Unsigned is explicit. |
| “Could not check whether game running” | Couldn't check whether this game is running. |
| “Press Esc or move focus to save” | Changes save when you leave the field. This works across controller, touch and keyboard. |
| “OniiDroid goes back to working out where they are” | Turn save detection back on for this game. |
| “Bring back saves” | Restore saves. The formatted game name is preserved. |
| Provider login with vague retry instructions | Open the source in Plugins or its app to sign in, then search again. |
| New/wider permissions unexplained | Require a new approval for new or wider access. |
| Generic or misleading onboarding, pairing, restore, transfer and download messages | State the actual selected mode, permission, data scope, operation or recovery step. Preserve the original consent and Android role flow. |
| Enabled record labeled Running; provenance labeled Verified by | Separate worker's state/provenance change, not an assertion of process or publisher identity. |

## Staged source and qualification

* App copy: `276b3cf327249463d084b2bd75c0bf13e40ffdd8`, `0b6539ea6c3aef6c1ea8e2d8dbef978301c272ff`, `8d3bcbbe1a19d5f8d4b9eb42052d167372c11d30`.
* Shared game-detail/save copy: `2f14e49c66482219d9619697438a8741695a3dfd`; platform-word seam keeps Android localized resources and native fallback.
* Standalone catalog hints: `46d32e05d48156a2e9d2094d78a8835d55f93e27`; independent app candidate.
* Copy candidate resource validation: 56 existing entries changed, 41 added before the separate one-resource hint fix; XML parsed; existing IDs, plural quantities and ordered placeholder types/order retained; no removals. Native tests authored for catalog review, Android game-detail words and standalone focused hints.
* Canonical mounted first-party UI guard has 45 individually listed debt sites and its fixtures/check pass. The independent shared copy projection removed exactly three real corrected sites and passed at 42. Combined earlier shared component + copy correction would leave 23; this is a projection, not a changed canonical baseline. Do not remove entries until corresponding actual source is integrated.
* Native screen-walk, shared Compose and plugin contract tests remain required. The tests and source corrections are not asserted to have run on an actual device or published release. Run application screen-walk with `-PgamingScreenWalk :app:testDebugUnitTest`, `:ui-shared:testDebugUnitTest`, and `:library-core:testDebugUnitTest` for catalog review, plus actual Mobile/Gaming/Desktop entry paths and controller/touch/keyboard tests on a test build.

## Remaining priority

1. Qualify plugin artifact admission, grant revision and stale-consent behavior with real plugin fixtures and real mobile/Gaming/Desktop routes before release.
2. Confirm focused hint parity, dialog default, visible focus and touch activation across standalone host and overlay. Verify the real controller path, not merely text rendering.
3. Integrate accurate enabled/running/provenance status, verify all error/retry/remove paths; prevent async selected-index drift after updates.
4. Continue resource extraction and ordinary copy improvements only on actual visible strings, using exact action context; do not mechanically rewrite logs, established technical names or inherited translations.
5. Keep pre-launch save-sync failure/offline feedback visible rather than log-only, as found in the separate Gaming journey review.
