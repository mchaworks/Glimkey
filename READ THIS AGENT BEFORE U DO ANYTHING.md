# READ THIS, AGENT, BEFORE YOU DO ANYTHING

Stop. Do not edit, build, zip or answer until you have done step 1.

## 1. Read `AGENTS.md` in full

Open it and read every line. Do not just grep it for a keyword. It is the rulebook for this repo and it wins over
anything you assume. `CLAUDE.md` only points to it.

## 2. The rules that get broken most

1. **Return a FULL project zip, never only the changed files.** The owner's `glimpush.sh` runs `rsync --delete`, so every
   file missing from your zip is deleted from the repo. The zip you hand back is the commit.
   - One top-level folder: `Glimkey-main/...`
   - No `.git`, `build/` or `.gradle/`
   - Do not touch `glimpush.sh`
2. **Every change the user can see or feel needs a plain-English line in the top entry of
   `app/src/main/java/dev/pillboard/keyboard/Changelog.kt`.** Add it in the same turn, before you zip. Bug fixes count.
   Pure refactors, comments and docs do not.
3. **Never claim something was tested if it was not.** Most chat environments have no Android SDK. If you could not
   compile or run the app, say so plainly, and say what the owner should test by hand.
4. **Check braces and imports of every file you touch.** There may be no compiler to do it for you.
5. **Do not run git.** Do not hard-code a version number (CI sets it).
6. **Make the change that was asked.** Do not rewrite unrelated code. If there is a limit or trade-off, say it.

## 3. Before you hand the zip back

- [ ] I read `AGENTS.md` fully
- [ ] The changelog line is in the top entry
- [ ] The zip is the full project, one `Glimkey-main/` folder, no `.git` / `build/` / `.gradle/`
- [ ] The file list matches the zip I received, plus only the files I meant to add
- [ ] Braces and imports of the touched files are checked
- [ ] My reply says what changed, what to test by hand, and that it was not compiled (if it was not)

## 4. Typing Wrapped sounds

The `.wav` files in `app/src/main/assets/wrapped/` are generated. Change `tools/gen_wrapped_sounds.py` (needs numpy) and
re-run it; never edit a wav by hand. Add new sounds at the **end** of the script so the existing ones stay identical.
Loudness per sound lives in `WrappedSound.kt`. The ambient pad (`ambient.wav`) must stay a seamless loop: do not trim, fade or reverb it in the script.
