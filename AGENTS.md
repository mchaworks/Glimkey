# Instructions for AI assistants working on Glimkey

Read this file first, whatever AI you are. The owner ships by zip: you edit the source, hand back a zip, and the owner
runs `glimpush.sh` (Termux), which overwrites the repo with the zip, commits "Release vX", pushes and tags. You never
run git yourself, so the zip you return **is** the commit.

## 1. Every change that a user can see or feel gets a changelog line (do not skip this)

The in-app "What's new" sheet and the Update page read `app/src/main/java/dev/pillboard/keyboard/Changelog.kt`.
Only the **first** entry is shown after an update, so:

- Add your lines to the **top** entry if it is still unreleased (the owner has not tagged it yet). Otherwise add a new
  `Entry("Short title", listOf(...))` at the very top of `entries`.
- One plain-English line per change, written for the person using the keyboard (what they notice, not which class changed).
  No file names, no internal jargon. Match the tone of the existing lines.
- Bug fixes go in as lines too ("Fixed ..."), not only features.
- Pure refactors, comments and docs with no visible effect need no line.
- If you change what a setting does, where it lives (Settings path), or its default, say so in the line.

Do this in the same turn as the code change, before you build the zip. A change without its changelog line is unfinished.

## 2. What you hand back

- A **full** project zip (not only the changed files): `glimpush.sh` runs `rsync --delete`, so anything missing from the zip
  is deleted from the repo.
- One top-level folder inside the zip (`Glimkey-main/...`), without `.git`, `build/` and `.gradle/`.
- Keep `glimpush.sh` in the zip as it is (rsync leaves the owner's copy alone, but do not rewrite it).
- Say in one or two lines what changed and what the owner should test by hand.
- If you could not compile or run the app (most chat environments have no Android SDK), say so plainly. Never claim it was tested.

## 3. Project facts worth knowing

- Kotlin, Android views (no Compose). Package `dev.pillboard.keyboard`, sources in `app/src/main/java/dev/pillboard/keyboard/`.
- `PillboardService.kt` is the keyboard itself; `KeyView.kt` is a key; `KbTokens.kt` turns a theme into colors and shapes;
  `GlassSurface.kt` paints the shell; `SettingsActivity.kt` and `SettingsUi.kt` are the app, including the theme studio.
- The theme builder is `CustomTheme.kt` (saved, shared as `GKT1-...` codes). A new theme field needs: a `K_*` key in the
  `KEYS` list, `load`, `write`, `toCode` and `decode`, so it survives save, share and reset.
- Typing runs on the main thread. Keep work on the key path small: no per-key allocations or logging, no repeated
  `InputConnection` reads, no blocking IO. Feedback (haptic, sound, animation) comes before suggestions.
- Preferences are read through `Prefs`; the theme studio edits a draft (`cd_` keys) that only becomes the live theme on Save/Done.
- Version numbers come from CI (`APP_VERSION`, `GITHUB_RUN_NUMBER`): do not hard-code a version in Gradle.

## 4. Style of work

- Make the change the owner asked for; do not rewrite unrelated code.
- Check braces and imports of every file you touch (there may be no compiler available).
- When a change has a limit or a trade-off, tell the owner instead of hiding it.
