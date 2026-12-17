# Working on droidtop

droidtop is an Android frontend for handhelds (tested hardware: Retroid Pocket 5): a gaming shell
themed with real ES-DE themes, a standard launcher, and a desktop mode, over one library of games
from many sources. Engine games run in the separate Enginehost app, which to droidtop is just
another emulator. Read `docs/SPEC.md` (use its headings) before changing behaviour.

## Rules (the owner's, not suggestions)

- **Development starts on `develop`.** Keep each commit one coherent change and push development work to `develop`. Promote the commits ready for a release build to `unstable`, then promote from `unstable` to `testing` and from `testing` to `stable`. See "Release branches" in `docs/SPEC.md`.
- **Builds are CI.** Pushes to `develop` produce no builds. On release branches,
  `.github/workflows/android-build.yml` builds the release and debug APKs, and
  `android-checks.yml` runs lint and unit tests. Verify that both pass before
  treating a release build as validated.
  Do not claim something works because it compiles: say what was and was not verified.
- **No AI attribution anywhere.** No `Co-Authored-By`, no "Generated with", in commits or PRs. The review workflow `commit-hygiene.yml` fails any commit that carries it.
- **Commit messages** are plain prose saying why, citing evidence (file:line, a log line, a rig run).
- **Every commit ends with a `Changelog:` trailer** in its final paragraph. Use `Changelog: Added: ...`, `Changelog: Changed: ...`, or `Changelog: Fixed: ...` to describe what people using droidtop will notice. Use `Changelog: none` for internal changes. A fragment under `changelog.d/` is optional when a change needs a longer explanation. See `changelog.d/README.md`. Run `scripts/install-hooks.sh` once per clone and worktree: its `commit-msg` hook rejects a message CI would reject, before it is pushed, so no commit needs a rewrite and a force-push afterward.
- **Validate every outgoing commit before pushing.** Use `git log REMOTE_TIP..HEAD` with the current remote tip to identify the complete outgoing range. For each SHA, save the full message (`git show -s --format=%B SHA`) to its own file and run `python3 build-scripts/changelog_commits.py check --require MESSAGE_FILE...` on all of them, including documentation and CI commits.
  Also check each commit's author name and email, committer name and email, and full message using `git show -s --format='%an <%ae>%n%cn <%ce>%n%B' SHA`. Apply the case-insensitive extended regex from the `no-model-references` job in the shared workflow pinned by `.github/workflows/commit-hygiene.yml`. Check the actual commit metadata as well as the message. Use the authorized project identity when creating commits and resolve any failed check before pushing.
- **Decisions go into `docs/SPEC.md`** in the same change. State comes from code, not from notes. Every decision acted on, the owner's or one relayed by the coordinator, goes into every spec it touches (`docs/SPEC.md`, `docs/plugin-api.md`, ...) in that change, with its source quoted; when a spec does not yet record something you were told to do, write it in and do it, without holding the work (owner, 2026-10-16: "Spec documents need to be updated with decisions.").
- **One mechanism per job.** Consolidate duplicates; delete the dead code you replace.
- **Non-root first.** Root is used only by the rooted desktop container stack
  (`runtime-linux-root`); handheld and launcher features never need it.
- **Never** build or publish container images (primary and sibling containers are off-the-shelf
  OCI images); never put remote-streaming code in droidtop (that is the separate `windowcast`
  project); never duplicate a user's game on the device it is already on (into RAM, or from the game drive into another storage such as BlueStacks'). Sending a game to another device (handheld to handheld, computer to handheld) is allowed, and is the person's call.
- **Performance matters on a handheld.** No file, database or image work on the main thread; no
  per-game disk lookups in list rendering; nothing that grows with the square of the library.
- **XML:** never write ` -- ` inside an XML comment (it breaks the manifest merger).
- **Vendored trees** under `vendor/` are upstream code: hook or extend them, do not rewrite them.

## What you cannot do from a cloud session

You cannot reach the test device. When a change needs checking on a device, say so in the commit message
description under a heading **Needs a rig check**, with exact steps (what to open, what to press,
what to look for). The coordinator runs it on the test rig and reports back.
