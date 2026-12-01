package dev.pillboard.keyboard

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Text shortcuts (Settings > Extras > Snippets): type a shortcut such as ;mail and a space, and it becomes the saved text.
 * Stored on this device only. A shortcut always starts with a symbol, so ordinary words are never replaced.
 */
internal object Snippets {
    const val PREF = "snippets_on"
    private const val STORE = "snippets"

    class Snippet(val key: String, val text: String)

    fun enabled(c: Context) = Prefs.bool(c, PREF, false)

    /** ";mail" stays, "mail" becomes ";mail". No spaces. */
    fun normalize(raw: String): String {
        val k = raw.trim().replace(Regex("\\s+"), "")
        if (k.isEmpty()) return ""
        return if (k[0].isLetterOrDigit()) ";$k" else k
    }

    fun all(c: Context): List<Snippet> = try {
        val a = JSONArray(Prefs.str(c, STORE, "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> Snippet(o.getString("k"), o.getString("v")) } }
    } catch (_: Exception) { emptyList() }

    private fun save(c: Context, l: List<Snippet>) {
        val a = JSONArray(); l.forEach { a.put(JSONObject().put("k", it.key).put("v", it.text)) }
        Prefs.setStr(c, STORE, a.toString())
    }

    /** Adds or replaces. Returns false when the shortcut or the text is empty. */
    fun put(c: Context, rawKey: String, text: String, replacing: String? = null): Boolean {
        val k = normalize(rawKey)
        if (k.length < 2 || text.isEmpty()) return false
        val l = all(c).filter { !it.key.equals(k, true) && it.key != replacing }.toMutableList()
        l.add(Snippet(k, text)); l.sortBy { it.key.lowercase() }
        save(c, l); return true
    }

    fun remove(c: Context, key: String) = save(c, all(c).filter { it.key != key })

    fun find(c: Context, token: String): Snippet? = all(c).firstOrNull { it.key.equals(token, true) }
}
