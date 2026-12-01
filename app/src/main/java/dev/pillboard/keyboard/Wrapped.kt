package dev.pillboard.keyboard

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Weekly recap (Settings > Extras): this week against last week, plus achievements. Built from the typing counts only, on this device. */
internal object Wrapped {
    class Ach(val id: String, val title: String, val goal: String, val target: Int, val value: (Context) -> Int)
    class AchState(val ach: Ach, val value: Int, val unlocked: Boolean, val isNew: Boolean)

    private const val STORE = "ach"

    val list = listOf(
        Ach("k1", "Warm-up", "Type 1,000 keys", 1000) { Prefs.int(it, "st_keys", 0) },
        Ach("k2", "Getting going", "Type 10,000 keys", 10000) { Prefs.int(it, "st_keys", 0) },
        Ach("k3", "Key master", "Type 100,000 keys", 100000) { Prefs.int(it, "st_keys", 0) },
        Ach("w1", "Wordsmith", "Write 1,000 words", 1000) { Prefs.int(it, "st_words", 0) },
        Ach("w2", "Novelist", "Write 10,000 words", 10000) { Prefs.int(it, "st_words", 0) },
        Ach("s1", "Quick fingers", "Hit 40 WPM in a burst", 40) { Prefs.int(it, "st_best", 0) },
        Ach("s2", "Speed demon", "Hit 70 WPM in a burst", 70) { Prefs.int(it, "st_best", 0) },
        Ach("d1", "On a roll", "Type 3 days in a row", 3) { TypingStats.streak(it) },
        Ach("d2", "Week warrior", "Type 7 days in a row", 7) { TypingStats.streak(it) },
        Ach("n1", "Night owl", "Type 500 keys between midnight and 5 AM", 500) { TypingStats.hoursKeys(it, 0, 5) },
        Ach("e1", "Early bird", "Type 500 keys between 5 and 8 AM", 500) { TypingStats.hoursKeys(it, 5, 8) },
        Ach("c1", "Clean typer", "Keep 95% of your keys over 2,000 keys", 95) {
            val k = Prefs.int(it, "st_keys", 0)
            if (k < 2000) 0 else (100f * (1f - Prefs.int(it, "st_del", 0).toFloat() / k)).toInt()
        },
    )

    /** Every achievement with its progress. Unlocks are remembered, so one counts as new only the first time it is seen. */
    fun achievements(c: Context): List<AchState> {
        TypingStats.flush(c)
        val seen = Prefs.str(c, STORE, "").split(",").filter { it.isNotEmpty() }.toSet()
        val out = list.map { a -> val v = a.value(c); val u = v >= a.target; AchState(a, v, u, u && a.id !in seen) }
        Prefs.setStr(c, STORE, (seen + out.filter { it.unlocked }.map { it.ach.id }).joinToString(","))
        return out
    }

    fun n(v: Int): String = String.format(Locale.US, "%,d", v)

    /** "▲ 12% vs last week", or empty when there is nothing to compare. */
    fun delta(cur: Int, prev: Int): String {
        if (prev <= 0 || cur <= 0) return ""
        val p = Math.round(100f * (cur - prev) / prev)
        return when { p > 0 -> "▲ $p% vs last week"; p < 0 -> "▼ ${-p}% vs last week"; else -> "Same as last week" }
    }

    fun range(w: TypingStats.Week): String {
        val f = SimpleDateFormat("d MMM", Locale.getDefault())
        val end = Calendar.getInstance().apply { time = w.start; add(Calendar.DAY_OF_YEAR, 6) }.time
        return f.format(w.start) + " – " + f.format(end)
    }

    fun busiestDay(w: TypingStats.Week): String? {
        val i = w.days.indices.maxByOrNull { w.days[it] } ?: return null
        if (w.days[i] == 0) return null
        val cal = Calendar.getInstance().apply { time = w.start; add(Calendar.DAY_OF_YEAR, i) }
        return SimpleDateFormat("EEEE", Locale.getDefault()).format(cal.time)
    }

    fun busiestHour(w: TypingStats.Week): String? {
        val i = w.hours.indices.maxByOrNull { w.hours[it] } ?: return null
        if (w.hours[i] == 0) return null
        val h = if (i % 12 == 0) 12 else i % 12
        return "$h ${if (i < 12) "AM" else "PM"}"
    }

    fun topLetters(w: TypingStats.Week): String =
        w.letters.withIndex().filter { it.value > 0 }.sortedByDescending { it.value }.take(5).joinToString("  ") { "${'a' + it.index} ${it.value}" }

    /** Plain text for the Share button. */
    fun shareText(c: Context): String {
        val w = TypingStats.week(c, 0)
        val sb = StringBuilder("My week on Glimkey\n")
        sb.append(n(w.keys)).append(" keys · ").append(n(w.words)).append(" words")
        if (w.wpm > 0) sb.append(" · ").append(w.wpm).append(" WPM")
        sb.append(" · ").append(String.format(Locale.US, "%.0f", w.accuracy)).append("% kept\n")
        val st = TypingStats.streak(c); if (st >= 2) sb.append(st).append("-day streak\n")
        val done = achievements(c).count { it.unlocked }; if (done > 0) sb.append(done).append(" of ").append(list.size).append(" achievements\n")
        return sb.append("https://github.com/mchaworks/Glimkey").toString()
    }
}
