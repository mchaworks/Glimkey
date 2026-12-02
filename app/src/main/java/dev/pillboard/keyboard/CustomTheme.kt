package dev.pillboard.keyboard

import android.content.Context
import android.graphics.Color
import android.util.Base64
import androidx.core.graphics.ColorUtils
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream

/** Typeface choices of a custom theme. */
enum class CustomFont(val id: String, val label: String, val overlay: Int) {
    ROUNDED("rounded", "Rounded (default)", 0),
    CLEAN("clean", "Clean", R.style.Overlay_Font_Medium),
    SERIF("serif", "Serif", R.style.Overlay_Font_Serif),
    MONO("mono", "Monospace", R.style.Overlay_Font_Mono),
    CONDENSED("condensed", "Condensed", R.style.Overlay_Font_Condensed),
    PIXEL("pixel", "Pixel", R.style.Overlay_Font_Pixel);

    companion object { fun of(id: String?) = values().firstOrNull { it.id == id } ?: ROUNDED }
}

/** Key motion of a custom theme. AUTO keeps the motion of the chosen skin. */
enum class KeyFeel(val id: String, val label: String, val damping: Float?, val omega: Float?, val shrinkDp: Int?) {
    AUTO("auto", "Auto", null, null, null),
    SOFT("soft", "Soft", 0.80f, 22f, 3),
    BOUNCY("bouncy", "Bouncy", 0.50f, 34f, 4),
    INSTANT("instant", "Instant", 0.98f, 90f, 0);

    companion object { fun of(id: String?) = values().firstOrNull { it.id == id } ?: AUTO }
}

/** The editable colours of a custom theme; the rest of a palette is derived from them. */
enum class ColorSlot(val key: String, val title: String, val sub: String, val alpha: Boolean) {
    BG("ct_c_bg", "Shell", "The case behind the keys", false),
    KEY("ct_c_key", "Keys", "Letter keys", false),
    TEXT("ct_c_text", "Key text", "Letters and icons", false),
    SPECIAL("ct_c_special", "Special keys", "Shift, 123, space, backspace", false),
    ACCENT("ct_c_accent", "Accent", "Enter and the active Shift", false),
    PRESSED("ct_c_pressed", "Pressed key", "What a key turns into under your finger", false),
    LINE("ct_c_line", "Outline", "Key border or rim light", true),
    SHADOW("ct_c_shadow", "Shadow", "Card shadow, extrusion or ghost", false),
    TEXTURE("ct_c_texture", "Texture", "Ruled lines, glow, dither or pixel grid", true);

    /** Whether the [skin] draws anything with this colour (unused ones are hidden in the builder). */
    fun usedBy(skin: KeySkin) = when (this) {
        LINE -> skin != KeySkin.FLAT
        SHADOW -> skin == KeySkin.PAPER || skin == KeySkin.CLAY || skin == KeySkin.LCD
        TEXTURE -> skin == KeySkin.PAPER || skin == KeySkin.TERMINAL || skin == KeySkin.PIXEL || skin == KeySkin.LCD
        else -> true
    }
}

val KeySkin.label: String get() = when (this) {
    KeySkin.FLAT -> "Flat · tonal keycaps"
    KeySkin.PAPER -> "Paper · index cards, hard shadow"
    KeySkin.TERMINAL -> "Terminal · outlined, inverts when pressed"
    KeySkin.MECHANICAL -> "Mechanical · dished caps that sink"
    KeySkin.CLAY -> "Clay · soft extruded keys"
    KeySkin.PIXEL -> "Pixel · notched 8-bit blocks"
    KeySkin.LCD -> "LCD · ink on green, ghosted"
}

val KeySkin.shortLabel: String get() = label.substringBefore(" ·")

/**
 * A theme the user builds: skin (how a key is drawn), geometry, nine colours, typeface and motion. Stored as separate
 * preference keys ("ct_*") so the normal sliders and Reset work on it; shared as a short text code ([toCode] / [decode]).
 */
class CustomTheme(
    val name: String, val skin: KeySkin, val font: CustomFont, val feel: KeyFeel,
    val keyR: Int, val keyGap: Int, val shellR: Int, val stripR: Int, val popupR: Int,
    val colors: IntArray,
    val wall: WallShell = WallShell.OFF,
    /** The colours as the user set them; [colors] is what the keyboard shows (these, or what a wallpaper shell makes of them). Saved and shared. */
    val baseColors: IntArray = colors,
) {
    fun color(s: ColorSlot) = colors[s.ordinal]
    /** Single palette for day and night, so the tones (shadows, lift) follow how dark the shell is. */
    val dark: Boolean get() = ColorUtils.calculateLuminance(opaque(color(ColorSlot.BG))) < 0.4

    val soundFolder: String get() = when (skin) {
        KeySkin.FLAT -> "glass"; KeySkin.PAPER -> "paper"; KeySkin.TERMINAL -> "terminal"
        KeySkin.MECHANICAL -> "mechanical"; KeySkin.CLAY -> "neu"; KeySkin.PIXEL -> "pixel"; KeySkin.LCD -> "lcd"
    }

    internal fun palette(): Palette {
        fun col(s: ColorSlot) = opaque(color(s))
        val txt = col(ColorSlot.TEXT); val key = col(ColorSlot.KEY); val pressed = col(ColorSlot.PRESSED); val accent = col(ColorSlot.ACCENT)
        val line = color(ColorSlot.LINE)
        val clear = Color.TRANSPARENT
        return Palette(
            bg = col(ColorSlot.BG), key = key, keyText = txt,
            special = col(ColorSlot.SPECIAL), specialText = txt,
            accent = accent, onAccent = inkOn(accent),
            pressed = pressed, pressedText = if (ColorUtils.calculateContrast(txt, pressed) >= 3.0) txt else inkOn(pressed),
            pressedSpecial = pressed,
            line = line, specialLine = ColorUtils.setAlphaComponent(line, (Color.alpha(line) * 0.75f).toInt()),
            shellLine = when (skin) {
                KeySkin.MECHANICAL -> 0x66000000
                KeySkin.CLAY, KeySkin.FLAT -> ColorUtils.setAlphaComponent(txt, 0x1A)
                else -> line
            },
            rule = color(ColorSlot.TEXTURE),
            stripFill = ColorUtils.setAlphaComponent(txt, 0x14),
            stripStroke = when (skin) {
                KeySkin.PAPER, KeySkin.TERMINAL, KeySkin.PIXEL, KeySkin.LCD -> line
                KeySkin.MECHANICAL -> ColorUtils.setAlphaComponent(txt, 0x40)
                else -> clear
            },
            divider = ColorUtils.setAlphaComponent(txt, 0x33), stripPressed = ColorUtils.setAlphaComponent(txt, 0x24),
            popupFill = key, shadow = col(ColorSlot.SHADOW),
        )
    }

    /** Writes this theme as the live Custom theme (the one the keyboard uses) and makes the keyboard rebuild. */
    fun save(c: Context) { write(c, draft = false); bump(c) }

    /** Writes this theme as the builder's working draft. The keyboard never reads it, so nothing changes until it is applied. */
    fun saveDraft(c: Context) = write(c, draft = true)

    private fun write(c: Context, draft: Boolean) {
        fun k(key: String) = if (draft) draftKey(key) else key
        Prefs.setStr(c, k(K_NAME), name); Prefs.setStr(c, k(K_SKIN), skin.name.lowercase())
        Prefs.setStr(c, k(K_FONT), font.id); Prefs.setStr(c, k(K_FEEL), feel.id); Prefs.setStr(c, k(K_WALL), wall.id)
        Prefs.setInt(c, k(K_KEY_R), keyR); Prefs.setInt(c, k(K_KEY_GAP), keyGap); Prefs.setInt(c, k(K_SHELL_R), shellR)
        Prefs.setInt(c, k(K_STRIP_R), stripR); Prefs.setInt(c, k(K_POPUP_R), popupR)
        ColorSlot.values().forEach { Prefs.setInt(c, k(it.key), baseColors[it.ordinal]) }
    }

    /** Share code: "GKT1-" + deflated compact JSON, URL-safe base64. */
    fun toCode(): String {
        val o = JSONObject()
        o.put("v", 1); o.put("n", name); o.put("s", skin.name.lowercase()); o.put("f", font.id); o.put("m", feel.id); if (wall != WallShell.OFF) o.put("w", wall.id)
        o.put("g", JSONArray(listOf(keyR, keyGap, shellR, stripR, popupR)))
        o.put("c", JSONArray(baseColors.map { String.format("%08X", it) }))
        val bos = ByteArrayOutputStream()
        DeflaterOutputStream(bos).use { it.write(o.toString().toByteArray(Charsets.UTF_8)) }
        return PREFIX + Base64.encodeToString(bos.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    /** The same theme under another name (the name is cleaned like any other). */
    fun renamed(newName: String) = CustomTheme(
        cleanName(newName), skin, font, feel, keyR, keyGap, shellR, stripR, popupR, colors.copyOf(), wall, baseColors.copyOf(),
    )

    fun shareText() = "Glimkey theme \u201C$name\u201D\n${toCode()}"

    companion object {
        const val PREFIX = "GKT1-"
        const val K_NAME = "ct_name"; const val K_SKIN = "ct_skin"; const val K_FONT = "ct_font"; const val K_FEEL = "ct_feel"
        const val K_KEY_R = "ct_key_r"; const val K_KEY_GAP = "ct_key_gap"; const val K_SHELL_R = "ct_shell_r"
        const val K_STRIP_R = "ct_strip_r"; const val K_POPUP_R = "ct_popup_r"; const val K_WALL = "ct_wall"
        /** Bumped on every change so the keyboard service knows to rebuild. */
        const val REV = "ct_rev"
        /** The library: share codes of the themes saved under Theme (a JSON array). Not part of [KEYS], so Reset keeps it. */
        const val K_SAVED = "ct_saved"
        /** The theme's own preferences. [REV] is deliberately not here: it is a counter that must only ever go up (see [bump]),
         *  or a Reset / Restore could land on a revision the keyboard already built and never rebuild. */
        val KEYS: List<String> = listOf(K_NAME, K_SKIN, K_FONT, K_FEEL, K_KEY_R, K_KEY_GAP, K_SHELL_R, K_STRIP_R, K_POPUP_R, K_WALL) +
            ColorSlot.values().map { it.key }
        /** How many themes the library keeps. */
        const val MAX_SAVED = 12

        // ---- the builder's working draft: edited freely, never read by the keyboard until it is applied or saved ----
        /** The draft's twin of a theme preference key ("ct_c_bg" -> "cd_c_bg"). */
        fun draftKey(key: String) = "cd_" + key.removePrefix("ct_")
        /** True while the draft holds changes that are in neither the library nor the live Custom theme. */
        const val DRAFT_DIRTY = "cd_dirty"
        val DRAFT_KEYS: List<String> = KEYS.map { draftKey(it) } + DRAFT_DIRTY
        fun hasDraft(c: Context) = Prefs.has(c, draftKey(K_SKIN))
        fun isDirty(c: Context) = hasDraft(c) && Prefs.bool(c, DRAFT_DIRTY, false)
        fun markDirty(c: Context, on: Boolean = true) = Prefs.setBool(c, DRAFT_DIRTY, on)
        /** Opens the builder: resumes the draft, or starts one as a copy of the live Custom theme. */
        fun startDraft(c: Context) { if (!hasDraft(c)) { load(c).saveDraft(c); markDirty(c, false) } }
        fun discardDraft(c: Context) = Prefs.remove(c, DRAFT_KEYS)
        fun loadDraft(c: Context): CustomTheme = load(c, draft = true)

        private fun opaque(c: Int) = c or 0xFF000000.toInt()
        private fun inkOn(c: Int): Int {
            val o = opaque(c); val dark = 0xFF111111.toInt()
            return if (ColorUtils.calculateContrast(dark, o) >= ColorUtils.calculateContrast(Color.WHITE, o)) dark else Color.WHITE
        }
        fun saved(c: Context): List<CustomTheme> = try {
            val a = JSONArray(Prefs.str(c, K_SAVED, "[]"))
            (0 until a.length()).mapNotNull { decode(a.getString(it)) }
        } catch (_: Exception) { emptyList() }
        private fun putSaved(c: Context, l: List<CustomTheme>) = Prefs.setStr(c, K_SAVED, JSONArray(l.map { it.toCode() }).toString())
        /** Saves [t] to the library; a theme with the same name is replaced. Keeps the newest [MAX_SAVED]. */
        fun addSaved(c: Context, t: CustomTheme) = putSaved(c, (saved(c).filter { it.name != t.name } + t).takeLast(MAX_SAVED))
        /** The saved theme called [name], if any. */
        fun savedNamed(c: Context, name: String): CustomTheme? = saved(c).firstOrNull { it.name == name }
        /** The theme [addSaved] would push out of a full library for a new [name] (null when nothing is lost). */
        fun wouldDrop(c: Context, name: String): CustomTheme? =
            saved(c).let { l -> if (l.none { it.name == name } && l.size >= MAX_SAVED) l.first() else null }
        /** [base] if no saved theme has it, else "base 2", "base 3"... (kept within the name limit). */
        fun uniqueName(c: Context, base: String): String {
            val taken = saved(c).map { it.name }.toSet()
            if (base !in taken) return base
            var n = 2
            while (true) {
                val suffix = " $n"
                val cand = clip(base, NAME_MAX - suffix.length).trimEnd() + suffix
                if (cand !in taken) return cand
                n++
            }
        }
        fun deleteSaved(c: Context, t: CustomTheme) { val code = t.toCode(); putSaved(c, saved(c).filter { it.toCode() != code }) }
        fun bump(c: Context) = Prefs.setInt(c, REV, Prefs.int(c, REV, 0) + 1)
        fun skinOf(s: String?) = KeySkin.values().firstOrNull { it.name.equals(s, true) } ?: KeySkin.PAPER
        const val NAME_MAX = 24
        /** Cuts [s] to at most [max] chars without splitting an emoji / surrogate pair in half. */
        private fun clip(s: String, max: Int): String {
            if (s.length <= max) return s
            var end = max
            if (end > 0 && Character.isHighSurrogate(s[end - 1]) && Character.isLowSurrogate(s[end])) end--
            return s.substring(0, end)
        }
        private fun cleanName(s: String?): String =
            clip((s ?: "").filter { !it.isISOControl() }.trim(), NAME_MAX).trim().ifEmpty { "My keyboard" }

        /** Starter look: Paper, day. */
        private val DEFAULT = CustomTheme("My keyboard", KeySkin.PAPER, CustomFont.SERIF, KeyFeel.AUTO, 7, 4, 14, 6, 8, intArrayOf(
            0xFFEFE6D2.toInt(), 0xFFFCF8EC.toInt(), 0xFF2A2622.toInt(), 0xFFE3D8BF.toInt(), 0xFFB3402D.toInt(),
            0xFFEFE5CE.toInt(), 0x442A2622, 0xFF5A4630.toInt(), 0x2E6C8FB8,
        ))

        fun load(c: Context, draft: Boolean = false): CustomTheme {
            fun k(key: String) = if (draft) draftKey(key) else key
            val d = DEFAULT
            val slots = ColorSlot.values()
            val wall = WallShell.of(Prefs.str(c, k(K_WALL), "off"))
            val raw = IntArray(slots.size) { Prefs.int(c, k(slots[it].key), d.colors[it]) }
            return CustomTheme(
                name = cleanName(Prefs.str(c, k(K_NAME), d.name)),
                skin = skinOf(Prefs.str(c, k(K_SKIN), "paper")),
                font = CustomFont.of(Prefs.str(c, k(K_FONT), d.font.id)),
                feel = KeyFeel.of(Prefs.str(c, k(K_FEEL), "auto")),
                keyR = Prefs.int(c, k(K_KEY_R), d.keyR).coerceIn(2, 20), keyGap = Prefs.int(c, k(K_KEY_GAP), d.keyGap).coerceIn(2, 6),
                shellR = Prefs.int(c, k(K_SHELL_R), d.shellR).coerceIn(0, 36), stripR = Prefs.int(c, k(K_STRIP_R), d.stripR).coerceIn(0, 28),
                popupR = Prefs.int(c, k(K_POPUP_R), d.popupR).coerceIn(0, 28),
                colors = Wallpaper.resolve(c, wall, raw),
                wall = wall, baseColors = raw,
            )
        }

        /** A copy of a built-in theme (its palette as the keyboard shows it right now) to start building from. */
        fun fromTheme(c: Context, th: KbTheme): CustomTheme {
            val font = when (th) {
                KbTheme.PAPER -> CustomFont.SERIF; KbTheme.TERMINAL -> CustomFont.MONO; KbTheme.MECHANICAL -> CustomFont.CLEAN
                KbTheme.PIXEL -> CustomFont.MONO; KbTheme.LCD -> CustomFont.CONDENSED; else -> CustomFont.ROUNDED
            }
            val colors = if (th.isGlass) {
                val t = KbTokens(c, th)
                intArrayOf(t.background, t.key, t.keyText, t.special, t.accent, t.pressed,
                    ColorUtils.setAlphaComponent(t.keyText, 0x22), 0xFF000000.toInt(), 0).also { for (i in 0..5) it[i] = opaque(it[i]) }
            } else th.palette(KbMode.night(c)).let { p ->
                intArrayOf(p.bg, p.key, p.keyText, p.special, p.accent, p.pressed, p.line, p.shadow, p.rule)
            }
            // key shape / spacing as the user has them set for that theme right now (like the colours), not the enum defaults
            return CustomTheme("My ${th.label}", th.skin, font, KeyFeel.AUTO, Prefs.keyRadius(c, th).coerceIn(2, 20), Prefs.keyGap(c, th).coerceIn(2, 6),
                th.shellRadiusDp, th.stripRadiusDp, th.popupRadiusDp, colors)
        }

        /** The first theme code found in [text] (a shared message holds a name line and the code). */
        fun extract(text: String): String? = Regex("GKT1-[A-Za-z0-9_-]{16,4000}").find(text)?.value

        /** Reads a code; null when it is not a valid theme. Every value is whitelisted or clamped, nothing is executed. */
        fun decode(code: String): CustomTheme? {
            try {
                val body = code.trim().removePrefix(PREFIX)
                if (body.length !in 16..4000) return null
                val raw = Base64.decode(body, Base64.URL_SAFE)
                val out = ByteArrayOutputStream()
                InflaterInputStream(ByteArrayInputStream(raw)).use { ins ->
                    val buf = ByteArray(1024); var total = 0
                    while (true) {
                        val n = ins.read(buf); if (n < 0) break
                        total += n; if (total > 8192) return null
                        out.write(buf, 0, n)
                    }
                }
                val o = JSONObject(out.toString("UTF-8"))
                if (o.optInt("v") != 1) return null
                val g = o.getJSONArray("g"); val c = o.getJSONArray("c")
                if (g.length() != 5 || c.length() != ColorSlot.values().size) return null
                val colors = IntArray(c.length())
                for (i in colors.indices) {
                    val h = c.getString(i)
                    if (h.length != 8) return null
                    colors[i] = java.lang.Long.parseLong(h, 16).toInt()
                }
                return CustomTheme(
                    cleanName(o.optString("n")), skinOf(o.optString("s")), CustomFont.of(o.optString("f")), KeyFeel.of(o.optString("m")),
                    g.getInt(0).coerceIn(2, 20), g.getInt(1).coerceIn(2, 6), g.getInt(2).coerceIn(0, 36),
                    g.getInt(3).coerceIn(0, 28), g.getInt(4).coerceIn(0, 28), colors, WallShell.of(o.optString("w")),
                )
            } catch (_: Exception) { return null }
        }
    }
}
