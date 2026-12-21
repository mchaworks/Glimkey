package dev.pillboard.keyboard

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import androidx.core.view.doOnLayout
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import android.os.SystemClock
import android.graphics.drawable.ColorDrawable
import android.widget.FrameLayout
import com.example.liquidglass.LiquidGlassView
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/** Home + subpages (Typing, Appearance, Feedback, Advanced, About) with search. One activity, in-place navigation. */
class SettingsActivity : Activity() {

    private enum class Page(val label: String, val sub: String, val icon: Int = 0, val parent: Page? = null) {
        HOME("Glimkey", ""),
        TYPING("Typing", "Suggestions, auto-correction, cursor, key timing, stats", R.drawable.ic_set_typing),
        TRANSLATE("Translation", "Translate button, service, target language", R.drawable.ic_translate, parent = LAYOUT),
        AI("AI", "Grammar check, Ask AI, your free Groq key", R.drawable.ic_ai_chat, parent = LAYOUT),
        FUN("Fun mode", "Sound, live numbers, effects", R.drawable.ic_fun, parent = LAYOUT),
        EXTRAS("Extras", "Snippets, extra letters", R.drawable.ic_set_extras),
        APPEARANCE("Appearance", "Theme, colors, glass, key size and shape, effects", R.drawable.ic_set_palette),
        LOOK_THEME("Theme & mode", "Keyboard theme, light / dark", R.drawable.ic_set_theme, parent = APPEARANCE),
        LOOK_BUILDER("Build your own", "Look, colors, shape, save", R.drawable.ic_add, parent = LOOK_THEME),
        LOOK_COLOR("Colors", "Accent color, three-tone accent", R.drawable.ic_set_look, parent = APPEARANCE),
        LOOK_GLASS("Glass & blur", "Backdrop blur, tint, key opacity, refraction, lens", R.drawable.ic_set_glass, parent = APPEARANCE),
        LOOK_KEYS("Keys", "Height, shape, spacing, popup", R.drawable.ic_set_keys, parent = APPEARANCE),
        LOOK_FX("Effects", "Tap and back effects, animation", R.drawable.ic_set_sparkle, parent = APPEARANCE),
        LAYOUT("Layout", "Style, number row, hints, one-handed, strip button, emoji", R.drawable.ic_set_layout),
        FEEDBACK("Feedback", "Haptics and typing sound", R.drawable.ic_set_feedback),
        ADVANCED("Advanced", "Glow, learned data, backup and restore, reset", R.drawable.ic_set_more),
        ABOUT("About", "Version, license, credits", R.drawable.ic_set_info),
        UPDATE("Update", "Check for a newer build", R.drawable.ic_set_update),
    }

    /** 0 = Home, 1 = a page, 2 = a sub-page; going deeper arrives from the right. */
    private fun depth(p: Page): Int = when { p == Page.HOME -> 0; p.parent == null -> 1; p.parent?.parent == null -> 2; else -> 3 }
    private fun isPreviewPage(p: Page) = p.parent == Page.APPEARANCE || p == Page.LAYOUT
    private fun up() = go(page.parent ?: Page.HOME)
    /** True while the studio is on screen: it floats over the Build your own page. */
    private fun building() = studio != null

    /** Single source of truth: pages and search both render from this list. */
    private class Item(val page: Page, val title: String, val keys: String, val group: String = "", val visible: () -> Boolean = { true }, val make: () -> View)

    private companion object { const val REPO = "https://github.com/mchaworks/Glimkey"; const val REQ_NOTIFY = 71 }

    private lateinit var ui: SettingsUi
    private lateinit var scroll: ScrollView
    private lateinit var col: LinearLayout
    private lateinit var top: LinearLayout
    private lateinit var body: LinearLayout
    private var status: android.widget.TextView? = null
    private var previewHolder: LinearLayout? = null
    private var clSheet: ChangelogSheet? = null        // Update page: the changelog of one build, a bottom sheet that opens and closes
    private var studioClosing = false                  // the studio is fading out: Back must not also leave the page underneath
    private var wrapped: WrappedScreen? = null         // Typing Wrapped layer (scratch card, then stories), null when closed
    private var studio: BuilderStudio? = null          // studio mode of the theme builder: floating keyboard + minimizable sheet
    // fixed iOS-style nav bar: back button, small title that fades in once the large title scrolls away, hairline
    private lateinit var nav: FrameLayout
    private lateinit var navBack: View
    private lateinit var navBrand: View      // Home: logo + name as a glass capsule, in place of the large title
    private lateinit var navMore: View       // Home: round glass "more" button (opens About)
    private lateinit var navTitle: BlurTextView
    private lateinit var navLogo: ImageView     // the mark in the brand capsule: the opening flies the splash logo onto it
    private lateinit var menuRoot: FrameLayout  // the window-sized stack: the top-right menu grows out of its button inside it
    private var menu: MenuMorph? = null
    private var splashReady = false
    private var greetPending = false                  // the Home greeting still has to blur in (cold open, or right after the setup)
    private var setup: SetupScreen? = null          // first-run setup layer, null once it is done
    private lateinit var searchBar: View          // iOS 26: a glass capsule floating at the bottom of Home
    private lateinit var searchInput: EditText
    private var searchSilent = false               // true while the code (not the user) edits the field
    private var insetBottom = 0
    private lateinit var pinned: FrameLayout       // live keyboard preview, pinned under the nav bar (Appearance only)
    private lateinit var content: FrameLayout     // the page area under the nav bar: what Blur Replace and the container morph work on
    private lateinit var pageBox: LinearLayout     // pinned preview + scroll; the new page opens out of the tapped row as this
    private lateinit var motion: SettingsMotion
    private var pageDir = BlurDir.LEFT             // deeper pages arrive from the right, back arrives from the left
    private val rowFor = HashMap<Page, View>()     // the home rows, so Back can fold the page into the row it came from
    private var blurStatusValue: BlurTextView? = null
    private var lastPreviewAt = 0L
    private var testInput: EditText? = null
    private var tryHeader: View? = null
    private var page = Page.HOME
    private var query = ""

    private val blurOk get() = Build.VERSION.SDK_INT >= 31 &&
        (getSystemService(WINDOW_SERVICE) as WindowManager).isCrossWindowBlurEnabled

    /** What the system actually allows right now, so a blur that "does nothing" has a visible reason. */
    private fun blurStatus(): String = when {
        Build.VERSION.SDK_INT < 31 -> "Needs Android 12+"
        !blurOk -> when {
            getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true -> "Blocked: battery saver is on"
            runCatching { android.provider.Settings.Global.getInt(contentResolver, "disable_window_blurs", 0) }.getOrDefault(0) == 1 ->
                "Blocked: Developer options"
            else -> "Blocked by system"
        }
        Prefs.bool(this, "blur", false) -> "Active"
        else -> "Available, off"
    }

    private val items: List<Item> by lazy {
        listOf(
            Item(Page.TYPING, "Suggestions", "word bar predictions", group = "Suggestions") { ui.toggle("Suggestions", "Word bar above the keys", "suggest", true) },
            Item(Page.TYPING, "Auto-correction", "fix typos undo", group = "Suggestions") { ui.toggle("Auto-correction", "Fix common typos on space, backspace undoes", "autocorrect", true) },
            Item(Page.TYPING, "Learn from typing", "learn personalize words adaptive memory privacy", group = "Suggestions") {
                ui.toggle("Learn from typing", "Remembers your words and word pairs on this device only. Never in password, email, web address or incognito fields.", "learn", true)
            },
            Item(Page.TYPING, "Auto-capitalization", "capital sentence shift", group = "Writing") { ui.toggle("Auto-capitalization", "Capital letter at the start of sentences", "autocap", true) },
            Item(Page.TYPING, "Keep Shift on 123", "caps lock shift numbers symbols abc 123 switch stay", group = "Writing") {
                ui.toggle("Keep Shift on 123", "Shift stays on when you switch to numbers and back. Caps lock always ends when you return to ABC", "keepcaps", true)
            },
            Item(Page.TYPING, "Double-space period", "dot full stop", group = "Writing") { ui.toggle("Double-space period", "Tap space twice to insert a period", "dblspace", true) },
            Item(Page.TYPING, "Space bar cursor", "slide swipe cursor move space", group = "Cursor") { ui.toggle("Space bar cursor", "Slide on the space bar to move the cursor", "spaceslide", true) },
            Item(Page.TYPING, "Cursor loupe", "magnifier loupe cursor space slide glass zoom", group = "Cursor") { ui.toggle("Cursor loupe", "Shows a magnifier with the text around the cursor while you slide on the space bar. Never in password fields.", "cursorloupe", true) },
            Item(Page.TYPING, "Long-press delay", "hold accents alternate characters hint time slow fast ms", group = "Key timing") {
                ui.slider("Long-press delay", 200, 600, "longpress_ms", 350, listOf("Fast" to 250, "Standard" to 350, "Slow" to 500), unit = " ms") { }
            },
            Item(Page.TYPING, "Backspace repeat delay", "hold backspace delete repeat start wait ms", group = "Key timing") {
                ui.slider("Backspace repeat delay", 200, 700, "repeat_delay", 400, listOf("Quick" to 280, "Standard" to 400, "Patient" to 600), unit = " ms") { }
            },
            Item(Page.TYPING, "Backspace repeat speed", "hold backspace delete repeat speed interval fast slow ms", group = "Key timing") {
                ui.slider("Backspace repeat speed", 20, 120, "repeat_ms", 45, listOf("Fast" to 25, "Standard" to 45, "Slow" to 80), unit = " ms") { }
            },
            Item(Page.TYPING, "Collect typing stats", "statistics speed wpm counter privacy off", group = "Statistics") {
                ui.toggle("Collect typing stats", "Count keys, words and speed. Never the text, never in password fields", TypingStats.PREF, true)
            },
            Item(Page.TYPING, "Typing stats", "statistics speed wpm words keys accuracy counter", group = "Statistics") {
                ui.link("Typing stats", "Speed, keys and words. Counts only, never your text") { showTypingStats() }
            },
            Item(Page.TRANSLATE, "Translation", "translate online language word bar") {
                ui.toggle("Translation", "Adds a translate button to the word bar. While translate mode is open, the text of the field you are typing in is sent to the service chosen below. Never used in password fields.", "translate", false) { renderBody() }
            },
            Item(Page.TRANSLATE, "Service", "translate provider google mymemory libre online", group = "Service", visible = { translateOn() }) {
                ui.value("Service", Translator.provider(this).label) { pickProvider() }
            },
            Item(Page.TRANSLATE, "Target language", "translate language target default system", group = "Service", visible = { translateOn() }) {
                ui.value("Target language", Languages.nameOf(this, targetCode())) { pickTarget() }
            },
            Item(Page.TRANSLATE, "Server URL", "translate libre server url host", group = "Service", visible = { translateOn() && Translator.provider(this) == Translator.Provider.LIBRE }) {
                ui.value("Server URL", Prefs.str(this, "tr_url", "").ifEmpty { "Not set" }) { editText("Server URL", "tr_url", false) }
            },
            Item(Page.TRANSLATE, "API key", "translate libre key token", group = "Service", visible = { translateOn() && Translator.provider(this) == Translator.Provider.LIBRE }) {
                ui.value("API key", if (Prefs.str(this, "tr_key", "").isEmpty()) "Optional" else "Set") { editText("API key", "tr_key", true) }
            },
            Item(Page.AI, "AI features", "ai grammar check proofread ask chat assistant groq llama api key") {
                ui.toggle("AI features", "Adds Grammar check and Ask AI to the word bar button. Needs a free Groq key.", AiConfig.ON, false) { renderBody(animate = true) }
            },
            Item(Page.EXTRAS, "Snippets", "snippets text shortcut expand abbreviation macro replace email", group = "Snippets") {
                ui.toggle("Snippets", "Type a shortcut like ;mail and a space to swap in your saved text. Never in password fields.", Snippets.PREF, false) { renderBody(animate = true) }
            },
            Item(Page.EXTRAS, "Manage snippets", "snippets shortcuts add edit delete list", group = "Snippets", visible = { Snippets.enabled(this) }) {
                ui.value("Manage snippets", "${Snippets.all(this).size} saved") { showSnippets() }
            },
            Item(Page.FUN, "Fun mode", "fun mode game streak wpm speed typing space bar pop explosion party sparkle", group = "Fun mode") {
                ui.toggle("Fun mode", "Adds a sparkle button to the strip. Tap it to switch the game on: the space bar shows your speed (wpm) and your streak while you type, then pops when you stop. Counts only, never your text.", FunMode.PREF, false) { renderBody() }
            },
            Item(Page.FUN, "Fun mode sound", "fun mode sound pop bell chime volume", group = "Fun mode", visible = { FunMode.enabled(this) }) {
                ui.toggle("Sound", "A short bright sound when the space bar pops, and a soft note every ten keys of a streak. Silent mode mutes it.", FunMode.SOUND, true) { if (it) FunSound.preview(this) }
            },
            Item(Page.FUN, "Live numbers", "fun mode live numbers wpm streak space bar show", group = "Fun mode", visible = { FunMode.enabled(this) }) {
                ui.toggle("Live numbers", "Show wpm and streak on the space bar while you type, and how far you are from your best wpm (+6 when you are past it, in green). Off: you only see the pop at the end.", FunMode.LIVE, true)
            },
            Item(Page.FUN, "Streak levels", "fun mode streak levels glow shake fire on fire 25 50 100 combo", group = "Fun mode", visible = { FunMode.enabled(this) }) {
                ui.toggle("Streak levels", "The space bar changes as your streak climbs: it glows at 25 keys, trembles lightly at 50 and catches fire at 100, each level with a higher note.", FunMode.LEVELS, true)
            },
            Item(Page.FUN, "Combo warning", "fun mode combo warning blink pause saved streak break", group = "Fun mode", visible = { FunMode.enabled(this) }) {
                ui.toggle("Combo warning", "The space bar blinks when your pause is almost long enough to end the run. Type again in time and the run is saved.", FunMode.WARN, true)
            },
            Item(Page.FUN, "Key notes", "fun mode key notes melody pentatonic scale music tone typing sound", group = "Fun mode", visible = { FunMode.enabled(this) }) {
                ui.toggle("Key notes", "Every key plays one note of a pentatonic scale, so typing sounds like a melody. Needs Sound on. Off by default: it can clash with a sound pack.", FunMode.NOTES, false) { if (it) FunSound.previewNote(this) }
            },
            Item(Page.FUN, "Pop after", "fun mode pop delay stop typing idle quick relaxed", group = "Fun mode", visible = { FunMode.enabled(this) }) {
                ui.segmentRow("Pop after", FunMode.IDLE, "1200", listOf("800" to "Quick", "1200" to "Normal", "2000" to "Relaxed")) { }
            },
            Item(Page.FUN, "Burst colors", "fun mode burst colors colours theme colorful", group = "Fun mode", visible = { FunMode.enabled(this) }) {
                ui.segmentRow("Burst colors", FunMode.COLOR, "mix", listOf("mix" to "Colorful", "accent" to "Theme")) { }
            },
            Item(Page.FUN, "Your best", "fun mode best record wpm streak", group = "Fun mode", visible = { FunMode.enabled(this) }) {
                val w = Prefs.int(this, FunMode.BEST_WPM, 0); val s = Prefs.int(this, FunMode.BEST_STREAK, 0)
                ui.value("Your best", if (w == 0 && s == 0) "Not yet" else "$w wpm \u00B7 \u00D7$s", "Runs of 15 keys or more count") { }
            },
            Item(Page.EXTRAS, "Turkish letters", "turkish ş ğ ı long press hold alternate extra letters accents", group = "Extra letters") {
                ui.toggle("Turkish letters", "ş, ğ and ı when you hold S, G and I", "alts_tr", false)
            },
            Item(Page.EXTRAS, "Polish letters", "polish ą ć ę ł ń ś ź ż long press hold alternate extra letters accents", group = "Extra letters") {
                ui.toggle("Polish letters", "ą, ć, ę, ł, ń, ś, ź and ż when you hold their keys", "alts_pl", false)
            },
            Item(Page.LOOK_THEME, "Theme", "theme style paper terminal mechanical liquid glass skin look") {
                ui.themePicker(
                    onEdit = { v -> go(Page.LOOK_BUILDER, v) }, onShare = { shareTheme(it) }, onUseSaved = { useSaved(it) },
                    onDeleteSaved = { confirmDeleteSaved(it) },
                ) { refreshPreview(); renderBody() }
            },
            Item(Page.LOOK_THEME, "Build your own keyboard", "custom theme builder studio create make own design skin font motion color colour shape radius save name share code import", group = "Custom") { pageLink(Page.LOOK_BUILDER) },
            Item(Page.LOOK_THEME, "Import from code", "import paste code gkt theme friend share", group = "Custom") {
                ui.action("Import from code", "Paste a theme code. It is added to your themes") { importTheme() }
            },
            // one mode for the keyboard AND this app: recreate so both wear it
            Item(Page.LOOK_THEME, "Mode", "dark light night theme mode system appearance") {
                ui.segmentRow("Mode", "mode", "system", listOf("system" to "System", "light" to "Light", "dark" to "Dark")) { recreate() }
            },
            Item(Page.LOOK_COLOR, "Accent color", "palette preset color material you dynamic wallpaper pixel style hue custom tonal vivid muted bold", visible = { KbTheme.current(this).isGlass }) {
                ui.accent { refreshPreview() }
            },
            Item(Page.LOOK_COLOR, "Three-tone accent", "primary secondary tertiary pixel material you colors palette accent", visible = { KbTheme.current(this).isGlass }) {
                ui.toggle("Three-tone accent", "Like Pixel: primary on Enter, secondary on special keys, tertiary on Shift", "tritone", true,
                    onChange = { refreshPreview(); renderBody() })
            },
            Item(Page.LOOK_GLASS, "Glass look", "preset quick frosted clear smooth ios liquid apply blur keys one tap", visible = { KbTheme.current(this).isGlass }) {
                ui.action("Apply glass look", "Blur on, heavy blur, light tint, flat keys like iOS 26: one tap") {
                    Prefs.setBool(this, "blur", true); Prefs.setInt(this, "blur_radius", GlassDefaults.PRESET_RADIUS)
                    Prefs.setInt(this, "blur_tint", GlassDefaults.PRESET_TINT); Prefs.setInt(this, "key_alpha", GlassDefaults.PRESET_KEY_ALPHA); Prefs.setInt(this, "key_tint", 100)
                    renderBody(animate = true); refreshPreview()
                    android.widget.Toast.makeText(this, "Glass look applied", android.widget.Toast.LENGTH_SHORT).show()
                }
            },
            Item(Page.LOOK_GLASS, "Blur background", "frosted glass", group = "Backdrop", visible = { KbTheme.current(this).isGlass }) {
                ui.toggle("Blur background",
                    if (blurOk) "Liquid Glass backdrop blur" else "Glass tint fallback; system blur unavailable",
                    "blur", false, enabled = true, onChange = { blurStatusValue?.setTextBlur(blurStatus()); renderBody() })
            },
            Item(Page.LOOK_GLASS, "Blur status", "blur glass system available blocked", group = "Backdrop", visible = { KbTheme.current(this).isGlass }) {
                ui.info("Blur status", blurStatus()).also { blurStatusValue = it.findViewWithTag<BlurTextView>("value") }
            },
            Item(Page.LOOK_GLASS, "Blur strength", "blur radius smooth wide soft blotchy patchy sharp heavy", group = "Backdrop", visible = { KbTheme.current(this).isGlass }) {
                ui.slider("Blur strength", 10, 64, "blur_radius", GlassDefaults.BLUR_RADIUS, listOf("Soft" to 24, "Standard" to GlassDefaults.BLUR_RADIUS, "Heavy" to 62)) { }
            },
            Item(Page.LOOK_GLASS, "Blur tint", "blur tint opacity transparency glass shell frosted clear see through", group = "Backdrop", visible = { KbTheme.current(this).isGlass }) {
                ui.slider("Blur tint", 10, 100, "blur_tint", 62, listOf("Clear" to 30, "Standard" to 62, "Frosted" to 85), unit = "%") { refreshPreview() }
            },
            Item(Page.LOOK_GLASS, "Key opacity", "glass keys keycap transparent translucent see through blur clear frosted solid", group = "Keys and edge", visible = { KbTheme.current(this).isGlass }) {
                ui.slider("Key opacity", 30, 100, "key_alpha", 100, listOf("Clear" to 45, "Frosted" to 70, "Solid" to 100), unit = "%") { refreshPreview() }
                ui.slider("Key depth", 0, 100, "key_depth", 0, listOf("Flat" to 0, "Soft" to 40, "Raised" to 80), unit = "%") { refreshPreview() }
            },
            Item(Page.LOOK_GLASS, "Key blur tint", "key tint blur glass keys keycap frosted clear see through opacity backdrop", group = "Keys and edge", visible = { KbTheme.current(this).isGlass && Prefs.bool(this, "blur", false) }) {
                ui.slider("Key blur tint", 30, 100, "key_tint", 100, listOf("Clear" to 45, "Frosted" to 70, "Solid" to 100), unit = "%") { refreshPreview() }
            },
            Item(Page.LOOK_GLASS, "Liquid refraction", "glass refraction edge bevel dispersion bend background shell", group = "Keys and edge", visible = { KbTheme.current(this).isGlass }) {
                ui.toggle("Liquid refraction",
                    if (Build.VERSION.SDK_INT >= 33) "The glass edge bends the keys near it, with a faint color fringe" else "Needs Android 13+",
                    "refract", false, enabled = Build.VERSION.SDK_INT >= 33, onChange = { refreshPreview() })
            },
            Item(Page.LOOK_GLASS, "Frosted key preview", "frosted blur glass key preview bubble popup", group = "Key preview", visible = { KbTheme.current(this).isGlass }) {
                ui.toggle("Frosted key preview",
                    if (Build.VERSION.SDK_INT >= 31) "Key preview blurs the keys under it (light, no lens)" else "Needs Android 12+, using the plain bubble",
                    "preview_blur", true, enabled = Build.VERSION.SDK_INT >= 31, onChange = { renderBody(animate = true) })
            },
            Item(Page.LOOK_GLASS, "Preview blur strength", "frosted blur key preview bubble popup soft heavy sharp live", group = "Key preview", visible = { KbTheme.current(this).isGlass && frostedPreviewOn() }) {
                ui.slider("Preview blur strength", 0, 16, "preview_blur_amt", 10, listOf("Soft" to 5, "Standard" to 10, "Heavy" to 16)) { }
            },
            Item(Page.LOOK_GLASS, "Preview tint", "frosted key preview bubble popup tint opacity clear see through frosted", group = "Key preview", visible = { KbTheme.current(this).isGlass && frostedPreviewOn() }) {
                ui.slider("Preview tint", 10, 90, "preview_blur_tint", 43, listOf("Clear" to 25, "Standard" to 43, "Frosted" to 70), unit = "%") { }
            },
            Item(Page.LOOK_GLASS, "Liquid lens", "refraction lens magnifier key preview glass", group = "Key preview", visible = { KbTheme.current(this).isGlass }) {
                ui.toggle("Liquid lens",
                    if (Build.VERSION.SDK_INT >= 33) "Key preview refracts the keys around it (heavier: can lag)" else "Needs Android 13+, using the plain bubble",
                    "lens", false, enabled = Build.VERSION.SDK_INT >= 33)
            },
            Item(Page.LOOK_KEYS, "Key height", "size tall short dp", group = "Size") {
                ui.slider("Key height", 42, 62, "key_h", 50, listOf("Short" to 44, "Standard" to 50, "Tall" to 58)) { refreshPreview() }
            },
            Item(Page.LOOK_KEYS, "Key height (landscape)", "size tall short dp horizontal sideways rotate", group = "Size") {
                ui.slider("Key height (landscape)", 30, 62, "key_h_land", 42, listOf("Short" to 36, "Standard" to 42, "Tall" to 50)) { }
            },
            Item(Page.LOOK_KEYS, "Key shape", "radius corner round square", group = "Shape") {
                ui.slider("Key shape", 2, 20, KbTheme.current(this).keyRKey, KbTheme.current(this).keyRadiusDp, listOf("Square" to 2, "Standard" to KbTheme.current(this).keyRadiusDp, "Round" to 18)) { refreshPreview() }
            },
            Item(Page.LOOK_KEYS, "Key spacing", "gap margin tight", group = "Shape") {
                ui.slider("Key spacing", 2, 6, KbTheme.current(this).keyGapKey, KbTheme.current(this).keyGapDp, listOf("Tight" to 2, "Standard" to KbTheme.current(this).keyGapDp, "Roomy" to 5)) { refreshPreview() }
            },
            Item(Page.LOOK_KEYS, "Key preview", "popup bubble character magnify", group = "Popup") {
                ui.toggle("Key preview", "Floating character bubble above the pressed key", "keypreview", true)
            },
            Item(Page.LOOK_FX, "Tap effect", "tap effect animation ripple sparkle hearts bubbles confetti petals keys cafe", group = "Tap and back effects") {
                ui.cycle("Tap effect", TapEffect.PREF, TapEffect.current(this).id, TapEffect.STYLES) { renderBody(animate = true) }
            },
            Item(Page.LOOK_FX, "Back effect", "back effect behind keys press glow paint splat glow ink bloom", group = "Tap and back effects") {
                ui.cycle("Back effect", BackEffect.PREF, BackEffect.current(this).id, BackEffect.styles(this)) { refreshPreview(); renderBody(animate = true) }
            },
            Item(Page.LOOK_FX, "Tap effect color", "tap effect color rainbow accent", group = "Tap and back effects",
                visible = { TapEffect.current(this) != TapEffect.OFF || BackEffect.current(this).let { it != BackEffect.OFF && it != BackEffect.PRESS_GLOW } }) {
                ui.cycle("Tap effect color", TapEffect.COLOR_PREF, "auto", TapEffect.COLORS) { }
            },
            Item(Page.LOOK_FX, "Lighter key animation", "blur replace shift page switch lag smooth fast light performance gpu", group = "Performance") {
                ui.toggle("Lighter key animation", "Shift and page changes fade and drift the letters without the GPU blur (smoother on weaker phones). Applies the next time the keyboard rebuilds.",
                    "blur_text_lite", false)
            },
            Item(Page.LAYOUT, "Layout style", "layout gboard ios style symbols bottom row enter emoji comma google apple", group = "Layout") {
                ui.cycle("Layout style", "layout_style", "ios", listOf("ios" to "iOS", "gboard" to "Gboard")) { refreshPreview(); renderBody() }
            },
            Item(Page.LAYOUT, "Number row", "digits numbers top", group = "Layout") { ui.toggle("Number row", "Show 1–0 above the letters", "numrow", false) { refreshPreview() } },
            Item(Page.LAYOUT, "Key hints", "hint symbol long press hold gboard number punctuation top right", group = "Layout") {
                ui.toggle("Key hints", "A small symbol on each letter key; hold the key to type it. Letters then type on release, and hold no longer shows accents like é", "keyhint", false) { refreshPreview() }
            },
            Item(Page.LAYOUT, "Smart keys", "field numpad number phone email url web at slash dot com adapt", group = "Layout") {
                ui.toggle("Smart keys", "Numpad in number fields, @ in e-mail fields, / and .com in web fields", "fieldaware", true)
            },
            Item(Page.LAYOUT, "One-handed mode", "thumb left right shrink side narrow small phone reach", group = "Reach") {
                ui.cycle("One-handed mode", "onehand", "off", listOf("off" to "Off", "left" to "Left", "right" to "Right")) { refreshPreview() }
            },
            Item(Page.LAYOUT, "Bottom spacing", "padding gesture bar navigation thumb height lift raise space below", group = "Reach") {
                ui.slider("Bottom spacing", -32, 32, "bottom_pad", 0, listOf("Tight" to -16, "None" to 0, "Small" to 8, "Roomy" to 20)) { refreshPreview() }
            },
            Item(Page.LAYOUT, "Strip button", "word bar capsule button feature translate clipboard text editing emoji settings swipe hold shortcut", group = "Strip and emoji") {
                ui.value("Strip button", StripFeature.current(this).label, "Choose, hide and reorder its features") { stripDialog() }
            },
            Item(Page.LAYOUT, "Emoji key", "emoji smiley picker button", group = "Strip and emoji") { ui.toggle("Emoji key", "Show the emoji button", "emoji", true) { refreshPreview(); renderBody() } },
            Item(Page.LAYOUT, "Emoji key position", "emoji smiley button comma capsule widget place", group = "Strip and emoji", visible = { Prefs.bool(this, "emoji", true) && !Prefs.gboard(this) }) {
                ui.cycle("Emoji key position", "emoji_pos", "capsule", listOf("capsule" to "Strip button", "comma" to "Beside comma")) { refreshPreview(); renderBody() }
            },
            Item(Page.FEEDBACK, "Haptic feedback", "vibration vibrate", group = "Haptics") { ui.toggle("Haptic feedback", "Vibrate on key press", "haptic", true) { renderBody(animate = true) } },
            Item(Page.FEEDBACK, "Haptic strength", "vibration vibrate strength intensity power haptic light strong", group = "Haptics", visible = { Prefs.bool(this, "haptic", true) }) {
                ui.slider("Haptic strength", 5, 100, "haptic_strength", 85, listOf("Light" to 40, "Standard" to 85, "Strong" to 100), unit = "%") { Haptics.play(this) }
            },
            Item(Page.FEEDBACK, "Haptic style", "vibration vibrate style feel crisp soft heavy mechanical click haptic", group = "Haptics", visible = { Prefs.bool(this, "haptic", true) }) {
                ui.cycle("Haptic style", "haptic_style", "crisp", HapticStyle.values().map { it.id to it.label }) { Haptics.play(this) }
            },
            Item(Page.FEEDBACK, "Haptic per key", "vibration haptic key type return space shift backspace firm light", group = "Haptics", visible = { Prefs.bool(this, "haptic", true) }) {
                ui.toggle("Haptic per key", "Return feels firmer; shift, 123, space and backspace feel lighter", "haptic_keytype", true) { Haptics.play(this, HAPTIC_ACCENT) }
            },
            Item(Page.FEEDBACK, "Adaptive haptics", "vibration haptic fast typing speed buzz lighter adaptive", group = "Haptics", visible = { Prefs.bool(this, "haptic", true) }) {
                ui.toggle("Adaptive haptics", "Lighter taps while you type fast, so it never turns into a buzz", "haptic_adaptive", true)
            },
            Item(Page.FEEDBACK, "Release tick", "vibration haptic release lift finger up tick", group = "Haptics", visible = { Prefs.bool(this, "haptic", true) }) {
                ui.toggle("Release tick", "A faint tick when you lift your finger off a key", "haptic_release", true) { if (it) Haptics.play(this, HAPTIC_RELEASE) }
            },
            Item(Page.FEEDBACK, "Haptic on cursor slide", "vibration haptic space slide cursor tick move", group = "Haptics", visible = { Prefs.bool(this, "haptic", true) && Prefs.bool(this, "spaceslide", true) }) {
                ui.toggle("Haptic on cursor slide", "A faint tick each time the cursor moves while you slide on the space bar", "haptic_slide", true) { if (it) Haptics.play(this, android.view.HapticFeedbackConstants.CLOCK_TICK) }
            },
            Item(Page.FEEDBACK, "Haptic engine", "vibration haptic engine system advanced primitive no vibration fix", group = "Haptics", visible = { Prefs.bool(this, "haptic", true) }) {
                ui.cycle("Haptic engine", "haptic_engine", "system", listOf("system" to "Standard", "advanced" to "Advanced")) { Haptics.play(this) }
            },
            Item(Page.FEEDBACK, "Haptic test", "vibration haptic test diagnose debug no vibration not working", group = "Haptics") {
                ui.link("Haptic test", "Try each vibration method and see which one your phone feels") { HapticLab.show(this) }
            },
            Item(Page.FEEDBACK, "Typing sound", "sound click key audio", group = "Typing sound") {
                ui.toggle("Typing sound", "Play a click on every key press", "sound", false) { if (it) TypingSound.play(this, TypingSound.Kind.STANDARD); renderBody(animate = true) }
            },
            Item(Page.FEEDBACK, "Sound style", "ios thock boba tofu foam click style theme glass paper terminal mechanical clay pixel lcd system", group = "Typing sound", visible = { Prefs.bool(this, "sound", false) }) {
                ui.cycle("Sound style", "sound_style", TypingSound.styleOf(this), TypingSound.STYLES) { TypingSound.release(); TypingSound.play(this, TypingSound.Kind.STANDARD) }
            },
            Item(Page.FEEDBACK, "Sound volume", "volume loud quiet click", group = "Typing sound", visible = { Prefs.bool(this, "sound", false) }) {
                ui.slider("Sound volume", 10, 300, "sound_vol", 60, listOf("Quiet" to 30, "Standard" to 60, "Loud" to 100, "Max" to 300), unit = "%") { TypingSound.play(this, TypingSound.Kind.STANDARD) }
            },
            Item(Page.FEEDBACK, "Recap sounds", "wrapped recap weekly sound audio chime pluck intro scratch quiet silent", group = "Recap") {
                ui.toggle("Recap sounds", "Soft chimes while your Typing Wrapped plays. Silent mode mutes them", WrappedSound.PREF, true) { if (it) WrappedSound.preview(this) }
            },
            Item(Page.ADVANCED, "Glow strength", "glow dark mode light dim bright brightness liquid glass night intensity off buttons search bar", group = "Glow (dark mode)", visible = { ui.night }) {
                ui.slider("Glow strength", 0, 60, "glow_dark", 6, listOf("Off" to 0, "Faint" to 6, "Medium" to 20, "Bright" to 40), unit = "%") { refreshGlow() }
            },
            Item(Page.ADVANCED, "Glow size", "glow dark mode light size big small wide spread radius liquid glass night buttons search bar", group = "Glow (dark mode)", visible = { ui.night }) {
                ui.slider("Glow size", 30, 220, "glow_dark_size", 86, listOf("Small" to 50, "Standard" to 86, "Large" to 140, "Huge" to 200)) { refreshGlow() }
            },
            Item(Page.ADVANCED, "Username", "username name profile greeting usn snippet", group = "Profile") {
                ui.value("Username", Profile.name(this).ifEmpty { "Not set" }, "Greets you on Home. Type ${Profile.SNIPPET} and a space to insert it (Snippets).") { editUsername() }
            },
            Item(Page.ADVANCED, "Run setup again", "setup welcome onboarding intro first run tour", group = "Profile") {
                ui.action("Run setup again", "Show the welcome and username steps once more") { Profile.reset(this); page = Page.HOME; recreate() }
            },
            Item(Page.ADVANCED, "Clear learned words", "forget learned dictionary personal suggestions words reset", group = "Learned data") {
                ui.action("Clear learned words", "Forget the words and word pairs the keyboard learned from you") {
                    Suggestions.clearLearned(this)
                    android.widget.Toast.makeText(this, "Learned words cleared", android.widget.Toast.LENGTH_SHORT).show()
                }
            },
            Item(Page.ADVANCED, "Clear recent emoji", "emoji recent history forget", group = "Learned data") { ui.action("Clear recent emoji", "Forget the emoji you used lately") {
                    EmojiData.clearRecents(this)
                    android.widget.Toast.makeText(this, "Recent emoji cleared", android.widget.Toast.LENGTH_SHORT).show()
                } },
            Item(Page.ADVANCED, "Back up settings", "export backup copy save clipboard json transfer", group = "Backup") {
                ui.action("Back up settings", "Copy all your settings to the clipboard as text") {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Glimkey settings", Prefs.exportJson(this)))
                    android.widget.Toast.makeText(this, "Settings copied to the clipboard", android.widget.Toast.LENGTH_SHORT).show()
                }
            },
            Item(Page.ADVANCED, "Restore settings", "import restore paste clipboard json transfer", group = "Backup") {
                ui.action("Restore settings", "Paste a backup from the clipboard") {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
                    val n = Prefs.importJson(this, text)
                    if (n < 0) android.widget.Toast.makeText(this, "No Glimkey backup on the clipboard", android.widget.Toast.LENGTH_SHORT).show()
                    else { android.widget.Toast.makeText(this, "$n settings restored", android.widget.Toast.LENGTH_SHORT).show(); recreate() }
                }
            },
            Item(Page.ADVANCED, "Reset settings", "default restore", group = "Reset") { ui.action("Reset settings", "Return all keyboard settings to default", destructive = true) { confirmReset() } },
            Item(Page.ABOUT, "Version", "build about") { ui.info("Version", versionName()) },
            Item(Page.ABOUT, "Source code", "github repository open source code") {
                ui.link("Source code", "github.com/mchaworks/Glimkey", icon = R.drawable.ic_set_more, tone = 0) { openUrl(REPO) }
            },
            Item(Page.ABOUT, "Report an issue", "bug feedback github issue problem") {
                ui.link("Report an issue", "Something broken or missing", icon = R.drawable.ic_set_info, tone = 1) { openUrl("$REPO/issues") }
            },
            Item(Page.ABOUT, "Changelog", "changelog whats new updates history release notes") {
                ui.link("Changelog", "What changed in each build", icon = R.drawable.ic_set_update, tone = 2) { showChangelog(true) }
            },
            Item(Page.ABOUT, "License", "mit open source licence") { ui.info("License", "MIT") },
            Item(Page.ABOUT, "Font", "google sans rounded ofl typeface licence") { ui.info("Font", "Google Sans Rounded · OFL 1.1") },
            Item(Page.ABOUT, "Key sounds", "mechvibes ios sound packs credits audio") { ui.info("Key sounds", "Mechvibes packs · iOS-style") },
        ) + builderItems
    }

    // ---- Build your own keyboard: sub-pages (Look, Colors, Shape, Glass, Save) you switch between with the tab strip ----
    /** The Flat skin is glass-like, so it gets a Glass tab (blur and see-through); the other skins have no backdrop to blur. */
    private val builderTabs: List<String> get() =
        if (CustomTheme.loadDraft(this).skin == KeySkin.FLAT) listOf("Look", "Colors", "Shape", "Glass", "Save") else listOf("Look", "Colors", "Shape", "Save")
    private var builderTab = 0
    private val WALL_SLOTS = setOf(ColorSlot.BG, ColorSlot.KEY, ColorSlot.TEXT, ColorSlot.SPECIAL, ColorSlot.ACCENT, ColorSlot.PRESSED, ColorSlot.LINE)
    private val builderNotes = mapOf("Colors" to "A wallpaper shell takes the shell, key and accent colours from your wallpaper. Window also shows a soft copy of the wallpaper behind the keys. It needs the system to share the wallpaper with apps; if it does not, it shows a soft colour mesh instead.", "Glass" to "Blur, tint and key opacity are shared with Liquid Glass. The studio shows the tint; the blur itself shows on the real keyboard.", "Save" to "Nothing changes on your keyboard until you tap Use this theme. Saved themes sit with the others under Theme. Tap the small share button on one to send its code.")

    private val builderItems: List<Item> by lazy {
        listOf(
            Item(Page.LOOK_BUILDER, "Start from", "template base copy preset paper terminal mechanical clay pixel lcd glass", group = "Look") {
                ui.value("Start from", "Pick a theme") { pickBase() }
            },
            Item(Page.LOOK_BUILDER, "Skin", "material keycap look paper terminal mechanical clay pixel lcd flat", group = "Look") {
                ui.value("Skin", CustomTheme.loadDraft(this).skin.shortLabel) { pickSkin() }
            },
            Item(Page.LOOK_BUILDER, "Font", "typeface serif mono pixel condensed rounded text", group = "Look") {
                ui.value("Font", CustomTheme.loadDraft(this).font.label) { pickFont() }
            },
            Item(Page.LOOK_BUILDER, "Motion", "animation spring soft bouncy instant press feel", group = "Look") {
                ui.segmentRow("Motion", CustomTheme.draftKey(CustomTheme.K_FEEL), "auto", KeyFeel.values().map { it.id to it.label }) { customChanged() }
            },
        ) + listOf(
            Item(Page.LOOK_BUILDER, "Wallpaper shell", "wallpaper material you tint palette window background dynamic", group = "Colors") {
                ui.segmentRow("Wallpaper shell", CustomTheme.draftKey(CustomTheme.K_WALL), "off", WallShell.values().map { it.id to it.label }) { customChanged(); renderBody(animate = true) }
            },
        ) + ColorSlot.values().map { slot ->
            Item(Page.LOOK_BUILDER, slot.title, "color colour ${slot.sub.lowercase()}", group = "Colors", visible = {
                val d = CustomTheme.loadDraft(this)
                slot.usedBy(d.skin) && !(d.wall != WallShell.OFF && slot in WALL_SLOTS)      // a wallpaper shell sets these itself
            }) {
                ui.colorRow(slot.title, slot.sub, CustomTheme.loadDraft(this).color(slot)) { pickColor(slot) }
            }
        } + listOf(
            Item(Page.LOOK_BUILDER, "Key shape", "radius corner round square", group = "Shape") {
                ui.slider("Key shape", 2, 20, CustomTheme.draftKey(CustomTheme.K_KEY_R), 7, listOf("Square" to 2, "Standard" to 7, "Round" to 18)) { customChanged() }
            },
            Item(Page.LOOK_BUILDER, "Key spacing", "gap margin tight", group = "Shape") {
                ui.slider("Key spacing", 2, 6, CustomTheme.draftKey(CustomTheme.K_KEY_GAP), 4, listOf("Tight" to 2, "Standard" to 4, "Roomy" to 5)) { customChanged() }
            },
            Item(Page.LOOK_BUILDER, "Shell corners", "case container radius round square", group = "Shape") {
                ui.slider("Shell corners", 0, 36, CustomTheme.draftKey(CustomTheme.K_SHELL_R), 14, listOf("Square" to 0, "Standard" to 14, "Round" to 30)) { customChanged() }
            },
            Item(Page.LOOK_BUILDER, "Word bar corners", "strip suggestions radius", group = "Shape") {
                ui.slider("Word bar corners", 0, 28, CustomTheme.draftKey(CustomTheme.K_STRIP_R), 6, listOf("Square" to 0, "Standard" to 6, "Round" to 20)) { customChanged() }
            },
            Item(Page.LOOK_BUILDER, "Popup corners", "preview bubble menu radius", group = "Shape") {
                ui.slider("Popup corners", 0, 28, CustomTheme.draftKey(CustomTheme.K_POPUP_R), 8, listOf("Square" to 0, "Standard" to 8, "Round" to 20)) { customChanged() }
            },
            Item(Page.LOOK_BUILDER, "Blur background", "blur frosted glass backdrop", group = "Glass", visible = { CustomTheme.loadDraft(this).skin == KeySkin.FLAT }) {
                ui.toggle("Blur background",
                    if (blurOk) "Blur what is behind the keyboard" else "Tint only; system blur is unavailable",
                    "blur", false, enabled = true, onChange = { refreshPreview(); renderBody() })
            },
            Item(Page.LOOK_BUILDER, "Blur strength", "blur radius soft heavy", group = "Glass", visible = { CustomTheme.loadDraft(this).skin == KeySkin.FLAT && Prefs.bool(this, "blur", false) }) {
                ui.slider("Blur strength", 10, 64, "blur_radius", GlassDefaults.BLUR_RADIUS, listOf("Soft" to 24, "Standard" to GlassDefaults.BLUR_RADIUS, "Heavy" to 62)) { }
            },
            Item(Page.LOOK_BUILDER, "Shell tint", "blur tint opacity transparency see through clear frosted", group = "Glass", visible = { CustomTheme.loadDraft(this).skin == KeySkin.FLAT && Prefs.bool(this, "blur", false) }) {
                ui.slider("Shell tint", 10, 100, "blur_tint", 62, listOf("Clear" to 30, "Standard" to 62, "Frosted" to 85), unit = "%") { refreshPreview() }
            },
            Item(Page.LOOK_BUILDER, "Key opacity", "keys transparent translucent see through clear solid", group = "Glass", visible = { CustomTheme.loadDraft(this).skin == KeySkin.FLAT }) {
                ui.slider("Key opacity", 30, 100, "key_alpha", 100, listOf("Clear" to 45, "Frosted" to 70, "Solid" to 100), unit = "%") { refreshPreview() }
            },
            Item(Page.LOOK_BUILDER, "Use this theme", "custom active apply select use", group = "Save") {
                if (draftInUse()) ui.info("Keyboard theme", "Custom · in use")
                else ui.action("Use this theme", "Apply this look to your keyboard") { applyDraft(); renderBody(animate = true) }
            },
            Item(Page.LOOK_BUILDER, "Name", "name title label", group = "Save") {
                ui.value("Name", CustomTheme.loadDraft(this).name) { editCustomName() }
            },
            Item(Page.LOOK_BUILDER, "Save theme", "save keep library store", group = "Save") {
                ui.action("Save theme", "Keep a copy under Theme, ready to share") { saveTheme() }
            },
            Item(Page.LOOK_BUILDER, "Reset theme", "reset default starter", group = "Save") {
                ui.action("Reset theme", "Back to the starter look. Saved themes stay", destructive = true) { confirmResetPage() }
            },
        )
    }

    /** The builder body: a tab strip over pages that slide left and right when a tab is tapped (never by swiping, so sliders keep their drags); the keyboard preview stays pinned above. */
    private fun builderPager(into: LinearLayout = body, stripInto: ViewGroup? = null) {
        CustomTheme.startDraft(this)      // the builder always edits a draft, never the theme the keyboard is using
        fun pageOf(group: String): View = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val rows = items.filter { it.page == Page.LOOK_BUILDER && it.group == group && it.visible() }
            addView(ui.box(rows.map { it.make() }), ui.lp())
            builderNotes[group]?.let { addView(ui.note(it)) }
        }
        val tabs = builderTabs
        builderTab = builderTab.coerceIn(0, tabs.size - 1)      // the Glass tab comes and goes with the skin
        val pager = SnapPager(this, tabs.map { pageOf(it) })
        val (strip, glide) = ui.tabs(tabs, builderTab) { i -> builderTab = i; pager.goTo(i) }
        pager.onPage = { i -> builderTab = i; glide(i) }
        pager.jumpTo(builderTab)
        if (stripInto != null) stripInto.addView(strip, FrameLayout.LayoutParams(-1, -2))
        else {
            into.addView(ui.button("Open studio", true) { openStudio() }, LinearLayout.LayoutParams(-1, Metrics.BUTTON_H.dp).apply { bottomMargin = 16.dp })
            into.addView(strip, ui.lp(bottom = 12.dp))
        }
        into.addView(pager, LinearLayout.LayoutParams(-1, -2))
    }

    // ---- studio mode: the keyboard floats over a backdrop that follows the theme, the controls sit in a bottom sheet ----
    private fun openStudio(from: View? = null) {
        if (studio != null) return
        CustomTheme.startDraft(this)
        val s = BuilderStudio(this, ui, onEditSlot = { pickColor(it) }, onDone = { closeStudio() })
        studio = s
        menuRoot.addView(s, FrameLayout.LayoutParams(-1, -1))
        s.setInsets(insetTop, insetBottom)
        previewHolder = s.keyboardHolder
        s.refresh(CustomTheme.loadDraft(this), animate = false)
        buildPreview()
        buildStudioSheet()
        s.onFirstLayout = { buildStudioSheet() }      // once the studio has a size, so no page or tab is ever laid out at width 0
        // the studio opens out of the button that was tapped
        val at = IntArray(2)
        if (from != null) { from.getLocationOnScreen(at); s.open(at[0] + from.width / 2, at[1] + from.height / 2) } else s.open()
    }

    /** Done / Back: asks first when the draft holds changes that are not saved or in use, since leaving drops them. */
    private fun closeStudio() {
        if (studio == null || studioClosing) return
        if (!CustomTheme.isDirty(this)) { finishStudio(); return }
        val d = ui.dialog("Unsaved changes")
            .setMessage("This theme is not saved and your keyboard is not using it. Save it to your themes, or discard the changes.")
            .setPositiveButton("Save") { _, _ -> saveTheme { finishStudio() } }
            .setNegativeButton("Discard") { _, _ -> finishStudio() }
            .setNeutralButton("Keep editing", null)
            .create()
        d.setOnShowListener { ui.tint(d) }
        d.show()
    }

    private fun finishStudio() {
        val s = studio ?: return
        CustomTheme.discardDraft(this)
        studioClosing = true
        s.close {
            studioClosing = false
            menuRoot.removeView(s)
            if (studio === s) studio = null
            previewHolder = pinned.getChildAt(0) as? LinearLayout
            refreshPreview()
            renderBody()
        }
        studio = null
    }

    /** Rebuild the sheet's pages; with [flow] they flow to their new state on the same spring as the settings pages. The scroll stays put. */
    private fun renderStudioSheet(flow: Boolean) {
        val s = studio ?: return
        val y = s.scrollPos()
        if (flow) motion.flow(s.sheetBody) { buildStudioSheet() } else buildStudioSheet()
        s.restoreScroll(y)
    }

    /** The tab strip and the pages of the builder, rendered into the studio's sheet. */
    private fun buildStudioSheet() {
        val s = studio ?: return
        s.stripHost.removeAllViews(); s.sheetBody.removeAllViews()
        builderPager(into = s.sheetBody, stripInto = s.stripHost)
    }

    /** Saves the draft to the library (it does not touch the theme the keyboard uses); [then] runs once it is saved. */
    private fun saveTheme(then: (() -> Unit)? = null) {
        val t = CustomTheme.loadDraft(this)
        val same = CustomTheme.savedNamed(this, t.name)
        val commit = { commitSave(t); CustomTheme.markDirty(this, false); then?.invoke(); Unit }
        when {
            same != null && same.toCode() == t.toCode() -> { toast("Already saved \u201C${t.name}\u201D"); CustomTheme.markDirty(this, false); then?.invoke() }
            same != null -> confirmSave(
                "Replace \u201C${t.name}\u201D?",
                "A saved theme with this name already exists. Change the name first (Save > Name) to keep both.", "Replace", t, commit,
            )
            else -> CustomTheme.wouldDrop(this, t.name)?.let {
                confirmSave("Library is full", "You can keep ${CustomTheme.MAX_SAVED} themes. Saving removes the oldest one, \u201C${it.name}\u201D.", "Save", t, commit)
            } ?: commit()
        }
    }

    private fun commitSave(t: CustomTheme) {
        CustomTheme.addSaved(this, t)
        toast("Saved \u201C${t.name}\u201D")
    }

    private fun confirmSave(title: String, msg: String, yes: String, t: CustomTheme, after: (() -> Unit)? = null) {
        val d = ui.dialog(title).setMessage(msg)
            .setPositiveButton(yes) { _, _ -> if (after != null) after() else commitSave(t) }
            .setNegativeButton("Cancel", null).create()
        d.setOnShowListener { ui.tint(d, destructive = true) }
        d.show()
    }

    private fun shareTheme(t: CustomTheme) {
        ui.tint(ui.dialog(t.name).setItems(arrayOf("Copy code", "Share\u2026")) { _, i ->
            if (i == 0) { copyText(t.shareText()); toast("Theme code copied") }
            else startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND)
                .setType("text/plain").putExtra(Intent.EXTRA_TEXT, t.shareText()), "Share theme"))
        }.setNegativeButton("Cancel", null).show())
    }

    /** Tapping a saved theme makes it the Custom theme; asks first when that would drop changes that were never saved. */
    private fun useSaved(t: CustomTheme) {
        val work = CustomTheme.load(this)
        val replace = { t.save(this); if (!CustomTheme.isDirty(this)) CustomTheme.discardDraft(this); useCustom(); renderBody(animate = true) }
        if (!Prefs.has(this, CustomTheme.K_SKIN) || CustomTheme.saved(this).any { it.toCode() == work.toCode() }) replace()
        else {
            val d = ui.dialog("Replace your Custom theme?")
                .setMessage("It has changes you haven't saved. Save it first from Build your own to keep it.")
                .setPositiveButton("Replace") { _, _ -> replace() }.setNegativeButton("Cancel", null).create()
            d.setOnShowListener { ui.tint(d, destructive = true) }
            d.show()
        }
    }

    private fun confirmDeleteSaved(t: CustomTheme) {
        val d = ui.dialog("Delete \u201C${t.name}\u201D?")
            .setMessage("It is removed from your themes. A code you shared still works.")
            .setPositiveButton("Delete") { _, _ -> CustomTheme.deleteSaved(this, t); renderBody(animate = true) }
            .setNegativeButton("Cancel", null).create()
        d.setOnShowListener { ui.tint(d, destructive = true) }
        d.show()
    }

    private fun toast(t: String) = android.widget.Toast.makeText(this, t, android.widget.Toast.LENGTH_SHORT).show()
    private fun copyText(t: String) {
        (getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
            .setPrimaryClip(android.content.ClipData.newPlainText("Glimkey theme", t))
    }

    private fun useCustom() {
        Prefs.setStr(this, KbTheme.PREF, KbTheme.CUSTOM.id); CustomTheme.bump(this); refreshPreview()
    }

    /** "Use this theme": the draft becomes the Custom theme and the keyboard switches to it. The only way a draft reaches the keyboard. */
    private fun applyDraft() {
        CustomTheme.loadDraft(this).save(this)
        CustomTheme.markDirty(this, false)      // the Custom theme holds it now, nothing is lost by leaving
        useCustom()
    }

    /** True when the keyboard is using Custom and it is exactly what the builder shows. */
    private fun draftInUse() =
        KbTheme.current(this) == KbTheme.CUSTOM && CustomTheme.load(this).toCode() == CustomTheme.loadDraft(this).toCode()

    /** A builder option changed (its own sliders write the draft's preference): redraw the preview only. The keyboard is not touched. */
    private fun customChanged() { CustomTheme.markDirty(this); refreshPreview() }

    private fun editCustomName() {
        val input = EditText(this).apply {
            setText(CustomTheme.loadDraft(this@SettingsActivity).name); setSingleLine(); setSelectAllOnFocus(true)
            setTextColor(ui.onSurface); setHintTextColor(ui.onSurfaceVar); textSize = 17f
            setPadding(16.dp, 12.dp, 16.dp, 12.dp)
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 16.dp.toFloat(); setColor(ui.inputBg) }
            filters = arrayOf(android.text.InputFilter.LengthFilter(24))
        }
        val wrap = FrameLayout(this).apply { setPadding(20.dp, 8.dp, 20.dp, 0); addView(input, FrameLayout.LayoutParams(-1, -2)) }
        ui.tint(ui.dialog("Name").setView(wrap)
            .setPositiveButton("Save") { _, _ ->
                Prefs.setStr(this, CustomTheme.draftKey(CustomTheme.K_NAME), input.text.toString().trim().ifEmpty { "My keyboard" }); customChanged(); renderBody(animate = true)
            }
            .setNegativeButton("Cancel", null).show())
    }

    private fun pickSkin() {
        val skins = KeySkin.values()
        ui.tint(ui.dialog("Skin")
            .setSingleChoiceItems(skins.map { it.label }.toTypedArray(), skins.indexOf(CustomTheme.loadDraft(this).skin)) { d, i ->
                Prefs.setStr(this, CustomTheme.draftKey(CustomTheme.K_SKIN), skins[i].name.lowercase()); d.dismiss(); customChanged(); renderBody(animate = true)
            }.setNegativeButton("Cancel", null).show())
    }

    private fun pickFont() {
        val fonts = CustomFont.values()
        ui.tint(ui.dialog("Font")
            .setSingleChoiceItems(fonts.map { it.label }.toTypedArray(), fonts.indexOf(CustomTheme.loadDraft(this).font)) { d, i ->
                Prefs.setStr(this, CustomTheme.draftKey(CustomTheme.K_FONT), fonts[i].id); d.dismiss(); customChanged(); renderBody(animate = true)
            }.setNegativeButton("Cancel", null).show())
    }

    private fun pickColor(slot: ColorSlot) {
        ui.colorDialog(slot.title, CustomTheme.loadDraft(this).color(slot), slot.alpha, onClose = { if (building()) renderBody(animate = true) }) { c ->
            Prefs.setInt(this, CustomTheme.draftKey(slot.key), c); customChanged()
        }
    }

    private fun pickBase() {
        val ths = KbTheme.values().filter { it != KbTheme.CUSTOM }
        ui.tint(ui.dialog("Start from")
            .setItems(ths.map { it.label }.toTypedArray()) { _, i ->
                val apply = {
                    CustomTheme.fromTheme(this, ths[i]).saveDraft(this); CustomTheme.markDirty(this); refreshPreview(); renderBody(animate = true)
                }
                if (!CustomTheme.isDirty(this)) apply()
                else {
                    val d = ui.dialog("Replace your changes?")
                        .setMessage("What you are building becomes a copy of ${ths[i].label}. Save it first if you want to keep it.")
                        .setPositiveButton("Replace") { _, _ -> apply() }
                        .setNegativeButton("Cancel", null).create()
                    d.setOnShowListener { ui.tint(d, destructive = true) }
                    d.show()
                }
            }.setNegativeButton("Cancel", null).show())
    }

    private fun importTheme() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val clip = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        val input = EditText(this).apply {
            hint = "Paste a GKT1-… code"; setText(clip?.let { CustomTheme.extract(it) } ?: "")
            minLines = 3; gravity = Gravity.TOP or Gravity.START
            setTextColor(ui.onSurface); setHintTextColor(ui.onSurfaceVar); textSize = 15f
            setPadding(16.dp, 12.dp, 16.dp, 12.dp)
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 16.dp.toFloat(); setColor(ui.inputBg) }
        }
        val wrap = FrameLayout(this).apply { setPadding(20.dp, 8.dp, 20.dp, 0); addView(input, FrameLayout.LayoutParams(-1, -2)) }
        val d = ui.dialog("Import theme").setView(wrap)
            .setPositiveButton("Preview", null).setNegativeButton("Cancel", null).show()
        ui.tint(d)
        d.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val spec = CustomTheme.extract(input.text.toString())?.let { CustomTheme.decode(it) }
            if (spec == null) input.error = "Not a valid Glimkey theme code" else { d.dismiss(); confirmImport(spec) }
        }
    }

    private fun confirmImport(spec: CustomTheme) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(24.dp, 8.dp, 24.dp, 0)
            addView(ThemeSwatch(context, KbTheme.CUSTOM, spec), LinearLayout.LayoutParams(-1, 96.dp))
            addView(TextView(context).apply { text = "${spec.name} · ${spec.skin.shortLabel}"; textSize = 15f; setTextColor(ui.onSurface) },
                LinearLayout.LayoutParams(-2, -2).apply { topMargin = 10.dp })
            addView(TextView(context).apply { text = "It is added to your themes. Tap it there to use it."; textSize = 13f; setTextColor(ui.onSurfaceVar) },
                LinearLayout.LayoutParams(-2, -2).apply { topMargin = 4.dp })
        }
        ui.tint(ui.dialog("Add this theme?").setView(box)
            .setPositiveButton("Add theme") { _, _ ->
                if (CustomTheme.saved(this).any { it.toCode() == spec.toCode() }) toast("Already in your themes")
                else {
                    // an import never overwrites one of your themes: a name that is taken gets a number
                    val t = CustomTheme.uniqueName(this, spec.name).let { if (it == spec.name) spec else spec.renamed(it) }
                    val add = { commitSave(t); renderBody(animate = true) }
                    val drop = CustomTheme.wouldDrop(this, t.name)
                    if (drop == null) add()
                    else confirmSave("Library is full", "You can keep ${CustomTheme.MAX_SAVED} themes. Adding this removes the oldest one, \u201C${drop.name}\u201D.", "Add theme", t) { add() }
                }
            }
            .setNegativeButton("Cancel", null).show())
    }

    private fun frostedPreviewOn() = Build.VERSION.SDK_INT >= 31 && Prefs.bool(this, "preview_blur", true)

    private fun translateOn() = Prefs.bool(this, "translate", false)

    // ---- AI page: what it is, how to get the free key, the key itself ----
    private var aiTestMsg = ""      // the result of the last key test, under the key row
    private var aiShowGuide = false // "Not yet, show me how" was tapped: the walkthrough replaces the first question

    /** The strip button's features: tap a name to put it on the button, tick to keep it, drag the handle to reorder. */
    private fun stripDialog() {
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16.dp, 8.dp, 16.dp, 0) }
        val off = StripFeature.hidden(this).toMutableSet()
        var main = StripFeature.current(this).id
        val names = HashMap<String, TextView>()
        fun mark() = names.forEach { (id, v) -> v.alpha = if (id in off) 0.45f else 1f; v.paint.isFakeBoldText = id == main; v.invalidate() }
        fun save() {
            Prefs.setStr(this, "strip_order", (0 until list.childCount).joinToString(",") { list.getChildAt(it).tag as String })
            Prefs.setStr(this, "strip_off", off.joinToString(","))
            Prefs.setStr(this, "strip_feature", main)
        }
        val order = Prefs.str(this, "strip_order", "").split(",")
        val usable = StripFeature.usable(this)
        off.addAll(StripFeature.values().filter { it !in usable }.map { it.id })
        var open: Page? = null
        var dialog: android.app.Dialog? = null
        for (f in StripFeature.values().sortedBy { f -> order.indexOf(f.id).let { if (it < 0) order.size + f.ordinal else it } }) {
            val row = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL; tag = f.id }
            val check = android.widget.CheckBox(this).apply {
                isChecked = f.id !in off; contentDescription = "Show ${f.label}"
                setOnCheckedChangeListener { box, on ->
                    if (on) { off.remove(f.id); enableStripFeature(f) }
                    else if (names.size - off.size <= 1) box.isChecked = true // one feature has to stay
                    else {
                        off.add(f.id)
                        if (main == f.id) main = names.keys.first { it !in off }
                    }
                    mark(); save()
                }
            }
            val name = TextView(this).apply {
                text = f.label; textSize = 16f; setTextColor(ui.onSurface); setPadding(8.dp, 14.dp, 8.dp, 14.dp)
                setOnClickListener { if (f.id !in off) { main = f.id; mark(); save() } }
            }
            names[f.id] = name
            val handle = TextView(this).apply {
                text = "\u2261"; textSize = 24f; setTextColor(ui.onSurface); gravity = android.view.Gravity.CENTER
                contentDescription = "Drag to move ${f.label}"
            }
            var startY = 0f
            handle.setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        v.parent.requestDisallowInterceptTouchEvent(true)
                        startY = e.rawY; row.alpha = 0.7f
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val i = list.indexOfChild(row)
                        val step = if (e.rawY - startY > row.height / 2) 1 else if (startY - e.rawY > row.height / 2) -1 else 0
                        // the neighbor moves, not the dragged row, so the touch is never cancelled
                        if (step != 0 && i + step in 0 until list.childCount) {
                            val other = list.getChildAt(i + step)
                            list.removeViewAt(i + step); list.addView(other, i)
                            startY += step * row.height
                        }
                        row.translationY = e.rawY - startY
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        row.translationY = 0f; row.alpha = 1f; save()
                    }
                }
                true
            }
            row.addView(check)
            row.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
            val settings = when (f) {
                StripFeature.TRANSLATE -> Page.TRANSLATE
                StripFeature.GRAMMAR, StripFeature.ASK_AI -> Page.AI
                StripFeature.FUN -> Page.FUN
                else -> null
            }
            val more = TextView(this).apply {
                text = "\u22EE"; textSize = 22f; setTextColor(ui.onSurface); gravity = android.view.Gravity.CENTER
                contentDescription = "${f.label} settings"
                visibility = if (settings == null) android.view.View.INVISIBLE else android.view.View.VISIBLE
                setOnClickListener { open = settings; dialog?.dismiss() }
            }
            row.addView(more, LinearLayout.LayoutParams(44.dp, 48.dp))
            row.addView(handle, LinearLayout.LayoutParams(48.dp, 48.dp))
            list.addView(row)
        }
        mark()
        val d = ui.dialog("Strip button").setView(android.widget.ScrollView(this).apply { addView(list) })
            .setPositiveButton("Done", null).show()
        dialog = d
        d.setOnDismissListener { refreshPreview(); open?.let { go(it) } ?: renderBody() }
    }

    /** Switches on what a ticked feature needs. */
    private fun enableStripFeature(f: StripFeature) {
        when (f) {
            StripFeature.TRANSLATE -> Prefs.setBool(this, "translate", true)
            StripFeature.GRAMMAR, StripFeature.ASK_AI -> Prefs.setBool(this, AiConfig.ON, true)
            StripFeature.CALC -> Prefs.setBool(this, "calc", true)
            StripFeature.REPEAT -> Prefs.setBool(this, "repeat_last", true)
            StripFeature.FUN -> Prefs.setBool(this, FunMode.PREF, true)
            StripFeature.EMOJI -> { Prefs.setBool(this, "emoji", true); Prefs.setStr(this, "emoji_pos", "capsule") }
            else -> {}
        }
    }

    private fun aiPage() {
        body.addView(ui.box(listOf(ui.toggle("AI features",
            "Adds Grammar check and Ask AI to the button at the right end of the word bar. Off by default.",
            AiConfig.ON, false) { renderBody(animate = true) })), ui.lp())
        if (!AiConfig.enabled(this)) {
            body.addView(ui.note("Both features use Groq, a service with a free plan, through a key that belongs to you. Switch this on and this page shows how to get one.", top = 12.dp))
            return
        }
        val key = AiConfig.key(this)
        if (key.isEmpty() && !aiShowGuide) {
            // ask first: people who already have a Groq key paste it at once, the others get the walkthrough
            body.addView(ui.section("Do you have a Groq API key?"))
            body.addView(ui.card(TextView(this).apply {
                text = "Grammar check and Ask AI run on Groq's free plan, with a key that is yours alone."
                textSize = 15f; setTextColor(ui.onSurface); setLineSpacing(0f, 1.12f)
            }), ui.lp())
            body.addView(ui.button("Yes, I have one", filled = true) { aiKeyDialog() },
                LinearLayout.LayoutParams(-1, 48.dp).apply { topMargin = 14.dp })
            body.addView(ui.button("Not yet, show me how", filled = false) { aiShowGuide = true; renderBody(animate = true) },
                LinearLayout.LayoutParams(-1, 48.dp).apply { topMargin = 10.dp })
            return
        }
        if (key.isEmpty()) {
            body.addView(ui.section("How to get a free key"))
            body.addView(ui.card(TextView(this).apply {
                text = "Glimkey has no AI of its own. It uses Groq, which has a free plan, through a key that is yours alone. " +
                    "Nothing passes through anyone else's server and there is nothing to pay.\n\n" +
                    "1.  Tap \u201CGet a free key\u201D and sign up on Groq. Google or GitHub works, and no card is needed.\n" +
                    "2.  Tap \u201CCreate API Key\u201D, give it any name and copy it.\n" +
                    "3.  Come back here, tap \u201CAPI key\u201D, paste it and tap Apply."
                textSize = 15f; setTextColor(ui.onSurface); setLineSpacing(0f, 1.12f)
            }), ui.lp())
            body.addView(ui.button("Get a free key", filled = true) { openUrl(AiConfig.KEYS_URL) },
                LinearLayout.LayoutParams(-1, 48.dp).apply { topMargin = 14.dp })
        }
        body.addView(ui.section("Your key"))
        AiConfig.model(this) // swaps out a retired model before the row reads it
        val rows = arrayListOf(
            ui.value("API key", if (key.isEmpty()) "Not set" else "Saved \u00B7 ${AiConfig.hint(key)}") { aiKeyDialog() },
            ui.choice("Model", AiConfig.MODEL, AiConfig.DEFAULT_MODEL, AiConfig.MODELS) { },
        )
        if (key.isNotEmpty()) rows.add(ui.action("Test connection") { aiTest() })
        body.addView(ui.box(rows), ui.lp())
        if (aiTestMsg.isNotEmpty()) body.addView(ui.note(aiTestMsg, top = 10.dp))
        body.addView(ui.section("Using it"))
        body.addView(ui.note(
            "Tap the button at the right end of the word bar (swipe it, or hold it to see every feature) and pick Grammar check or Ask AI.\n\n" +
            "Grammar check marks what it would change: removed words in red, their replacements in green. Fix all applies them.\n\n" +
            "Ask AI: type your question in its box and press Enter. Insert puts the answer into the app.\n\n" +
            "Only the text you check or the question you ask is sent, only when you use it, and never in password fields. Glimkey keeps no history. " +
            "The free plan has daily limits: if you reach one, wait a little and try again. The key stays on this phone and is left out of backups.",
            top = 4.dp))
    }

    /** The key dialog: paste (or type) the key, Apply saves it and tests it at once. */
    private fun aiKeyDialog() {
        val input = EditText(this).apply {
            setText(AiConfig.key(this@SettingsActivity)); setSingleLine()
            setTextColor(ui.onSurface); setHintTextColor(ui.onSurfaceVar); textSize = 16f
            setPadding(16.dp, 12.dp, 16.dp, 12.dp)
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 16.dp.toFloat(); setColor(ui.inputBg) }
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = "gsk_\u2026"
        }
        val wrap = FrameLayout(this).apply { setPadding(20.dp, 8.dp, 20.dp, 0); addView(input, FrameLayout.LayoutParams(-1, -2)) }
        val d = ui.dialog("Groq API key").setView(wrap)
            .setPositiveButton("Apply") { _, _ ->
                val v = input.text.toString().trim()
                Prefs.setStr(this, AiConfig.KEY, v)
                if (v.isEmpty()) { aiTestMsg = ""; renderBody(animate = true) } else aiTest()
            }
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Paste", null)
            .create()
        d.setOnShowListener {
            d.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val t = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
                if (t.isNotEmpty()) { input.setText(t); input.setSelection(t.length) }
            }
        }
        d.show()
        ui.tint(d)
    }

    /** Saves nothing: one tiny request with the saved key, so a wrong key shows up now and not on the first question. */
    private fun aiTest() {
        aiTestMsg = "Testing\u2026"
        if (page == Page.AI) renderBody(animate = true)
        Thread {
            val msg = try { AiClient.test(this); "Connected \u2713 The key works." } catch (e: Exception) { AiClient.explain(e) }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                aiTestMsg = msg
                if (page == Page.AI) renderBody(animate = true)
            }
        }.start()
    }

    private fun openUrl(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))) } catch (_: Exception) {}
    }

    private fun aboutItem(title: String) = items.first { it.page == Page.ABOUT && it.title == title }.make()

    // ---- Update page: asks the latest GitHub release (tag "build-N") and compares N with the installed build ----
    private enum class Upd { IDLE, CHECKING, UP_TO_DATE, AVAILABLE, DOWNLOADING, READY, ERROR }
    private var upd = Upd.IDLE
    private var updBuild = 0
    private var updUrl = ""
    private var updNotes = ""
    private var updDate = ""
    private var updErr = ""                 // why the last check failed, in words
    private var updIsApk = false
    private var updProgress = 0
    @Volatile private var updCancel = false
    private var updFile: java.io.File? = null
    private var installPending = false
    private var updBar: com.google.android.material.progressindicator.LinearProgressIndicator? = null
    private var updSubView: TextView? = null

    @Suppress("DEPRECATION")
    private fun buildCode(): Int = try {
        val pi = packageManager.getPackageInfo(packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else pi.versionCode
    } catch (e: Exception) { 0 }

    private fun updatePage() {
        val checking = upd == Upd.IDLE || upd == Upd.CHECKING
        val hasNew = upd == Upd.AVAILABLE
        val downloading = upd == Upd.DOWNLOADING
        val ready = upd == Upd.READY
        updBar = null; updSubView = null
        UpdateNotifier.cancel(this)         // you are looking at the update: its notification has done its job
        val mine = buildCode()
        val headline = when (upd) {
            Upd.IDLE, Upd.CHECKING -> "Checking for updates"
            Upd.UP_TO_DATE -> "You're up to date"
            Upd.AVAILABLE -> "Build $updBuild is ready"
            Upd.DOWNLOADING -> "Downloading build $updBuild"
            Upd.READY -> "Ready to install"
            Upd.ERROR -> "Something went wrong"
        }
        val sub = when (upd) {
            Upd.IDLE, Upd.CHECKING -> "Reading the latest release from GitHub"
            Upd.UP_TO_DATE -> "Build $mine is the newest"
            Upd.AVAILABLE -> "You have build $mine"
            Upd.DOWNLOADING -> "$updProgress%"
            Upd.READY -> "Build $updBuild is downloaded"
            Upd.ERROR -> updErr.ifEmpty { "Check your connection and try again" }
        }
        val bold = ResourcesCompat.getFont(this, R.font.gsr_bold)
        body.addView(ui.card(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(ui.heroTile(if (upd == Upd.UP_TO_DATE || ready) R.drawable.ic_set_info else R.drawable.ic_set_update),
                    LinearLayout.LayoutParams(Metrics.HERO.dp, Metrics.HERO.dp).apply { marginEnd = 14.dp })
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(TextView(context).apply { text = headline; textSize = 20f; setTextColor(ui.onSurface); bold?.let { typeface = it } })
                    addView(TextView(context).apply { text = sub; textSize = 14f; setTextColor(ui.onSurfaceVar); updSubView = this },
                        LinearLayout.LayoutParams(-2, -2).apply { topMargin = 2.dp })
                }, LinearLayout.LayoutParams(0, -2, 1f))
            })
            if (checking) addView(com.google.android.material.progressindicator.LinearProgressIndicator(context).apply {
                isIndeterminate = true; trackCornerRadius = 100.dp; trackThickness = 4.dp
                setIndicatorColor(ui.primary); trackColor = androidx.core.graphics.ColorUtils.setAlphaComponent(ui.primary, 0x30)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 16.dp })
            if (downloading) addView(com.google.android.material.progressindicator.LinearProgressIndicator(context).apply {
                isIndeterminate = false; max = 100; progress = updProgress; trackCornerRadius = 100.dp; trackThickness = 4.dp
                setIndicatorColor(ui.primary); trackColor = androidx.core.graphics.ColorUtils.setAlphaComponent(ui.primary, 0x30)
                updBar = this
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 16.dp })
            addView(LinearLayout(context).apply {
                if (hasNew) addView(ui.button("Download", true) { startDownload() },
                    LinearLayout.LayoutParams(0, Metrics.BUTTON_H.dp, 1f).apply { marginEnd = 6.dp })
                if (ready) addView(ui.button("Install", true) { installApk() },
                    LinearLayout.LayoutParams(0, Metrics.BUTTON_H.dp, 1f).apply { marginEnd = 6.dp })
                if (downloading) addView(ui.button("Cancel", false) { updCancel = true },
                    LinearLayout.LayoutParams(0, Metrics.BUTTON_H.dp, 1f))
                else addView(ui.button(if (checking) "Checking…" else "Check again", false) { checkUpdate() },
                    LinearLayout.LayoutParams(0, Metrics.BUTTON_H.dp, 1f).apply { if (hasNew || ready) marginStart = 6.dp })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 16.dp })
        }, h = 16.dp, v = 16.dp), ui.lp(bottom = 14.dp))

        body.addView(ui.section("Builds"))
        val rows = mutableListOf<View>(ui.info("Installed", "Build $mine · ${versionName()}"))
        if (upd == Upd.AVAILABLE || upd == Upd.UP_TO_DATE || upd == Upd.DOWNLOADING || upd == Upd.READY) rows += ui.info("Latest", "Build $updBuild" + if (updDate.isNotEmpty()) " · $updDate" else "")
        body.addView(ui.box(rows), ui.lp())
        body.addView(ui.box(listOf(ui.toggle("Tell me about updates",
            "Once a day, when the keyboard opens, Glimkey checks GitHub for a new build and shows one quiet notification. Off by default.",
            UpdateNotifier.ON, false) { on ->
            if (on) {
                UpdateNotifier.checkSoon(this)
                if (Build.VERSION.SDK_INT >= 33 && !UpdateNotifier.allowed(this)) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY)
                else if (!UpdateNotifier.allowed(this)) android.widget.Toast.makeText(this, "Notifications for Glimkey are off in system settings", android.widget.Toast.LENGTH_LONG).show()
            }
        })), LinearLayout.LayoutParams(-1, -2).apply { topMargin = 14.dp })
        body.addView(ui.note("On this page Glimkey reads and downloads releases from github.com. Nothing about you is sent.", top = 12.dp))
        if (upd == Upd.IDLE) body.post { if (page == Page.UPDATE) checkUpdate() }
        syncChangelogSheet()
    }

    /** Release notes as short bullet lines: GitHub's generated list with the author and link tails cut off. */
    private fun updateNotes(): List<String> = updNotes.lines()
        .map { it.trim() }
        .filter { it.startsWith("* ") || it.startsWith("- ") }
        .map { it.drop(2).replace(Regex("\\s+by @\\S+.*$"), "").replace(Regex("\\s+in https?://\\S+.*$"), "").trim() }
        .filter { it.isNotEmpty() }
        .take(6)

    /** The changelog of one build: the release notes of the new build when one is waiting, else the notes of the installed one. */
    private fun changelogOfBuild(): Triple<String, String, List<String>> {
        val mine = buildCode()
        val waiting = (upd == Upd.AVAILABLE || upd == Upd.READY || upd == Upd.DOWNLOADING) && updBuild > mine
        val notes = updateNotes()
        if (waiting && notes.isNotEmpty()) return Triple("Build $updBuild", "What's new in build $updBuild", notes)
        val e = Changelog.text(false).firstOrNull()
        return Triple("Build $mine", e?.title ?: "This build", e?.notes ?: emptyList())
    }

    /** Shows the changelog sheet on the Update page and removes it everywhere else. Safe to call again: it only refreshes the content. */
    private fun syncChangelogSheet() {
        if (page != Page.UPDATE) {
            val s = clSheet ?: return
            clSheet = null
            s.hide { menuRoot.removeView(s) }
            return
        }
        val s = clSheet ?: ChangelogSheet(this, ui) { openUrl("$REPO/commits") }.also {
            clSheet = it
            menuRoot.addView(it, FrameLayout.LayoutParams(-1, -1))
            it.setInsets(insetBottom)
            it.show()
        }
        val (build, title, notes) = changelogOfBuild()
        s.setContent(build, title, notes)
    }

    // ---- Changelog: a sheet with the newest entry once after an update, or every entry on request ----
    private fun maybeShowWhatsNew() {
        if (setup != null) return                          // the first-run setup goes first; this runs again once it is done
        val cur = buildCode(); val seen = Prefs.int(this, "seen_build", 0)
        if (cur <= 0 || seen == cur) return
        Prefs.setInt(this, "seen_build", cur)
        val fresh = try { packageManager.getPackageInfo(packageName, 0).let { it.firstInstallTime == it.lastUpdateTime } } catch (_: Exception) { true }
        if (seen == 0 && fresh) return                     // a brand-new install has nothing to catch up on
        content.postDelayed({ if (!isDestroyed && !isFinishing) showChangelog(false) }, 700)
    }

    private fun showChangelog(all: Boolean) {
        val bold = ResourcesCompat.getFont(this, R.font.gsr_bold)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24.dp, 8.dp, 24.dp, 0) }
        Changelog.text(all).forEachIndexed { i, e ->
            col.addView(TextView(this).apply { text = e.title; textSize = 16f; setTextColor(ui.primary); bold?.let { typeface = it } },
                LinearLayout.LayoutParams(-2, -2).apply { topMargin = if (i == 0) 0 else 20.dp })
            col.addView(TextView(this).apply {
                text = e.notes.joinToString("\n") { "•  $it" }; textSize = 15f; setLineSpacing(0f, 1.2f); setTextColor(ui.onSurface)
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = 8.dp })
        }
        ui.tint(ui.dialog(if (all) "Changelog" else "What's new").setView(android.widget.ScrollView(this).apply { addView(col) })
            .setPositiveButton("Close", null).show())
    }

    private fun startDownload() {
        if (!updIsApk) { openUrl(updUrl); return }
        if (upd == Upd.DOWNLOADING) return
        upd = Upd.DOWNLOADING; updProgress = 0; updCancel = false
        if (page == Page.UPDATE) buildBody()
        val url = updUrl; val n = updBuild
        Thread {
            var ok = false; var file: java.io.File? = null
            try {
                val dir = java.io.File(cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
                val f = java.io.File(dir, "Glimkey-build-$n.apk"); file = f
                val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 10000; c.readTimeout = 15000; c.instanceFollowRedirects = true
                val total = c.contentLengthLong
                c.inputStream.use { inp ->
                    f.outputStream().use { out ->
                        val buf = ByteArray(32 * 1024); var got = 0L; var last = -1
                        while (!updCancel) {
                            val r = inp.read(buf); if (r < 0) break
                            out.write(buf, 0, r); got += r
                            if (total > 0) {
                                val p = (got * 100 / total).toInt()
                                if (p != last) { last = p; runOnUiThread { setUpdateProgress(p) } }
                            }
                        }
                        ok = !updCancel && (total <= 0 || got == total)
                    }
                }
                if (ok) ok = packageManager.getPackageArchiveInfo(f.path, 0)?.packageName == packageName     // only ever hand Android our own app
            } catch (_: Exception) { ok = false }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                when {
                    updCancel -> { upd = Upd.AVAILABLE; file?.delete() }
                    ok -> { upd = Upd.READY; updFile = file }
                    else -> { upd = Upd.ERROR; file?.delete() }
                }
                if (page == Page.UPDATE) buildBody()
                if (upd == Upd.READY) installApk()
            }
        }.start()
    }

    private fun setUpdateProgress(p: Int) {
        updProgress = p
        updBar?.setProgressCompat(p, true)
        updSubView?.text = "$p%"
    }

    /** Hands the downloaded APK to Android's installer; asks once for "Install unknown apps" first. */
    private fun installApk() {
        val f = updFile ?: return
        if (!f.exists()) { upd = Upd.AVAILABLE; if (page == Page.UPDATE) buildBody(); return }
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            installPending = true
            try { startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:$packageName"))) } catch (_: Exception) {}
            return
        }
        try {
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.update", f)
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) { upd = Upd.ERROR; if (page == Page.UPDATE) buildBody() }
    }

    private fun resumeInstall() {
        if (installPending && Build.VERSION.SDK_INT >= 26 && packageManager.canRequestPackageInstalls()) { installPending = false; installApk() }
    }

    private fun checkUpdate() {
        if (upd == Upd.CHECKING || upd == Upd.DOWNLOADING) return
        upd = Upd.CHECKING
        if (page == Page.UPDATE) buildBody()
        val mine = buildCode()
        Thread {
            var res = Upd.ERROR; var n = 0; var url = ""; var notes = ""; var date = ""; var apk = false; var err = ""
            try {
                val i = UpdateCheck.latest()
                n = i.build; url = i.url; apk = i.apk; notes = i.notes; date = i.date
                res = if (n > mine) Upd.AVAILABLE else Upd.UP_TO_DATE
            } catch (e: Exception) { res = Upd.ERROR; err = UpdateCheck.explain(e) }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                upd = res; updBuild = n; updUrl = url; updNotes = notes; updDate = date; updIsApk = apk; updErr = err
                if (page == Page.UPDATE) buildBody()
            }
        }.start()
    }

    private fun versionName(): String = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (e: Exception) { "" }

    /** The in-app Mode (System / Light / Dark) also drives this app, not just the keyboard. */
    override fun attachBaseContext(base: Context) {
        val want = KbMode.night(base)
        if (want == KbMode.systemNight(base)) { super.attachBaseContext(base); return }
        val cfg = Configuration(base.resources.configuration)
        cfg.uiMode = (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
            (if (want) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
        super.attachBaseContext(base.createConfigurationContext(cfg))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val bootAt = SystemClock.uptimeMillis()
        val cold = savedInstanceState == null          // a recreate (accent / mode change) must not hold the screen
        greetPending = cold
        val splash = installSplashScreen()             // sets the post-splash theme: our own setTheme below comes after it
        splash.setKeepOnScreenCondition { val t = SystemClock.uptimeMillis() - bootAt; cold && t < Opening.MAX_MS && !(splashReady && t >= Opening.MIN_MS) }
        splash.setOnExitAnimationListener { p ->
            val home = page == Page.HOME
            val fly = home && setup == null                // with the setup on top, the logo just blurs away and the setup springs in
            val parts = mutableListOf<View>()
            parts += if (home) navMore else navBack
            parts += top
            for (i in 0 until minOf(body.childCount, 12)) parts += body.getChildAt(i)
            if (home) parts += searchBar
            if (fly) { navBrand.animate().cancel(); navBrand.alpha = 0f }     // the capsule fades in as the logo arrives
            Opening.play(p, parts, if (fly) navLogo else null, if (fly) navBrand else null)
            setup?.start(220)
        }
        setTheme(if (Prefs.dynamic(this)) R.style.Theme_Pillboard_App else R.style.Theme_Pillboard_App_Static)
        super.onCreate(savedInstanceState)
        ui = SettingsUi(this)
        motion = SettingsMotion(this)
        page = savedInstanceState?.getString("page")?.let { runCatching { Page.valueOf(it) }.getOrNull() }?: Page.HOME

        top = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(this@SettingsActivity.top, LinearLayout.LayoutParams(-1, -2))
            addView(this@SettingsActivity.body, LinearLayout.LayoutParams(-1, -2))
            setPadding(Metrics.PAGE_PAD.dp, 4.dp, Metrics.PAGE_PAD.dp, 32.dp)
        }
        // content fades out softly under the nav bar / pinned preview instead of being cut by a hard edge (top only; the bottom stays crisp)
        scroll = object : ScrollView(this) {
            override fun getBottomFadingEdgeStrength() = 0f
        }.apply {
            addView(col); isVerticalScrollBarEnabled = false; setBackgroundColor(ui.pageBg)
            isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(24.dp)
        }
        scroll.setOnScrollChangeListener { _, _, y, _, _ -> updateNav(y); (searchBar as? GlassBar)?.pulse(250); pulseNav(250) }
        nav = buildNav()
        pinned = FrameLayout(this).apply { visibility = View.GONE; setBackgroundColor(ui.pageBg); setPadding(Metrics.PAGE_PAD.dp, 2.dp, Metrics.PAGE_PAD.dp, 10.dp) }
        pageBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(pinned, LinearLayout.LayoutParams(-1, -2))
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        content = FrameLayout(this).apply { addView(pageBox, FrameLayout.LayoutParams(-1, -1)) }
        val (bar, input) = ui.searchPill("Search") { content }
        searchBar = bar; searchInput = input
        input.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                if (searchSilent) return
                query = s?.toString().orEmpty()
                renderBody(animate = true, dir = if (query.isEmpty()) BlurDir.DOWN else BlurDir.UP)   // results rise in, the list settles back
                (searchBar as? GlassBar)?.pulse(900)
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        // the search capsule floats over the page (outside [content], so page transitions don't snapshot it)
        val stack = FrameLayout(this).apply {
            menuRoot = this
            addView(content, FrameLayout.LayoutParams(-1, -1))
            // the header floats over the page like the search capsule, so its glass bends the rows that scroll under it
            addView(nav, FrameLayout.LayoutParams(-1, Metrics.NAV_H.dp, Gravity.TOP))
            addView(searchBar, FrameLayout.LayoutParams(-1, Metrics.SEARCH_H.dp, Gravity.BOTTOM).apply { setMargins(Metrics.PAGE_PAD.dp, 0, Metrics.PAGE_PAD.dp, 12.dp) })
        }
        val rootCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ui.pageBg)
            addView(stack, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        window.setBackgroundDrawable(ColorDrawable(ui.pageBg))
        window.statusBarColor = android.graphics.Color.TRANSPARENT; window.navigationBarColor = android.graphics.Color.TRANSPARENT
        setContentView(rootCol)
        WindowCompat.getInsetsController(window, rootCol).apply { isAppearanceLightStatusBars = !ui.night; isAppearanceLightNavigationBars = !ui.night }
        // Edge-to-edge (targetSdk 35): the nav bar sits under the status bar; the list pads by the nav bar / keyboard (IME)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(rootCol) { _, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            rootCol.setPadding(0, 0, 0, 0)          // full screen: the page runs under the status bar
            insetTop = b.top
            (nav.layoutParams as FrameLayout.LayoutParams).topMargin = insetTop   // header capsule sits just below the status bar
            nav.requestLayout()
            applyTopPad()
            insetBottom = maxOf(b.bottom, ime.bottom)
            (searchBar.layoutParams as FrameLayout.LayoutParams).bottomMargin = insetBottom + 12.dp   // rides above the keyboard
            searchBar.requestLayout()
            applyColPad()
            setup?.setInsets(insetTop, insetBottom)
            studio?.setInsets(insetTop, insetBottom)
            wrapped?.setInsets(insetTop, insetBottom)
            clSheet?.setInsets(insetBottom)
            val field = testInput
            if (ime.bottom > 0 && field != null && field.hasFocus()) {
                scroll.post { field.requestRectangleOnScreen(android.graphics.Rect(0, 0, field.width, field.height + 24.dp), false) }
            }
            insets
        }
        renderPage()
        if (!Profile.setupDone(this)) {
            val s = SetupScreen(this, ui,
                savedInstanceState?.getInt("setup_step", 0) ?: 0,
                savedInstanceState?.getString("setup_draft").orEmpty().ifEmpty { Profile.name(this) }) { finishSetup() }
            setup = s
            stack.addView(s, FrameLayout.LayoutParams(-1, -1))
            s.setInsets(insetTop, insetBottom)
            if (savedInstanceState != null) s.start(80L) else content.postDelayed({ s.start() }, Opening.MAX_MS + 500L)
        }
        maybeShowWhatsNew()
        if (savedInstanceState == null) openFromIntent(intent)
        if (savedInstanceState?.getBoolean("studio_open") == true && setup == null) content.post { if (!isDestroyed && !isFinishing) openStudio() }
        scroll.doOnLayout { splashReady = true }      // rows are laid out: the splash can let go
        searchBar.post { (searchBar as? GlassBar)?.pulse(900) }
        if (savedInstanceState != null) {
            // recreated (accent / mode changed): fade in instead of flashing, and stay where the person was scrolled
            // the glass capsule samples the page under it: while the page is still transparent it would capture a dark grey, so it
            // stays hidden through the fade and glasses in once the page is solid
            val home = page == Page.HOME
            rootCol.alpha = 0f; if (home) { searchBar.alpha = 0f; nav.alpha = 0f }
            rootCol.animate().alpha(1f).setDuration(BlurTextTokens.IN_MS).setInterpolator(BlurTextTokens.inEase).withEndAction {
                if (home) { searchBar.animate().alpha(1f).setDuration(BlurTextTokens.IN_MS).setInterpolator(BlurTextTokens.inEase).start(); nav.animate().alpha(1f).setDuration(BlurTextTokens.IN_MS).setInterpolator(BlurTextTokens.inEase).start(); (searchBar as? GlassBar)?.pulse(900); pulseNav(900) }
            }.start()
            val y = savedInstanceState.getInt("scrollY", 0)
            if (y > 0) scroll.doOnLayout { it.scrollTo(0, y) }
        }
    }

    /** Bottom padding of the list: the system bars / keyboard, plus room for the floating search capsule on Home. */
    private fun applyColPad() = col.setPadding(Metrics.PAGE_PAD.dp, 4.dp, Metrics.PAGE_PAD.dp, insetBottom + 32.dp + when (page) { Page.HOME -> Metrics.SEARCH_H.dp + 24.dp; Page.UPDATE -> ChangelogSheet.HEADER_H.dp + 16.dp; else -> 0 })

    /**
     * The nav floats over the page. Home lets the list scroll under the glass header (no fade, no clip); the other pages
     * start below the nav (under the pinned preview when there is one) and keep their soft top fade.
     */
    private fun applyTopPad() {
        val nh = Metrics.NAV_H.dp + insetTop
        val home = page == Page.HOME
        val hasPreview = pinned.visibility == View.VISIBLE
        pinned.setPadding(Metrics.PAGE_PAD.dp, nh + 2.dp, Metrics.PAGE_PAD.dp, 10.dp)
        scroll.setPadding(0, if (hasPreview) 0 else nh, 0, 0)
        scroll.clipToPadding = !home
        scroll.isVerticalFadingEdgeEnabled = !home
    }

    private var insetTop = 0

    private fun setSearchText(t: String) { searchSilent = true; searchInput.setText(t); searchSilent = false }

    /** Round liquid-glass button (same glass as the search capsule). The tap is caught by a child, so it never depends on the glass view's own touch handling. */
    private fun glassButton(desc: String, icon: Int, onClick: () -> Unit): GlassBar = GlassBar(this, { content }, ui.glassVeil).also { glass ->
        glass.contentDescription = desc
        glass.bevelWidth = 12.dp.toFloat(); glass.refractionHeight = 12.dp.toFloat()
        val tap = FrameLayout(this).apply {
            isClickable = true; isFocusable = true
            addView(ImageView(context).apply {
                setImageResource(icon); imageTintList = ColorStateList.valueOf(ui.onSurface)
            }, FrameLayout.LayoutParams(26.dp, 26.dp, Gravity.CENTER))
            setOnClickListener { onClick() }
            setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> glass.animate().scaleX(0.9f).scaleY(0.9f).setDuration(90).start()
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> glass.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
                }
                false
            }
        }
        glass.addView(tap, FrameLayout.LayoutParams(-1, -1))
    }

    /** The … button: its glass grows into a menu and folds back into the button (ported from Glimfiles). */
    private fun openMenu() {
        if (menu?.isOpen == true) return
        val face = ResourcesCompat.getFont(this, R.font.gsr_medium) ?: android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        val hl = (ui.onSurface and 0x00FFFFFF) or (0x26 shl 24)
        menu = MenuMorph(this, menuRoot, { content }, ui.glassVeil, ui.onSurface, ui.error, hl, face).also {
            it.show(navMore, R.drawable.ic_more_horiz, listOf(
                MenuEntry("Update", R.drawable.ic_set_update) { go(Page.UPDATE) },
                MenuEntry("About", R.drawable.ic_set_info) { go(Page.ABOUT) },
                MenuEntry("Source code", R.drawable.ic_set_more) { openUrl(REPO) },
            ))
        }
    }

    private fun pulseNav(ms: Long) {
        (navBack as? GlassBar)?.pulse(ms); (navBrand as? GlassBar)?.pulse(ms); (navMore as? GlassBar)?.pulse(ms)
    }

    private fun buildNav(): FrameLayout = FrameLayout(this).apply {
        // transparent on Home (the glass samples the page under it); opaque on sub-pages (see renderPage)
        clipChildren = false
        // iOS 26: Back is a round glass button (no text, no bar line); the small title still arrives as the large one scrolls away
        navBack = glassButton("Back", R.drawable.ic_chevron_left) { up() }.apply { visibility = View.GONE }
        addView(navBack, FrameLayout.LayoutParams(Metrics.BACK.dp, Metrics.BACK.dp, Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = Metrics.PAGE_PAD.dp })
        // Home: the brand is a glass capsule (plain logo glyph + name) and a round glass button opens About, like the other Glim apps
        navBrand = GlassBar(context, { content }, ui.glassVeil).apply {
            bevelWidth = 12.dp.toFloat(); refractionHeight = 12.dp.toFloat()
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(14.dp, 0, 18.dp, 0)
                navLogo = ImageView(context).apply {
                    setImageResource(R.drawable.ic_brand)        // the same tri-tone art as the splash, so the flight lands without a colour change
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }
                addView(navLogo, LinearLayout.LayoutParams(21.dp, 22.dp).apply { marginEnd = 10.dp })
                addView(TextView(context).apply {
                    text = "Glimkey"; textSize = 18f; setTextColor(ui.onSurface)
                    ResourcesCompat.getFont(context, R.font.gsr_bold)?.let { typeface = it }
                })
            }, FrameLayout.LayoutParams(-2, -1))
        }
        addView(navBrand, FrameLayout.LayoutParams(-2, Metrics.BACK.dp, Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = Metrics.PAGE_PAD.dp })
        navMore = glassButton("More", R.drawable.ic_more_horiz) { openMenu() }
        addView(navMore, FrameLayout.LayoutParams(Metrics.BACK.dp, Metrics.BACK.dp, Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = Metrics.PAGE_PAD.dp })
        // full width so the old title keeps its room while it Blur-Replaces into the new one (it passes touches to Back)
        navTitle = BlurTextView(context).apply {
            textSize = 17f; setTextColor(ui.onSurface); alpha = 0f; gravity = Gravity.CENTER
            ResourcesCompat.getFont(context, R.font.gsr_bold)?.let { typeface = it }
        }
        addView(navTitle, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
    }

    /** The small title and the hairline arrive as the large title scrolls under the bar. */
    private fun updateNav(y: Int) {
        val p = ((y - 20.dp) / 28.dp.toFloat()).coerceIn(0f, 1f)
        navTitle.alpha = if (page == Page.HOME) 0f else p      // Home has no title: the brand capsule is the header
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState); outState.putBoolean("studio_open", studio != null); outState.putString("page", page.name); outState.putInt("scrollY", scroll.scrollY)
        setup?.let { outState.putInt("setup_step", it.stepIndex()); outState.putString("setup_draft", it.draftName()) }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            setup?.back() == true -> Unit
            wrapped?.back() == true -> Unit
            studioClosing -> Unit
            studio != null -> closeStudio()
            clSheet?.collapse() == true -> Unit
            menu?.isOpen == true -> menu?.dismiss()
            query.isNotEmpty() -> { query = ""; setSearchText(""); renderBody(animate = true, dir = BlurDir.DOWN) }
            page != Page.HOME -> up()
            else -> super.onBackPressed()
        }
    }

    override fun onResume() { super.onResume(); updateStatus(animate = true); resumeInstall(); setup?.refresh() }

    /** The "new build" notification opens Settings straight on the Update page. */
    private fun openFromIntent(i: Intent?) {
        if (i == null) return
        val target = when (i.getStringExtra(UpdateNotifier.EXTRA_OPEN)) { "update" -> Page.UPDATE; "ai" -> Page.AI; else -> return }
        i.removeExtra(UpdateNotifier.EXTRA_OPEN)
        content.post { if (!isDestroyed && !isFinishing && setup == null && page != target) go(target) }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); openFromIntent(intent) }

    /** Android 13+ asked for the notification permission; a no leaves the switch off so it never says one thing and does another. */
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTIFY && !UpdateNotifier.allowed(this)) {
            Prefs.setBool(this, UpdateNotifier.ON, false)
            android.widget.Toast.makeText(this, "Allow notifications for Glimkey to get update alerts", android.widget.Toast.LENGTH_LONG).show()
            if (page == Page.UPDATE) buildBody()
        }
    }

    private fun updateStatus(animate: Boolean = false) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val enabled = imm.enabledInputMethodList.any { it.packageName == packageName }
        val active = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.startsWith(packageName) == true
        val label = when { active -> "●  Active"; enabled -> "●  Tap to switch"; else -> "●  Tap to enable" }
        val badge = status
        if (animate && badge is BlurTextView) badge.setTextBlur(label) else badge?.text = label
        // the setup already turns the keyboard on; only when it is not active does the chip become a shortcut to fix that
        badge?.let { b ->
            if (active) { b.setOnClickListener(null); b.isClickable = false }
            else b.setOnClickListener { if (enabled) imm.showInputMethodPicker() else startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        }
    }

    /**
     * Change page. The page Blur-Replaces (the old one leaves along [pageDir], the new one arrives from blur). Going deeper
     * also opens the new page out of the row that was tapped ([from]); going back folds the old page into that row.
     */
    private fun go(p: Page, from: View? = null) {
        val leaving = page
        val forward = depth(p) > depth(leaving)
        pageDir = if (forward) BlurDir.LEFT else BlurDir.RIGHT
        motion.swap(
            content, pageDir, kids = { listOf(pinned, scroll) },
            growFrom = { if (forward && from != null) motion.rectOf(content, from, 16.dp.toFloat()) else null }, growView = pageBox,
            shrinkTo = { if (forward) null else rowFor[leaving]?.let { motion.rectOf(content, it, 16.dp.toFloat()) } },
        ) {
            page = p; query = ""; setSearchText(""); renderPage(); scroll.scrollTo(0, 0)
        }
    }

    /** A home row that opens [p]; remembered so the page can open out of it and fold back into it. */
    private fun pageLink(p: Page): View {
        val holder = arrayOfNulls<View>(1)
        val row = ui.link(p.label, p.sub, icon = p.icon, tone = p.ordinal) { go(p, holder[0]) }
        holder[0] = row
        rowFor[p] = row
        return row
    }

    // ---- rendering ----
    private fun renderPage() {
        top.removeAllViews()
        status = null
        if (page == Page.HOME) {
            val st = ui.badge(minW = 150.dp).also { status = it }
            val hero = LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(ui.heroTile(R.drawable.ic_set_typing), LinearLayout.LayoutParams(Metrics.HERO.dp, Metrics.HERO.dp).apply { marginEnd = 14.dp })
                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(BlurTextView(context).apply {
                            val named = Profile.name(this@SettingsActivity).isNotEmpty()
                            val hi = if (named) Profile.greeting(this@SettingsActivity) else "Glimkey Keyboard"
                            if (named && greetPending && setup == null && animationsOn(context)) {
                                greetPending = false
                                text = "Glimkey Keyboard"
                                postDelayed({ if (isAttachedToWindow) setTextBlur(hi) else text = hi }, 650L)
                            } else text = hi
                            textSize = 18f; setTextColor(ui.onSurface); setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END
                            ResourcesCompat.getFont(context, R.font.gsr_medium)?.let { typeface = it }
                        })
                        addView(st, LinearLayout.LayoutParams(-2, -2).apply { topMargin = 5.dp })
                    }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            top.addView(HomeCard(this, ui, hero, Profile.name(this).ifEmpty { "you" }) { openWrapped() }, ui.lp(bottom = 14.dp))
            updateStatus()
        } else {
            top.addView(ui.title(page.label).apply { setPadding(4.dp, 4.dp, 0, 6.dp) })
            if (page == Page.ABOUT) top.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, 18.dp, 0, 6.dp)
                addView(ImageView(context).apply {
                    setImageDrawable(packageManager.getApplicationIcon(packageName))
                    outlineProvider = object : android.view.ViewOutlineProvider() {
                        override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, 24.dp.toFloat()) }
                    }
                    clipToOutline = true
                }, LinearLayout.LayoutParams(88.dp, 88.dp))
                addView(TextView(context).apply {
                    text = "Glimkey"; textSize = 24f; setTextColor(ui.onSurface)
                    ResourcesCompat.getFont(context, R.font.gsr_bold)?.let { typeface = it }
                }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = 14.dp })
                addView(ui.badge().apply { text = "Version ${versionName()}" }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = 8.dp })
                addView(ui.note("An open-source keyboard with Material 3 Expressive shapes and iOS 26 looks.", top = 12.dp).apply {
                    gravity = Gravity.CENTER; textSize = 14f
                })
            })
        }
        nav.setBackgroundColor(if (page == Page.HOME) android.graphics.Color.TRANSPARENT else ui.pageBg)
        navBack.visibility = if (page == Page.HOME) View.GONE else View.VISIBLE
        navBrand.visibility = if (page == Page.HOME) View.VISIBLE else View.GONE
        navMore.visibility = if (page == Page.HOME) View.VISIBLE else View.GONE
        applyColPad()
        searchBar.animate().cancel()
        if (page == Page.HOME) { searchBar.visibility = View.VISIBLE; searchBar.animate().alpha(1f).setDuration(BlurTextTokens.IN_MS).setInterpolator(BlurTextTokens.inEase).start(); (searchBar as? GlassBar)?.pulse(700) }
        else searchBar.animate().alpha(0f).setDuration(BlurTextTokens.OUT_MS).setInterpolator(BlurTextTokens.outEase).withEndAction { if (page != Page.HOME) searchBar.visibility = View.GONE }.start()
        navTitle.setTextBlur(page.label, dir = pageDir)
        // the keyboard preview lives on the Appearance sub-pages and Layout (the pages whose options change it), pinned under the nav bar so every change is visible while adjusting it
        pinned.removeAllViews()
        if (isPreviewPage(page)) {
            previewHolder = LinearLayout(this).also { pinned.addView(it, FrameLayout.LayoutParams(-1, -2)) }
            pinned.visibility = View.VISIBLE
            buildPreview()
        } else { previewHolder = null; pinned.visibility = View.GONE }
        applyTopPad()
        pulseNav(700)
        updateNav(scroll.scrollY)
        renderBody()
        syncChangelogSheet()
    }

    /**
     * Rebuild the body. [animate] without [dir]: the content flows to its new state (a value that changed, a switch that
     * flipped, rows that came or went; see [SettingsMotion.flow]). With a [dir] (search results) the old cards Blur-Replace
     * into the new ones; typing faster than RAPID_GAP_MS just swaps. The page change does its own swap.
     */
    private fun renderBody(animate: Boolean = false, dir: BlurDir? = null) {
        if (studio != null) { renderStudioSheet(flow = animate && dir == null); return }      // studio mode owns the builder pages
        if (!animate) { buildBody(); return }
        // no direction: the page stays and its content flows (springs) to the new state; a direction: the content is replaced
        if (dir == null) { motion.flow(body) { buildBody() }; return }
        motion.swap(body, dir, kids = { (0 until body.childCount).map { body.getChildAt(it) } }, minGapMs = BlurTextTokens.RAPID_GAP_MS) { buildBody() }
    }

    private fun buildBody() {
        body.removeAllViews(); tryHeader = null
        when {
            page == Page.HOME && query.isNotBlank() -> searchResults()
            page == Page.HOME -> home()
            page == Page.APPEARANCE -> appearanceHub()
            page == Page.LOOK_BUILDER -> builderIntro()
            page == Page.UPDATE -> updatePage()
            page == Page.AI -> aiPage()
            page == Page.ABOUT -> {
                body.addView(ui.section("Project"))
                body.addView(ui.box(listOf(aboutItem("Changelog"), aboutItem("Source code"), aboutItem("Report an issue")), inset = ui.tileInset), ui.lp())
                body.addView(ui.section("Legal and credits"))
                body.addView(ui.box(listOf(aboutItem("License"), aboutItem("Font"), aboutItem("Key sounds"))), ui.lp())
                body.addView(ui.note("Version ${versionName()} · Made with care, on-device only. Nothing you type leaves your phone unless Translation or AI features are on.", top = 12.dp))
            }
            else -> {
                // one card per group (the list order is the display order), each under its own small label
                items.filter { it.page == page && it.visible() }.groupBy { it.group }.forEach { (group, rows) ->
                    if (group.isNotEmpty()) body.addView(ui.section(group))
                    body.addView(ui.box(rows.map { it.make() }), ui.lp())
                }
                pageNotes[page]?.let { note -> body.addView(ui.note(note)) }
                if (pageKeys[page] != null) body.addView(ui.box(listOf(
                    ui.action("Reset this page", "Return only the options on ${page.label} to their defaults", destructive = true) { confirmResetPage() })),
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = 24.dp })
            }
        }
    }

    /**
     * Build your own: a page like any other (same cards, same page transition, same springs). An intro with a live miniature
     * that floats, a short map of what the studio holds, and the way in. The studio itself opens over this page.
     */
    private fun builderIntro() {
        val resume = CustomTheme.isDirty(this)
        val spec = if (resume) CustomTheme.loadDraft(this) else CustomTheme.load(this)
        val swatch = ThemeSwatch(this, KbTheme.CUSTOM, spec)
        // the miniature drifts a few dp, like the keyboard in the studio; it stops when the page leaves
        if (animationsOn(this)) {
            val bob = android.animation.ValueAnimator.ofFloat(0f, (2 * Math.PI).toFloat()).apply {
                duration = 5600; repeatCount = android.animation.ValueAnimator.INFINITE
                interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener { swatch.translationY = Math.sin((it.animatedValue as Float).toDouble()).toFloat() * 3.dp }
            }
            swatch.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) { bob.start() }
                override fun onViewDetachedFromWindow(v: View) { bob.cancel() }
            })
        }
        val stage = FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 16.dp.toFloat(); setColor(ui.inputBg) }
            setPadding(28.dp, 22.dp, 28.dp, 22.dp)
            addView(swatch, FrameLayout.LayoutParams(-1, 96.dp))
        }
        body.addView(ui.card(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(stage, LinearLayout.LayoutParams(-1, -2))
            addView(BlurTextView(context).apply {
                text = if (resume) "Pick up where you left off" else "Make a keyboard that is yours"
                textSize = 20f; setTextColor(ui.onSurface)
                ResourcesCompat.getFont(context, R.font.gsr_medium)?.let { typeface = it }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 18.dp })
            addView(android.widget.TextView(context).apply {
                text = if (resume) "Your unsaved changes are still here. Your keyboard keeps its theme until you tap Use this theme."
                    else "Pick a skin, mix the colors, shape the keys. Your keyboard keeps its theme until you tap Use this theme."
                textSize = 14f; setTextColor(ui.onSurfaceVar); setLineSpacing(0f, 1.1f)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 6.dp })
            val openBtn = arrayOfNulls<View>(1)
            openBtn[0] = ui.button(if (resume) "Continue editing" else "Open studio", true) { openStudio(openBtn[0]) }
            addView(openBtn[0], LinearLayout.LayoutParams(-1, Metrics.BUTTON_H.dp).apply { topMargin = 18.dp })
            addView(ui.button("Import from code", false) { importTheme() },
                LinearLayout.LayoutParams(-1, Metrics.BUTTON_H.dp).apply { topMargin = 8.dp })
        }), ui.lp())
        body.addView(ui.section("In the studio"))
        body.addView(ui.box(listOf(
            ui.info("Look", "Skin, font, motion"),
            ui.info("Colors", "${ColorSlot.values().size} colors"),
            ui.info("Shape", "Corners and spacing"),
            ui.info("Save", "Use, name, share"),
        )), ui.lp())
        body.addView(ui.note("Tap a key on the floating keyboard to change its color. Drag the sheet down to see the keyboard on its own."))
    }

    private fun searchResults() {
        val q = query.trim().lowercase()
        val hits = items.filter {
            it.visible() && it.page != Page.LOOK_BUILDER &&      // the builder's options live in the studio, not in a result list
                (it.title.lowercase().contains(q) || it.keys.contains(q) || it.group.lowercase().contains(q) || it.page.label.lowercase().contains(q))
        }
        if (hits.isEmpty()) {
            body.addView(ui.empty("No matching settings"))
        } else {
            // each page's matches in their own card, labelled with where they live (Appearance › Colors)
            hits.groupBy { it.page }.forEach { (p, rows) ->
                body.addView(ui.section(p.parent?.let { "${it.label} › ${p.label}" } ?: p.label))
                body.addView(ui.box(rows.map { it.make() }), ui.lp())
            }
        }
    }

    /** Appearance is a menu: each sub-page holds one family of options (Colors and Glass only exist for Liquid Glass). */
    private fun appearanceHub() {
        val glass = KbTheme.current(this).isGlass
        val subs = listOf(Page.LOOK_THEME, Page.LOOK_COLOR, Page.LOOK_GLASS, Page.LOOK_KEYS, Page.LOOK_FX)
            .filter { glass || (it != Page.LOOK_COLOR && it != Page.LOOK_GLASS) }
        body.addView(ui.box(subs.map { p -> pageLink(p) }, inset = ui.tileInset), ui.lp())
        if (!glass) body.addView(ui.note(if (KbTheme.current(this) == KbTheme.CUSTOM) "Colors and Glass & blur are for the Liquid Glass theme. Your custom colors live under Theme & mode › Build your own."
            else "Colors and Glass & blur are for the Liquid Glass theme. Other themes bring their own palette.", top = 10.dp))
    }

    private fun home() {
        rowFor.clear()
        body.addView(LinearLayout(this).apply {
            addView(ui.button("Customize", false) { go(Page.APPEARANCE) }, LinearLayout.LayoutParams(0, Metrics.BUTTON_H.dp, 1f).apply { marginEnd = 6.dp })
            addView(ui.button("Test typing", true) { scroll.smoothScrollTo(0, (tryHeader?.top ?: 0) + this@SettingsActivity.top.height); focusTest() },
                LinearLayout.LayoutParams(0, Metrics.BUTTON_H.dp, 1f).apply { marginStart = 6.dp })
        }, ui.lp())
        body.addView(ui.section("Settings"))
        body.addView(ui.box(listOf(Page.APPEARANCE, Page.LAYOUT, Page.TYPING, Page.FEEDBACK, Page.EXTRAS)
            .map { p -> pageLink(p) }, inset = ui.tileInset), ui.lp())
        tryHeader = ui.section("Try it").also { body.addView(it) }
        val (wrap, input) = ui.testField(); testInput = input
        body.addView(ui.box(listOf(wrap)), ui.lp())
        body.addView(ui.section("More"))
        body.addView(ui.box(listOf(Page.ADVANCED, Page.ABOUT)
            .map { p -> pageLink(p) }, inset = ui.tileInset), ui.lp())
    }

    private fun showTypingStats() {
        val tv = android.widget.TextView(this).apply {
            text = TypingStats.report(this@SettingsActivity); textSize = 15f; setLineSpacing(0f, 1.15f)
            setPadding(24.dp, 8.dp, 24.dp, 0); setTextColor(ui.onSurface)
        }
        ui.tint(ui.dialog("Typing stats").setView(tv)
            .setPositiveButton("Close", null)
            .setNegativeButton("Reset") { _, _ -> TypingStats.reset(this) }
            .show())
    }

    // ---- Extras: snippets manager ----
    private fun showSnippets() {
        val l = Snippets.all(this)
        val b = ui.dialog("Snippets")
        if (l.isEmpty()) b.setMessage("No snippets yet. Add one, then type its shortcut and a space in any field.")
        else b.setItems(l.map { it.key + "   →   " + it.text.replace('\n', ' ').take(40) }.toTypedArray()) { _, i -> editSnippet(l[i]) }
        ui.tint(b.setPositiveButton("Add") { _, _ -> editSnippet(null) }.setNegativeButton("Close", null).show())
    }

    private fun editSnippet(old: Snippets.Snippet?) {
        val key = android.widget.EditText(this).apply { hint = ";mail"; setText(old?.key ?: ""); setSingleLine(); setTextColor(ui.onSurface) }
        val text = android.widget.EditText(this).apply { hint = "Text to insert"; setText(old?.text ?: ""); minLines = 2; setTextColor(ui.onSurface) }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24.dp, 8.dp, 24.dp, 0); addView(key); addView(text) }
        val b = ui.dialog(if (old == null) "New snippet" else "Edit snippet").setView(box)
            .setPositiveButton("Save") { _, _ ->
                if (!Snippets.put(this, key.text.toString(), text.text.toString(), old?.key))
                    android.widget.Toast.makeText(this, "Needs a shortcut and some text", android.widget.Toast.LENGTH_SHORT).show()
                showSnippets(); renderBody()
            }
            .setNegativeButton("Cancel") { _, _ -> showSnippets() }
        if (old != null) b.setNeutralButton("Delete") { _, _ -> Snippets.remove(this, old.key); showSnippets(); renderBody() }
        ui.tint(b.show())
    }

    private fun openWrapped() {
        if (wrapped != null) return
        val s = WrappedScreen(this, ui, onStoryStart = {}) { closeWrapped() }
        wrapped = s
        menuRoot.addView(s, FrameLayout.LayoutParams(-1, -1))
        s.setInsets(insetTop, insetBottom)
        s.alpha = 0f
        s.animate().alpha(1f).setDuration(260).start()
        s.start()
    }

    private fun closeWrapped() {
        val s = wrapped ?: return
        wrapped = null
        s.animate().alpha(0f).setDuration(220).withEndAction { menuRoot.removeView(s) }.start()
    }

    private fun targetCode() = Prefs.str(this, "tr_target", "").ifEmpty { Languages.defaultTarget(this) }

    private fun pickProvider() {
        val ps = Translator.Provider.values()
        ui.tint(ui.dialog("Translation service")
            .setSingleChoiceItems(ps.map { it.label }.toTypedArray(), ps.indexOf(Translator.provider(this))) { d, i ->
                Prefs.setStr(this, "tr_provider", ps[i].id); d.dismiss(); renderBody(animate = true)
            }.setNegativeButton("Cancel", null).show())
    }

    private fun pickTarget() {
        val ls = Languages.ordered(this)
        ui.tint(ui.dialog("Target language")
            .setSingleChoiceItems(ls.map { it.name }.toTypedArray(), ls.indexOfFirst { it.code == targetCode() }) { d, i ->
                Prefs.setStr(this, "tr_target", ls[i].code); d.dismiss(); renderBody(animate = true)
            }.setNegativeButton("Cancel", null).show())
    }

    private fun editUsername() {
        val input = EditText(this).apply {
            setText(Profile.name(this@SettingsActivity)); setSingleLine()
            setTextColor(ui.onSurface); setHintTextColor(ui.onSurfaceVar); textSize = 17f; hint = "username"
            setPadding(16.dp, 12.dp, 16.dp, 12.dp)
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 16.dp.toFloat(); setColor(ui.inputBg) }
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf(android.text.InputFilter { src, st, en, dest, ds, de ->
                val sb = StringBuilder()
                for (i in st until en) if (Profile.allowed(src[i])) sb.append(src[i])
                var out = sb.toString()
                val room = Profile.MAX - (dest.length - (de - ds))
                if (out.length > room) out = out.substring(0, maxOf(room, 0))
                if (out.length == en - st) null else out
            })
        }
        val wrap = FrameLayout(this).apply { setPadding(20.dp, 8.dp, 20.dp, 0); addView(input, FrameLayout.LayoutParams(-1, -2)) }
        ui.tint(ui.dialog("Username").setView(wrap)
            .setPositiveButton("Save") { _, _ ->
                val n = input.text.toString()
                if (Profile.check(n) == Profile.Check.OK) { Profile.setName(this, n); renderBody(animate = true) }
                else android.widget.Toast.makeText(this, "3 to 16 characters, starting with a letter", android.widget.Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null).show())
    }

    /** The setup is done: its layer fades away while Home springs in under it, top to bottom. */
    private fun finishSetup() {
        val s = setup ?: return
        setup = null
        greetPending = true
        renderPage()                                   // the Home header now greets by name, blurring in from the brand
        val home = page == Page.HOME
        val parts = mutableListOf<View>()
        parts += if (home) navMore else navBack
        parts += top
        for (i in 0 until minOf(body.childCount, 12)) parts += body.getChildAt(i)
        if (home) parts += searchBar
        val pop = SpringInterpolator(0.88f, 15f)
        parts.forEachIndexed { i, v ->
            v.animate().cancel()
            v.alpha = 0f; v.translationY = 18.dp.toFloat(); v.scaleX = 0.97f; v.scaleY = 0.97f
            v.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(160L + i * 32L).setDuration(pop.settleMs).setInterpolator(pop).start()
        }
        s.animate().cancel()
        s.animate().alpha(0f).scaleX(1.05f).scaleY(1.05f).setDuration(420).setInterpolator(BlurTextTokens.outEase)
            .withEndAction { (s.parent as? ViewGroup)?.removeView(s) }.start()
        content.postDelayed({ if (!isDestroyed && !isFinishing) maybeShowWhatsNew() }, 700)
    }

    private fun editText(title: String, key: String, secret: Boolean) {
        val input = EditText(this).apply {
            setText(Prefs.str(this@SettingsActivity, key, "")); setSingleLine()
            setTextColor(ui.onSurface); setHintTextColor(ui.onSurfaceVar); textSize = 17f
            setPadding(16.dp, 12.dp, 16.dp, 12.dp)
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 16.dp.toFloat(); setColor(ui.inputBg) }
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                if (secret) android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD else android.text.InputType.TYPE_TEXT_VARIATION_URI
            hint = if (secret) "Optional" else "https://your-server.example"
        }
        val wrap = android.widget.FrameLayout(this).apply { setPadding(20.dp, 8.dp, 20.dp, 0); addView(input, FrameLayout.LayoutParams(-1, -2)) }
        ui.tint(ui.dialog(title).setView(wrap)
            .setPositiveButton("Save") { _, _ -> Prefs.setStr(this, key, input.text.toString().trim()); renderBody(animate = true) }
            .setNegativeButton("Cancel", null).show())
    }

    /** A short footnote under a page's cards, for the things the rows alone do not explain. */
    private val pageNotes: Map<Page, String> = mapOf(
        Page.LOOK_KEYS to "Key shape and spacing are remembered separately for each theme. Height applies to every theme.",
        Page.FEEDBACK to "Tap effects and the back effect live in Appearance › Effects.",
        Page.EXTRAS to "Everything here is off by default, so the keyboard stays clean. Snippets and the recap stay on this device. The recap needs typing stats (Typing).",
        Page.TRANSLATE to "Off by default. When it is on, text is sent over the internet only while translate mode is open, to the service you pick. " +
            "Google uses an unofficial public endpoint that can change or stop working without notice; MyMemory has a small free daily limit; " +
            "LibreTranslate needs your own server.",
        Page.LAYOUT to "The strip button is the capsule at the right end of the word bar. Hold it for all features, swipe it to switch.",
    )

    /** Preference keys behind each page, for "Reset this page". */
    private val pageKeys: Map<Page, List<String>> by lazy {
        mapOf(
            Page.TYPING to listOf("suggest", "learn", TypingStats.PREF, "autocap", "keepcaps", "dblspace", "autocorrect", "spaceslide", "cursorloupe",
                "longpress_ms", "repeat_delay", "repeat_ms", "repeat_last"),
            Page.TRANSLATE to listOf("translate", "tr_provider", "tr_target", "tr_url", "tr_key"),
            Page.EXTRAS to listOf(Snippets.PREF, "alts_tr", "alts_pl"),
            Page.FUN to FunMode.KEYS,
            Page.LAYOUT to listOf("layout_style", "fieldaware", "numrow", "keyhint", "emoji", "emoji_pos", "onehand", "bottom_pad", "strip_feature", "strip_order", "strip_off"),
            Page.FEEDBACK to listOf("haptic", "haptic_strength", "haptic_style", "haptic_engine", "haptic_keytype", "haptic_adaptive", "haptic_release",
                "haptic_slide", "sound", "sound_style", "sound_vol", WrappedSound.PREF),
            Page.LOOK_THEME to listOf(KbTheme.PREF, "mode"),
            Page.LOOK_BUILDER to CustomTheme.KEYS,
            Page.LOOK_COLOR to listOf("preset", "accent_v2", "dynamic", "hue", "accent_style", "tritone"),
            Page.LOOK_GLASS to listOf("blur", "blur_tint", "blur_radius", "key_alpha", "key_tint", "key_depth", "refract", "lens", "preview_blur", "preview_blur_amt", "preview_blur_tint"),
            Page.LOOK_KEYS to listOf("keypreview", "key_h", "key_h_land") + KbTheme.values().filter { it != KbTheme.CUSTOM }.flatMap { listOf(it.keyRKey, it.keyGapKey) },
            Page.LOOK_FX to listOf(TapEffect.PREF, TapEffect.COLOR_PREF, BackEffect.PREF, "glass_fx", "blur_text_lite"),
        )
    }

    private fun confirmResetPage() {
        val pg = if (building()) Page.LOOK_BUILDER else page      // in the studio the builder options are reset; the page underneath is only the intro
        var keys = pageKeys[pg] ?: return
        // the Keys page shows the key shape / spacing of the theme in use, so it resets the custom theme's only while that one is in use
        if (pg == Page.LOOK_KEYS && KbTheme.current(this) == KbTheme.CUSTOM) keys = keys + listOf(CustomTheme.K_KEY_R, CustomTheme.K_KEY_GAP)
        val builder = pg == Page.LOOK_BUILDER
        val touchesCustom = !builder && CustomTheme.K_KEY_R in keys
        val d = ui.dialog(if (pg == Page.LOOK_BUILDER) "Reset theme?" else "Reset ${pg.label}?")
            .setMessage("Only the options on this page return to their defaults.")
            .setPositiveButton("Reset") { _, _ ->
                if (builder) {      // back to the starter look, in the draft only: the keyboard keeps the theme it has
                    CustomTheme.discardDraft(this); CustomTheme.loadDraft(this).saveDraft(this); CustomTheme.markDirty(this)
                } else Prefs.remove(this, keys)
                if (touchesCustom) CustomTheme.bump(this)      // the keyboard rebuilds on a new revision
                if (studio != null) { refreshPreview(); renderBody(animate = true) } else recreate()      // the studio just shows the starter look
            }
            .setNegativeButton("Cancel", null).create()
        d.setOnShowListener { ui.tint(d, destructive = true) }
        d.show()
    }

    private fun confirmReset() {
        val d = ui.dialog("Reset all keyboard settings?")
            .setMessage("Themes, layout and preferences return to their defaults. Your notes, snippets, saved themes and username stay. Typing stats are cleared.")
            .setPositiveButton("Reset") { _, _ ->
                val rev = Prefs.int(this, CustomTheme.REV, 0)
                // what the person wrote or saved is not a setting: keep it through the reset
                val keep = listOf(NoteStore.KEY, Snippets.STORE, CustomTheme.K_SAVED, Profile.NAME, "first_at").associateWith { Prefs.str(this, it, "") }
                val setupDone = Profile.setupDone(this)
                val seenBuild = Prefs.int(this, "seen_build", 0)      // or the "What's new" sheet would show again after a reset
                Prefs.clear(this)
                Prefs.setInt(this, "seen_build", seenBuild)
                keep.forEach { (k, v) -> if (v.isNotEmpty()) Prefs.setStr(this, k, v) }
                if (setupDone) Profile.markDone(this)
                Prefs.setInt(this, CustomTheme.REV, rev)       // keep the counter going up, then bump: the keyboard must rebuild
                CustomTheme.bump(this)
                go(Page.HOME); recreate()
            }
            .setNegativeButton("Cancel", null).create()
        d.setOnShowListener { ui.tint(d, destructive = true) }
        d.show()
    }

    private fun focusTest() {
        testInput?.requestFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(testInput, 0)
    }

    // ---- live preview: same KeyView + KbTokens as the real keyboard, 60% scale, mirrors number row / emoji key / strip button ----
    /** Re-read the glow settings on every glass control on screen (the back button, the brand chip, the search capsule), live while a slider is dragged. */
    private fun refreshGlow() {
        fun walk(v: View) {
            if (v is GlassBar) v.refreshGlow()
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(window.decorView)
    }

    private fun refreshPreview() { studio?.refresh(CustomTheme.loadDraft(this)); if (previewHolder != null) buildPreview() }

    private fun buildPreview() {
        val holder = previewHolder ?: return
        // keycap shape morph: the keys that are rebuilt flow from the size the old ones had on screen (a running morph carries over)
        val before = ArrayList<KeyView>().also { collectKeys(holder, it) }.map { it.visualW to it.visualH }
        // while building, the preview shows the custom theme even if another one is in use
        val th = if (building()) KbTheme.CUSTOM else KbTheme.current(this)
        // ...and it shows the draft, so what is being built never leaks into the keyboard that is in use
        val draft = if (building()) CustomTheme.loadDraft(this) else null
        val t = KbTokens(this, th, draft)
        // the studio shows the real keyboard at its real size (same padding, key sizes, strip and shell fill as PillboardService);
        // the pinned preview on the other pages stays a 60% miniature
        val real = studio != null
        val scale = if (real) 1f else 0.6f
        val h = (Prefs.int(this, "key_h", 50).dp * scale).toInt()
        val gDp = draft?.keyGap ?: Prefs.keyGap(this, th)
        val g = (gDp.dp * scale).toInt()
        holder.removeAllViews()
        val blurAsked = t.blurCapable && Prefs.bool(this@SettingsActivity, "blur", false)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (real) setPadding(7.dp, 8.dp, 7.dp, 8.dp) else setPadding(5.dp, 6.dp, 5.dp, 6.dp)
            // the real keyboard: solid shell when blur is off, the tinted shell when it is on (the studio cannot blur what is
            // behind it, so it shows the tint only)
            background = if (real) t.shell(if (blurAsked) t.glassFillBlur else t.background, squareBottom = false)
                else t.shell(if (blurAsked) t.glassFillBlur else t.glassFill)
        }
        // same refraction as the real keyboard, so the toggle is visible right here
        if (Build.VERSION.SDK_INT >= 33 && t.isGlass) ShellRefraction(card, t.containerRadius).update(Prefs.bool(this, "refract", false))
        if (Prefs.bool(this, "suggest", true) || Prefs.bool(this, "translate", false)) {
            val stripFont = if (real) androidx.core.content.res.ResourcesCompat.getFont(this, R.font.gsr_medium) else null
            card.addView(LinearLayout(this).apply {
                isBaselineAligned = false
                background = t.stripBackground()
                if (real) setPadding(3.dp, 3.dp, 3.dp, 3.dp) else setPadding(2.dp, 2.dp, 2.dp, 2.dp)
                listOf("I", "The", "I'm").forEachIndexed { i, w ->
                    if (i > 0) addView(android.view.View(context).apply { setBackgroundColor(t.divider) },
                        LinearLayout.LayoutParams(1.dp, if (real) 14.dp else 12.dp).apply { gravity = Gravity.CENTER_VERTICAL })
                    addView(android.widget.TextView(context).apply {
                        text = w; textSize = if (real) 16f else 13f; gravity = Gravity.CENTER; setTextColor(t.keyText)
                        if (t.typeface != null) typeface = t.typeface else if (i == 1 && stripFont != null) typeface = stripFont
                    }, LinearLayout.LayoutParams(0, -1, 1f))
                }
                // the strip button, showing the feature it currently carries
                addView(ImageView(context).apply {
                    setImageResource(StripFeature.current(this@SettingsActivity).iconNow(this@SettingsActivity))
                    imageTintList = ColorStateList.valueOf(t.keyText); alpha = 0.85f
                    if (real) setPadding(12.dp, 10.dp, 12.dp, 10.dp) else setPadding(7.dp, 7.dp, 7.dp, 7.dp)
                }, LinearLayout.LayoutParams(if (real) 46.dp else 32.dp, -1))
            }, LinearLayout.LayoutParams(-1, if (real) 42.dp else 30.dp).apply {
                if (real) setMargins(3.dp, 0, 3.dp, 3.dp) else setMargins(2.dp, 0, 2.dp, 2.dp)
            })
        }
        /** label, weight, style, icon (0 = text key) */
        class K(val label: String, val w: Float, val style: KeyStyle = KeyStyle.LETTER, val icon: Int = 0)
        val hintsOn = Prefs.bool(this, "keyhint", false)
        val numRowOn = Prefs.bool(this, "numrow", false)
        fun row(keys: List<K>, rh: Int = h, gutter: Float = 0f) = LinearLayout(this).apply {
            isBaselineAligned = false
            if (gutter > 0f) addView(android.view.View(context), LinearLayout.LayoutParams(0, 1, gutter))
            keys.forEach { k ->
                addView(KeyView(context, k.label, k.style, t, false, k.icon) {}.apply {
                    tag = k.style                              // the studio maps a tap on this key to its colour slot
                    if (real) setHitInset(gDp.dp, (gDp + 2).dp)      // exactly how the real keyboard spaces its keys
                    else { textSize = if (k.label.length == 1 && k.icon == 0) 16f else 13f; iconSize = 16.dp }
                    if (hintsOn && k.icon == 0 && k.label.length == 1 && k.label[0].isLetter()) {
                        if (!real) hintSizeSp = 7f
                        hintChar = keyHint(k.label[0], numRowOn)
                    }
                }, if (real) LinearLayout.LayoutParams(0, rh + 2 * (gDp + 2).dp, k.w)
                   else LinearLayout.LayoutParams(0, rh, k.w).apply { setMargins(g, g + 2.dp, g, g + 2.dp) })
            }
            if (gutter > 0f) addView(android.view.View(context), LinearLayout.LayoutParams(0, 1, gutter))
        }
        fun letters(s: String) = s.map { K("$it", 1f) }
        if (Prefs.bool(this, "numrow", false)) card.addView(row(letters("1234567890"), (h * 0.8f).toInt()))
        card.addView(row(letters("qwertyuiop")))
        card.addView(row(letters("asdfghjkl"), gutter = 0.5f))
        card.addView(row(listOf(K("Shift", 1.5f, KeyStyle.SPECIAL, R.drawable.ic_shift)) + letters("zxcvbnm") +
            K("Backspace", 1.5f, KeyStyle.SPECIAL, R.drawable.ic_backspace)))
        val gb = Prefs.gboard(this)
        val emojiBeside = Prefs.bool(this, "emoji", true) && (gb || Prefs.str(this, "emoji_pos", "capsule") == "comma")
        val emojiKey = listOf(K("Emoji", 0.85f, KeyStyle.SPECIAL, R.drawable.ic_emoji))
        card.addView(row(listOf(K(if (gb) "?123" else "123", 1.35f, KeyStyle.SPECIAL)) +
            (if (emojiBeside && !gb) emojiKey else emptyList()) +
            listOf(K(",", 0.85f, KeyStyle.SPECIAL)) +
            (if (emojiBeside && gb) emojiKey else emptyList()) +
            listOf(K("space", if (emojiBeside) 3.6f else 4.45f, KeyStyle.SPECIAL),
                K(".", 0.85f, KeyStyle.SPECIAL),
                if (gb) K("return", 1.5f, KeyStyle.ACCENT, R.drawable.ic_enter) else K("return", 1.5f, KeyStyle.ACCENT))))
        val oneHand = if (page == Page.LAYOUT) Prefs.str(this, "onehand", "off") else "off"
        if (oneHand == "off") holder.addView(card, LinearLayout.LayoutParams(-1, -2))
        else holder.addView(LinearLayout(this).apply {
            // the real keyboard keeps 78% of the width and hugs one side, the other 22% stays free
            if (oneHand == "right") addView(android.view.View(context), LinearLayout.LayoutParams(0, 1, 0.22f))
            addView(card, LinearLayout.LayoutParams(0, -2, 0.78f))
            if (oneHand == "left") addView(android.view.View(context), LinearLayout.LayoutParams(0, 1, 0.22f))
        }, LinearLayout.LayoutParams(-1, -2))
        if (page == Page.LAYOUT) {
            // the phone's gesture bar under the keyboard, so Bottom spacing reads as the lift above it
            val lift = (Prefs.int(this, "bottom_pad", 0).dp * scale).toInt()
            holder.addView(FrameLayout(this).apply {
                addView(android.view.View(context).apply {
                    background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 100.dp.toFloat(); setColor(ui.onSurfaceVar) }
                    alpha = 0.35f
                }, FrameLayout.LayoutParams(84.dp, 4.dp, Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM).apply { bottomMargin = 4.dp })
            }, LinearLayout.LayoutParams(-1, (12.dp + lift).coerceAtLeast(6.dp)))
        }
        val after = ArrayList<KeyView>().also { collectKeys(card, it) }
        // dragging a slider rebuilds the preview every step: only a change after a pause morphs (same rule as the text), a drag just snaps
        val nowMs = android.os.SystemClock.uptimeMillis()
        val calm = nowMs - lastPreviewAt >= BlurTextTokens.RAPID_GAP_MS
        lastPreviewAt = nowMs
        if (calm && after.size == before.size) after.forEachIndexed { i, k -> if (before[i].first > 0) k.startShapeMorph(before[i].first, before[i].second) }
    }

    private fun collectKeys(v: View, out: MutableList<KeyView>) {
        if (v is KeyView) out.add(v)
        else if (v is ViewGroup) for (i in 0 until v.childCount) collectKeys(v.getChildAt(i), out)
    }
}
