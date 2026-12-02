package dev.pillboard.keyboard

import android.content.Context
import java.util.Calendar

/**
 * The person's Glimkey username, chosen in the first-run setup (see [SetupScreen]).
 * It lives on this device only. What it does: the Home header greets you by name, the weekly recap is "yourname's week",
 * and it is saved as the snippet ;usn, so typing ;usn and a space drops it into any text (Snippets, under Extras).
 */
internal object Profile {
    const val NAME = "usn"
    private const val DONE = "setup_done"
    const val SNIPPET = ";usn"
    const val MIN = 3
    const val MAX = 16

    enum class Check { EMPTY, BAD_START, SHORT, OK }

    fun name(c: Context) = Prefs.str(c, NAME, "")
    fun setName(c: Context, n: String) { Prefs.setStr(c, NAME, n); syncSnippet(c) }
    fun setupDone(c: Context) = Prefs.bool(c, DONE, false)
    fun markDone(c: Context) { Prefs.setBool(c, DONE, true); Wrapped.firstAt(c) }      // also starts the one-week clock of Typing Wrapped
    /** Show the setup again on the next start (Advanced > Run setup again). */
    fun reset(c: Context) = Prefs.setBool(c, DONE, false)

    /** Letters, digits, underscore and dot: nothing that could break a snippet or a line. */
    fun allowed(ch: Char) = ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '_' || ch == '.'

    fun check(n: String): Check = when {
        n.isEmpty() -> Check.EMPTY
        !(n[0] in 'a'..'z' || n[0] in 'A'..'Z') -> Check.BAD_START
        n.length < MIN -> Check.SHORT
        else -> Check.OK
    }

    /** Keeps the ;usn snippet equal to the username. It only fires while Snippets is switched on. */
    fun syncSnippet(c: Context) {
        val n = name(c)
        if (n.isNotEmpty()) Snippets.put(c, SNIPPET, n)
    }

    /** "Good evening, name", by the clock. */
    fun greeting(c: Context): String {
        val n = name(c)
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val hi = when { h < 5 -> "Still up"; h < 12 -> "Good morning"; h < 17 -> "Good afternoon"; h < 21 -> "Good evening"; else -> "Good night" }
        return if (n.isEmpty()) hi else "$hi, $n"
    }
}
