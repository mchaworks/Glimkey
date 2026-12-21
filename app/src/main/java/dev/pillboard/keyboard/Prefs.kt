package dev.pillboard.keyboard

import android.content.Context
import android.graphics.Color

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("pillboard", Context.MODE_PRIVATE)
    fun bool(c: Context, k: String, d: Boolean) = sp(c).getBoolean(k, d)
    fun setBool(c: Context, k: String, v: Boolean) = sp(c).edit().putBoolean(k, v).apply()
    fun str(c: Context, k: String, d: String) = sp(c).getString(k, d) ?: d
    fun setStr(c: Context, k: String, v: String) = sp(c).edit().putString(k, v).apply()
    fun int(c: Context, k: String, d: Int) = sp(c).getInt(k, d)
    fun setInt(c: Context, k: String, v: Int) = sp(c).edit().putInt(k, v).apply()
    /** Settings > Layout > Layout style: "ios" (default) or "gboard". */
    fun gboard(c: Context) = str(c, "layout_style", "ios") == "gboard"
    fun has(c: Context, k: String) = sp(c).contains(k)
    /** Key corner radius / spacing (dp) of [th]; every theme remembers its own, Liquid Glass keeps the original keys. */
    fun keyRadius(c: Context, th: KbTheme = KbTheme.current(c)) = int(c, th.keyRKey, th.keyRadiusDp)
    fun keyGap(c: Context, th: KbTheme = KbTheme.current(c)) = int(c, th.keyGapKey, th.keyGapDp)
    /** Material You (wallpaper) colours are opt-in: the default look is the monochrome accent, see [MONO]. */
    fun dynamic(c: Context) = bool(c, "dynamic", false) && android.os.Build.VERSION.SDK_INT >= 31
    /** Index into [PRESETS], or [CUSTOM] (hue slider). Old builds stored "custom" as 6, before the list grew. */
    fun preset(c: Context): Int {
        val v = int(c, "preset", MONO)
        return when {
            v == CUSTOM -> CUSTOM
            v == 6 && !bool(c, "accent_v2", false) -> CUSTOM
            v in PRESETS.indices -> v
            else -> MONO
        }
    }
    fun setPreset(c: Context, i: Int) { setBool(c, "accent_v2", true); setInt(c, "preset", i) }
    const val CUSTOM = 100
    /** Index of the monochrome preset (the default accent). Appended last so saved choices keep their index. */
    const val MONO = 18
    /** True while the accent is the neutral grey preset: shell, keys and Settings then stay free of any colour cast. */
    fun isMono(c: Context) = !dynamic(c) && preset(c) == MONO
    /** How the secondary and tertiary tones are derived from the accent: Tonal / Vivid / Muted / Bold. */
    fun accentStyle(c: Context) = AccentStyle.of(str(c, "accent_style", "tonal"))
    fun hue(c: Context) = int(c, "hue", 260).coerceIn(0, 359)
    fun customColor(c: Context): Int = Color.HSVToColor(floatArrayOf(hue(c).toFloat(), 0.55f, 0.85f))
    fun seedColor(c: Context): Int = preset(c).let { if (it == CUSTOM) customColor(c) else PRESETS[it].second }

    /** name to seed color; used when Material You colors is off */
    val PRESETS = listOf(
        "Lavender" to 0xFF6750A4.toInt(),
        "Mint" to 0xFF2E7D6B.toInt(),
        "Sunset" to 0xFFE8743B.toInt(),
        "Midnight" to 0xFF5C6BC0.toInt(),
        "Rose" to 0xFFD81B60.toInt(),
        "Ocean" to 0xFF0288D1.toInt(),
        // appended: the first six keep their index so saved choices survive
        "Sky" to 0xFF29B6F6.toInt(),
        "Teal" to 0xFF00897B.toInt(),
        "Forest" to 0xFF388E3C.toInt(),
        "Lime" to 0xFF7CB342.toInt(),
        "Amber" to 0xFFF9A825.toInt(),
        "Coral" to 0xFFF4511E.toInt(),
        "Raspberry" to 0xFFAD1457.toInt(),
        "Orchid" to 0xFF9C27B0.toInt(),
        "Peach" to 0xFFFF8A65.toInt(),
        "Cocoa" to 0xFF8D6E63.toInt(),
        "Slate" to 0xFF607D8B.toInt(),
        "Graphite" to 0xFF757575.toInt(),
        "Monochrome" to 0xFF808080.toInt(),   // pure grey (no saturation), index [MONO]
    )
    fun clear(c: Context) = sp(c).edit().clear().apply()
    /** Back to default: drop the stored values of [keys] (Settings > any page > Reset this page). */
    fun remove(c: Context, keys: Collection<String>) { val e = sp(c).edit(); keys.forEach { e.remove(it) }; e.apply() }

    /** Typing-stat counters: all-time and daily ("st_") and weekly ("stw_"). Never part of a backup. */
    private fun isStatKey(k: String) = k.startsWith("st_") || k.startsWith("stw_")
    /** The theme builder's unsaved working draft ("cd_"): scratch space, never part of a backup. */
    private fun isDraftKey(k: String) = k.startsWith("cd_")
    /** Every stored key (used to prune old stat counters). */
    fun keys(c: Context): Set<String> = sp(c).all.keys.toSet()

    /** Settings backup: every preference except the typing-stat counters, as JSON with the value type kept ("t"). */
    fun exportJson(c: Context): String {
        val out = org.json.JSONObject()
        for ((k, v) in sp(c).all) {
            if (isStatKey(k) || isDraftKey(k) || k == AiConfig.KEY) continue      // the AI key stays on this phone: a backup file is easy to share
            val (t, value) = when (v) {
                is Boolean -> "b" to v
                is Int -> "i" to v
                is Long -> "l" to v
                is Float -> "f" to v.toDouble()
                is String -> "s" to v
                else -> continue
            }
            out.put(k, org.json.JSONObject().put("t", t).put("v", value))
        }
        return out.toString()
    }

    /** Restores [exportJson]; returns how many settings were applied, or -1 when the text is not a Glimkey backup. */
    fun importJson(c: Context, json: String): Int = try {
        val o = org.json.JSONObject(json)
        val e = sp(c).edit()
        var n = 0
        for (k in o.keys()) {
            if (isStatKey(k) || isDraftKey(k) || k == AiConfig.KEY) continue      // old backups may still hold weekly counters: never restore them
            if (k == CustomTheme.REV) continue      // a counter of this install: a backed-up value could equal the one the keyboard already built
            val item = o.optJSONObject(k) ?: continue
            when (item.optString("t")) {
                "b" -> e.putBoolean(k, item.getBoolean("v"))
                "i" -> e.putInt(k, item.getInt("v"))
                "l" -> e.putLong(k, item.getLong("v"))
                "f" -> e.putFloat(k, item.getDouble("v").toFloat())
                "s" -> e.putString(k, item.getString("v"))
                else -> continue
            }
            n++
        }
        if (n == 0) -1 else { e.apply(); CustomTheme.bump(c); n }      // bump: the restored custom theme must make the keyboard rebuild
    } catch (_: Exception) { -1 }
}

/** Key haptics: see [Haptics] (style, strength, release tick); the in-app toggle is honoured there. */
fun android.view.View.keyHaptic(kind: Int = android.view.HapticFeedbackConstants.KEYBOARD_TAP) = Haptics.play(context, kind, this)
