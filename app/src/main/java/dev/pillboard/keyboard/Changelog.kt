package dev.pillboard.keyboard

/** What changed, newest first. The top entry is what the one-time "What's new" sheet shows after an update. */
object Changelog {
    class Entry(val title: String, val notes: List<String>)

    val entries = listOf(
        Entry("Wallpaper shell and smoother typing", listOf(
            "Build your own › Colors › Wallpaper shell: Tint, Palette or Window make the shell, keys and accent follow your wallpaper",
            "Window shows a soft copy of the wallpaper behind the keys, or a soft color mesh when Android does not share it",
            "Letters with alternates (é, ü, ñ…), hints and the @ / . keys now type the moment you touch them. Holding to pick an alternate takes the first letter back",
            "Typing Wrapped has soft sounds: a breath as the card rises, a turn, foil grains while you scratch, a glass glide for the scan, a bell when verified, ticks as numbers count up, a glide as rings and charts fill that starts a note higher on every slide, a note for every bar that rises, ticks around the hour dial, a soft tap when you hold a slide, a pluck for every slide that climbs the scale, and a quiet pad that plays under the whole story and fades out on the last slide. Switch them off under Feedback › Recap sounds",
            "Haptics: lifting your finger no longer makes the next tap feel weaker, so fast typing feels even",
            "Suggestions update right after the key feedback, with less work per key and fewer reads from the app you type in",
            "The studio sliders can no longer be pulled away by the sheet scrolling, and the cards keep their rounded corners",
        )),
        Entry("Fixes", listOf(
            "Reset all keeps your notes, snippets, saved themes and username",
            "The studio reopens after a rotation, and Back is ignored while it closes",
            "Calculator: 200+10% is now 220",
            "Backups no longer include weekly typing stats, and Android cloud backup is off",
            "The update check says so when it cannot read the release, instead of \"up to date\"",
            "Custom font Pixel is now its own font, not a copy of Monospace",
        )),
        Entry("Studio mode", listOf(
            "Build your own › Open studio: the keyboard floats over a backdrop that follows your theme",
            "The controls sit in a rounded bottom sheet: drag it down to a slim bar to judge the keyboard on its own, drag it up to edit",
            "Tap the shell, a key or Enter on the floating keyboard to change that color right away",
            "Theme › Build your own keyboard now opens the studio right away, with no page in between",
            "Update page: the changelog of one build now sits in a bottom sheet you open and close, with a button to older changes on GitHub",
            "Liquid Glass in dark mode: the press glow is fainter. Light mode is unchanged",
            "Advanced › Glow (dark mode): the light on the app's glass buttons and search bar, dimmer or brighter (0–60%), smaller or larger",
        )),
        Entry("Build your own keyboard", listOf(
            "New Custom theme: Appearance › Theme & mode › Build your own, with its own page and a live keyboard preview",
            "Pick a skin (Flat, Paper, Terminal, Mechanical, Clay, Pixel, LCD), nine colors, corner shapes, font and key motion",
            "Start from any built-in theme, then change what you like",
            "Switch between Look, Colors, Shape and Save with the tabs. Save keeps your theme under Theme, with a small share button for its short code (GKT1-…)",
            "Import a friend's code under Theme: you see a preview before it is added",
        )),
        Entry("Setup and username", listOf(
            "New first-run setup: a short animated welcome, your own username, and a quick way to switch the keyboard on",
            "Your username greets you on Home and names your weekly recap",
            "Type ;usn and a space to insert it anywhere (turn on Snippets under Extras)",
            "Change it, or run the setup again, under Advanced",
        )),
        Entry("Extras", listOf(
            "New Extras page in Settings. Everything in it is off by default, so the keyboard stays clean",
            "Snippets: type a shortcut like ;mail and a space to insert your saved text",
            "Calculator: a strip button panel built like Text editing, with Insert to type the result",
            "Weekly recap: your week in typing against last week, with 12 achievements and a Share button",
            "Turkish and Polish letters on long-press (ş ğ ı ą ć ę ł ń ś ź ż), switched on per language",
            "The keyboard's bottom corners are square now, so it sits flush on every screen",
        )),
        Entry("Glimkey v1", listOf(
            "First stable release: version 1.0",
            "Suggestions now cover 12 languages: English, Indonesian, Spanish, French, German, Portuguese, Italian, Dutch, Turkish, Polish, Swedish and Malay",
            "The language is detected from what you type, and mixed-language messages work",
            "Any other language is learned as you write, on your device",
        )),
        Entry("Updates, fixes and polish", listOf(
            "Update page in the ⋯ menu: check, download and install new builds without leaving the app",
            "Changelog: this sheet, shown once after an update, and under About",
            "Settings now run full screen, under the status bar",
            "Compact ⋯ menu that no longer covers the header",
            "Tap effects appear under your finger on 123 and ABC",
            "Caps lock now ends when you return to ABC from 123",
            "Fixed signing key: new builds install over the old one, no more conflicts",
        )),
    )

    fun text(all: Boolean): List<Entry> = if (all) entries else entries.take(1)
}
