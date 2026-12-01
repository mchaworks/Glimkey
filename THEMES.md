# Glimkey themes

Settings > Appearance > Theme & mode. A theme changes geometry, palette, keycap material, motion and font, not just colours.

| Theme | Shell | Keycap | Press | Font |
|---|---|---|---|---|
| Liquid Glass | frosted, blur / AGSL | flat tonal, 10dp | scale + corner spring | Google Sans Rounded |
| Paper | lined page, red margin | index card, hard shadow, ink border | card lies flat | serif |
| Terminal | black, scanlines, green edge | outlined block | inverts to solid phosphor | monospace |
| Mechanical | metal case, bevel | dished cap in a skirt | cap sinks into the skirt | sans-serif-medium |
| Clay | soft flat shell | neumorphic: light + dark shadow pair | key sinks inward (inner shadow) | Google Sans Rounded |
| Pixel | dark indigo, dither | notched 8-bit block on a hard slab | block drops onto its slab, fills yellow | monospace bold (or `assets/fonts/pixel.ttf`) |
| Nokia LCD | green LCD, pixel grid | ink outline, LCD ghost shadow | fills solid ink | sans-serif-condensed bold |

Each of the three newest themes has its own typing sound (`assets/sounds/{neu,pixel,lcd}`). Settings > Feedback > Typing sound > Sound style defaults to
"Follow theme"; the older themes keep the iOS pack. Pick any other style to override.

Code map: `KbTheme.kt` (themes + palettes), `KbTokens` (resolves everything from the theme), `KeyBodyDrawable` (keycap skins),
`GlassSurfaceDrawable.drawThemed` (shell / popups), `ThemePicker.kt` (settings miniatures).
Non-glass themes ignore the accent (Monochrome by default, Material You, presets), blur and lens settings (hidden in Settings). Key shape / spacing are stored per theme.
To add a theme: add an enum entry, a `Palette`, a font overlay and (optionally) a new `KeySkin`.

## Tap effects (separate from themes)

Settings > Appearance > Effects > Tap effect. This is its own setting, so any effect works on any theme (like Samsung Keys Cafe):
Off, Ripple, Sparkle, Hearts, Bubbles, Confetti, Petals. "Tap effect color" picks Auto (each effect's own colours),
Theme accent, or Rainbow. Code: `TapFx.kt` (`TapEffect` + `TapFxView`, an untouchable overlay above the keys); `KeyView` calls
`tapFx.burst()` on press, after the input, haptic and sound. To add one: add an enum entry and a branch in `burst()` / `onDraw()`.

**Back effect** (Settings > Appearance > Effects > Back effect): drawn behind the keys, on the shell, so it shows through the gaps and around the keycaps.
Off, Press glow (the built-in glass glow, moved here from Appearance; still the default on Liquid Glass, Android 13+), Paint splat (irregular blob + droplets), Glow bloom, Ink spread. It shares "Tap effect color" and can be combined with a front tap effect.
Code: `BackEffect` + `TapFxBackView` in `TapFx.kt` (child 0 of the host, under the key rows, clipped to the shell shape).

## Custom theme (Build your own)

`CustomTheme.kt` holds the user's theme: skin, 5 corner/spacing values, 9 colours (`ColorSlot`), font and key motion.
It is stored as separate `ct_*` preferences, so the normal sliders, Reset and Back up work on it. `KbTheme.CUSTOM`
resolves its skin, geometry and palette through `KbTokens` (which reads `CustomTheme`), so every component draws it
like a built-in theme. Edits bump `ct_rev`, which makes the keyboard service rebuild.

Saved themes: `ct_saved` holds a JSON array of share codes (max 12), shown under Theme with a small share button.
Share code: `GKT1-` + URL-safe base64 of deflated JSON (`v`, `n`, `s`, `f`, `m`, `g[5]`, `c[9]` as AARRGGBB).
`CustomTheme.decode` whitelists enums, clamps numbers and caps the size; nothing in a code is executed.

Library rules: saving under a name that is already taken asks before replacing it, and a full library (12) says which theme it would drop.
An imported code never overwrites a theme: a taken name gets a number ("Name 2"). `ct_rev` only ever goes up (Reset and Restore bump it, Restore ignores the
backed-up value), so the keyboard always rebuilds after the custom theme changes.
