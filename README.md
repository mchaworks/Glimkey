<div align="center">

<img src="docs/logo.png" alt="Glimkey logo" width="96" height="96">

# Glimkey

**A rounded, glassy keyboard for Android.**<br>
Liquid Glass looks, Material 3 shapes and a lot of small details that make typing feel good.

[![Build](https://img.shields.io/github/actions/workflow/status/mchaworks/Glimkey/build.yml?style=flat-square&label=build&labelColor=1C1C1E)](https://github.com/mchaworks/Glimkey/actions/workflows/build.yml)
[![License](https://img.shields.io/badge/license-MIT-8F929B?style=flat-square&labelColor=1C1C1E)](LICENSE)
![Android](https://img.shields.io/badge/Android-8.0%2B-8F929B?style=flat-square&labelColor=1C1C1E&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-100%25-8F929B?style=flat-square&labelColor=1C1C1E&logo=kotlin&logoColor=white)

[Features](#features) · [Themes](#themes) · [Install](#install) · [Build](#build-from-source) · [Contributing](#contributing)

<br>

<img src="docs/banner.png" alt="Glimkey: a rounded, glassy keyboard for Android" width="760">

</div>

<br>

## Features

| | |
|---|---|
| **Keys that move** | Rounded keys morph into pills on press and settle back with a small spring. Shift and page changes use a soft Blur Replace. |
| **Monochrome by default** | Neutral greys from the keyboard to Settings, in light and dark. Switch to Material You or any accent color under Settings > Appearance > Colors. |
| **7 full themes** | Each theme changes shape, material, motion, font and sound. See [THEMES.md](THEMES.md). |
| **Tap effects** | Ripple, Sparkle, Hearts, Bubbles, Confetti and Petals, plus a back effect behind the keys. Works with any theme. |
| **Suggestions that learn** | Word bar, next-word prediction and typo-aware auto-correct. 12 built-in languages work together, detected from what you type, and it learns any other language as you write. Learning stays on your device. |
| **Strip button** | One capsule on the word bar for Translate, Clipboard, Notes, Text editing, Emoji, Repeat last line and Settings. |
| **Haptics and sound** | Haptic style, strength and per-key feel, an adaptive mode for fast typing, and a sound pack for every theme. |
| **Private by design** | No analytics. Nothing you type leaves the phone unless you turn on Translation, and never in password fields. |

## Themes

| Theme | Look |
|---|---|
| **Liquid Glass** | Frosted shell with optional backdrop blur and glass refraction |
| **Paper** | A lined page with a red margin and index-card keys |
| **Terminal** | Black, scanlines and phosphor green |
| **Mechanical** | Metal case with dished keycaps that sink into the skirt |
| **Clay** | Soft neumorphic keys that press inward |
| **Pixel** | 8-bit notched blocks that drop onto their slab |
| **Nokia LCD** | Green LCD with a pixel grid and keypad tones |

Every theme remembers its own key shape and spacing.

## Typing

- Shift, double-tap caps lock, auto-capitalisation and double-space for a period
- Hold backspace to repeat, with adjustable delay and speed
- Slide on the space bar to move the cursor, with an optional magnifier loupe
- Smart keys: numpad in number fields, `@` in e-mail fields, `/` and `.com` in web fields
- Optional number row, key hints, one-handed mode, and iOS or Gboard layout
- Action key adapts to the field: go, search, send, done or next

## Extras

Everything under Settings › Extras is off by default, so the keyboard stays clean.

- **Snippets:** type a shortcut such as `;mail` and a space to insert your saved text
- **Calculator:** a strip button panel built like Text editing; Insert types the result. Sci opens a function block (trig, logs, powers, π, e, factorials, brackets, DEG/RAD) with a live result above the keys
- **Weekly recap:** your week in typing against last week, with 12 achievements and a Share button. Counts only, never your text
- **Fun mode:** a sparkle on the strip button. Switch it on and the space bar shows your wpm and streak live, then pops when you stop typing (rings, sparks, a result badge, a short bright sound). Counts only, never your text
- **Extra letters:** Turkish (ş ğ ı) and Polish (ą ć ę ł ń ś ź ż) letters on long-press

## Install

1. Download the latest APK from [Releases](https://github.com/mchaworks/Glimkey/releases/latest). The latest build is always published there as **v1**, automatically.
2. Install the APK, open **Glimkey**, tap **Enable**, switch it on, then tap **Switch**.

**Requirements:** Android 8.0 (API 26) or newer. Backdrop blur needs Android 12+, glass refraction needs Android 13+. Everything else falls back gracefully.

## Build from source

You need JDK 17, the Android SDK and Gradle 8.9+.

```sh
sh fonts.sh          # downloads Google Sans Rounded (OFL) into res/font
gradle assembleDebug
```

The APK ends up in `app/build/outputs/apk/debug/app-debug.apk`.

<details>
<summary><b>Project structure</b></summary>

<br>

```
app/src/main/java/dev/pillboard/keyboard/
├── PillboardService.kt        the keyboard: input, rows, strip, panels
├── KeyView.kt                 one key: press morph, preview bubble, hints
├── KbTheme.kt, KbTokens.kt    themes and everything resolved from them
├── KeyBodyDrawable.kt         keycap skins
├── GlassSurface.kt            shell and blur
├── TapFx.kt                   tap and back effects
├── SuggestCore.kt, ...        suggestions, lexicon and learning
├── Fun.kt                     Fun mode: streak, pop, sounds
├── Settings*.kt               the settings app
└── TypingSound.kt, Haptics.kt
app/src/main/assets/           dictionaries (dict/) and sound packs (sounds/)
```

</details>

## Contributing

Pull requests are welcome.

- **Languages:** English, Indonesian, Spanish, French, German, Portuguese, Italian, Dutch, Turkish, Polish, Swedish and Malay are built in. The starter dictionaries are small, and word lists from native speakers are very welcome.
- **New language:** add `<code>.txt` to `app/src/main/assets/dict/`. The format is described at the top of `en.txt`, and new files are picked up automatically.
- **New theme:** add an enum entry, a `Palette`, a font overlay and optionally a new `KeySkin`. Steps are in [THEMES.md](THEMES.md).
- **New tap effect:** add an enum entry and a branch in `burst()` and `onDraw()` in `TapFx.kt`.
- **Bug report:** [open an issue](https://github.com/mchaworks/Glimkey/issues).

Design notes are in [LIQUID_EXPRESSIVE.md](LIQUID_EXPRESSIVE.md).

## About

Glimkey is vibe coded with [Claude](https://claude.ai). The ideas, themes and feel are by [@mchaworks](https://github.com/mchaworks), and Claude writes and refactors the Kotlin. It is a human-led project with an AI pair programmer.

## License

Released under the [MIT License](LICENSE).

- **Font:** [Google Sans Rounded](https://github.com/tiwa244/Google-Sans-Rounded), SIL OFL 1.1 (see `licenses/`).
- **Sounds:** the Clay, Pixel, LCD, Glass, Paper, Terminal and Mechanical packs, and the Fun mode and Typing Wrapped cues, are generated in-house. The iOS-style and Thock packs are third-party audio for personal use only. Read `app/src/main/assets/sounds/README.txt` before redistributing builds.

<br>

<div align="center">
<sub>A <b>Glim</b>Works app</sub>
</div>
