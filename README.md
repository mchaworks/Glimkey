<div align="center">

<img src="docs/banner.png" alt="Glimkey: a rounded, glassy keyboard for Android" width="760">

[![Build APK](https://github.com/mchaworks/Glimkey/actions/workflows/build.yml/badge.svg)](https://github.com/mchaworks/Glimkey/actions/workflows/build.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-1C1C1E.svg)](LICENSE)
![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-1C1C1E)

</div>

## Features

- **Rounded keys** that morph into pills on press and settle with a small spring.
- **Monochrome by default.** Material You or any accent color in Settings.
- **7 themes** with their own shape, material, motion, font and sound. See [THEMES.md](THEMES.md).
- **Tap effects:** Ripple, Sparkle, Hearts, Bubbles, Confetti, Petals.
- **Suggestions that learn.** Indonesian and English at the same time, all on your device.
- **Strip button:** Translate, Clipboard, Notes, Text editing, Emoji, Settings.
- **Haptics and typing sound** for every theme.
- **Private.** No analytics. Nothing leaves the phone unless you turn on Translation.

## Install

1. Open the [Actions](https://github.com/mchaworks/Glimkey/actions) tab, pick the latest successful run and download the APK artifact.
2. Install it, open **Glimkey**, tap **Enable**, then **Switch**.

Requires Android 8.0 (API 26) or newer. Blur needs Android 12+, glass refraction 13+.

## Build

JDK 17, Android SDK and Gradle 8.9+.

```sh
sh fonts.sh
gradle assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`

## Contributing

PRs are welcome. New language: add `<code>.txt` to `app/src/main/assets/dict/`. New theme: see [THEMES.md](THEMES.md). Bugs: [open an issue](https://github.com/mchaworks/Glimkey/issues). Design notes: [LIQUID_EXPRESSIVE.md](LIQUID_EXPRESSIVE.md).

## License

[MIT](LICENSE). Font: [Google Sans Rounded](https://github.com/tiwa244/Google-Sans-Rounded), SIL OFL 1.1 (`licenses/`). Sound pack notes: `app/src/main/assets/sounds/README.txt`.

<div align="center">
<sub>A <b>Glim</b>Works app · Vibe coded with <a href="https://claude.ai">Claude</a></sub>
</div>
