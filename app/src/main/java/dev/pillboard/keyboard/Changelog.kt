package dev.pillboard.keyboard

/** What changed, newest first. The top entry is what the one-time "What's new" sheet shows after an update. */
object Changelog {
    class Entry(val title: String, val notes: List<String>)

    val entries = listOf(
        Entry("Tidier AI panels", listOf(
            "Grammar check and Ask AI share one look: close on the left, the title in the middle, the action on the right, in your theme's accent color",
            "Grammar check now opens a full card over the keys, so long corrections are no longer cut to one line",
            "Ask AI answers open inside the keyboard instead of a floating bubble. You type a question in a single bar above full-size keys",
            "Grammar check explains each fix under the corrected text",
            "New icons in the AI panels for close, send, check again and new chat",
            "The AI panels now open, switch and close with the same motion as Translate",
        )),
        Entry("Fun mode: levels, ranks and a race", listOf(
            "Streak levels: the space bar glows amber at 25 keys, trembles lightly in orange at 50 and catches fire in red at 100, with embers rising off it. Each level has its own color and a higher note, with a flash and a ring when you reach it. Switch it off under Extras > Fun mode > Streak levels",
            "The badge now shows a rank under your wpm and streak: Warm-up, Rolling, Turbo, Blazing or Legend. It needs both a long enough streak and enough speed, and every rank above Warm-up adds a small spark",
            "Race your best: the live numbers on the space bar now end with the gap to your best wpm, like +6 or −3. The text turns green when you are ahead of it. It shows once you have a best (a run of 15 keys or more)",
            "Combo warning: when your pause is almost long enough to end the run, the space bar blinks softly with a red outline. Type again in time and a mint ring closes on it with a small SAVED and two quick notes. Switch it off under Extras > Fun mode > Combo warning",
            "Key notes (off by default): every key plays one note of a pentatonic scale, lowest on the space bar and rising from left to right across the keyboard, so typing sounds like a melody. Turn it on under Extras > Fun mode > Key notes. It needs Sound on and can clash with a sound pack",
            "Fixed the Update page showing only \"Something went wrong\": when GitHub limits requests or blocks its API, Glimkey now reads the release from github.com instead, and when it still fails the page says why (no connection, GitHub limiting requests, no release yet)",
            "Update notification (off by default): under Update, switch on Tell me about updates and Glimkey checks GitHub once a day, only when the keyboard opens, and shows one quiet notification when a new build is out. Tapping it opens the Update page. No background service, nothing about you is sent",
            "AI features (off by default): switch them on under AI and two new features join the button at the right end of the word bar. They use Groq's free plan with a key you paste in yourself, and the AI page walks you through getting one",
            "Grammar check: opens a dock like Translate, reads the field and marks what it would change, removed words in red and their replacements in green. Fix all applies them, and it never overwrites text you changed in the meantime",
            "Ask AI: a chat in the same dock. Type your question in its box with the keyboard, Enter sends, and Insert puts the answer into the app. New chat clears it, and nothing is kept once the dock closes",
            "Text is sent only while you use one of them, only to Groq and never in password fields. The key stays on the phone and is left out of backups",
        )),
        Entry("Fun mode", listOf(
            "New strip button: Fun mode (a sparkle). Turn it on under Settings > Extras > Fun mode, then hold or swipe the strip button to pick it. Tap it to switch the game on or off",
            "While it is on, the space bar shows your speed and your streak as you type (one key = one step). The numbers appear after three keys",
            "When you stop typing, the space bar pops: a ring runs out of its edge, streaks and sparks fly off it, and a badge with your wpm and streak rises over it. The bar itself stays whole",
            "A short, bright sound plays with the pop, a bigger one for long or fast runs and a record, and a soft note every ten keys of a streak",
            "Runs shorter than 8 keys end quietly. Beat your best (runs of 15 keys or more) and the badge says NEW BEST",
            "Extras > Fun mode: sound, live numbers on the space bar, how long a pause before it pops (Quick, Normal, Relaxed), colorful or theme-colored burst, and your best run",
            "Counts only, never your text. It does not run in password fields",
        )),
        Entry("Scientific calculator", listOf(
            "Calculator: tap Sci and a block of functions grows out of the pad on its left (2nd, π, e, sin, cos, tan, ln, log, √, xʸ, ( ), x!, 1/x, ±, Ans). The pad narrows with it, the keys arrive with Blur Replace, and the panel keeps its height",
            "The top bar now shows your sum small and grey with the live result under it, so you see the answer before you press =",
            "2nd swaps sin, cos, tan, ln, log, √ and xʸ for sin⁻¹, cos⁻¹, tan⁻¹, eˣ, 10ˣ, x² and ʸ√x with the same Blur Replace as the keyboard's own labels",
            "DEG / RAD chip in the bar. sin 180° is exactly 0",
            "New engine: brackets, powers, functions, π, e, factorials and left-out multiplication (2π, 3(4)). 200+10% is still 220. Missing closing brackets are closed for you",
            "Very big or very small results switch to 1.2345E15 style. Anything it cannot calculate says Error with a small shake",
            "Sci, 2nd and DEG / RAD are remembered",
            "On a lower keyboard the calculator bar and key text shrink with the height, so the keys keep their size and the grid stays balanced. The Sci morph is lighter: one shared blur for all function keys and one layout pass per frame",
        )),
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
