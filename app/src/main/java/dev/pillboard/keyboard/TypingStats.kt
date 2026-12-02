package dev.pillboard.keyboard

import android.content.Context
import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Typing statistics (Settings > Typing > Typing stats): counts only, never the text itself. Stays on this device, and
 * the service feeds it only where learning is allowed (so never in password fields). Written to Prefs in small batches.
 */
internal object TypingStats {
    const val PREF = "stats"
    private const val IDLE_MS = 2500L       // a longer pause ends a typing burst
    private const val MIN_BURST = 15        // shorter bursts say nothing about speed

    private var pendingKeys = 0
    private val pendingLetters = IntArray(26)
    private var burstStart = 0L
    private var burstLast = 0L
    private var burstChars = 0
    private var pendingMs = 0L
    private var pendingBest = 0
    private var pendingDels = 0
    private var pendingWords = 0
    private val pendingHours = IntArray(24)
    private val clock = Calendar.getInstance()

    fun enabled(c: Context) = Prefs.bool(c, PREF, true)

    private fun dayKey(offset: Int = 0): String {
        val cal = Calendar.getInstance(); cal.add(Calendar.DAY_OF_YEAR, -offset)
        return "st_d_" + SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(cal.timeInMillis))
    }

    private fun endBurst() {
        if (burstChars >= 2) {
            val dur = (burstLast - burstStart).coerceAtLeast(0L)
            pendingMs += dur
            if (burstChars >= MIN_BURST && dur > 0) {
                val wpm = ((burstChars / 5f) / (dur / 60000f)).toInt()
                if (wpm > pendingBest) pendingBest = wpm.coerceAtMost(400)
            }
        }
        burstChars = 0
    }

    fun key(c: Context, s: String) {
        if (!enabled(c)) return
        val now = SystemClock.uptimeMillis()
        if (burstChars == 0 || now - burstLast > IDLE_MS) { endBurst(); burstStart = now }
        burstLast = now; burstChars++
        pendingKeys++
        clock.timeZone = java.util.TimeZone.getDefault(); clock.timeInMillis = System.currentTimeMillis(); pendingHours[clock.get(Calendar.HOUR_OF_DAY)]++
        if (s.length == 1) { val l = s[0].lowercaseChar(); if (l in 'a'..'z') pendingLetters[l - 'a']++ }
        if (pendingKeys >= 40) flush(c)
    }

    fun delete(c: Context) { if (enabled(c)) { pendingDels++; burstLast = SystemClock.uptimeMillis() } }
    fun word(c: Context) { if (enabled(c)) pendingWords++ }

    private var prunedOn = ""

    /** Once a day: drops daily counters older than the 400 days the streak looks at and weekly ones older than the 60 weeks Reset covers. */
    private fun prune(c: Context) {
        val today = dayKey(); if (prunedOn == today) return
        prunedOn = today
        val dayCut = dayKey(400).removePrefix("st_d_"); val weekCut = weekStart(60)
        val old = Prefs.keys(c).filter { k ->
            (k.startsWith("st_d_") && k.length == 13 && k.substring(5) < dayCut) ||
                (k.startsWith("stw_") && k.length > 12 && k.substring(4, 12) < weekCut)
        }
        if (old.isNotEmpty()) Prefs.remove(c, old)
    }

    fun flush(c: Context) {
        endBurst()
        if (pendingKeys == 0 && pendingDels == 0 && pendingWords == 0 && pendingMs == 0L) return
        Prefs.setInt(c, "st_keys", Prefs.int(c, "st_keys", 0) + pendingKeys)
        Prefs.setInt(c, "st_del", Prefs.int(c, "st_del", 0) + pendingDels)
        Prefs.setInt(c, "st_words", Prefs.int(c, "st_words", 0) + pendingWords)
        Prefs.setInt(c, "st_sec", Prefs.int(c, "st_sec", 0) + (pendingMs / 1000L).toInt())
        if (pendingBest > Prefs.int(c, "st_best", 0)) Prefs.setInt(c, "st_best", pendingBest)
        val dk = dayKey(); Prefs.setInt(c, dk, Prefs.int(c, dk, 0) + pendingKeys)
        val l = letters(c); for (i in 0 until 26) l[i] += pendingLetters[i]
        Prefs.setStr(c, "st_letters", l.joinToString(","))
        // the same counts per week (Monday to Sunday) and per hour of the day, for the weekly recap
        val wk = "stw_" + weekStart(0)
        Prefs.setInt(c, wk + "_keys", Prefs.int(c, wk + "_keys", 0) + pendingKeys)
        Prefs.setInt(c, wk + "_del", Prefs.int(c, wk + "_del", 0) + pendingDels)
        Prefs.setInt(c, wk + "_words", Prefs.int(c, wk + "_words", 0) + pendingWords)
        Prefs.setInt(c, wk + "_sec", Prefs.int(c, wk + "_sec", 0) + (pendingMs / 1000L).toInt())
        if (pendingBest > Prefs.int(c, wk + "_best", 0)) Prefs.setInt(c, wk + "_best", pendingBest)
        val wl = csv(c, wk + "_l", 26); for (i in 0 until 26) wl[i] += pendingLetters[i]
        Prefs.setStr(c, wk + "_l", wl.joinToString(","))
        val wh = csv(c, wk + "_h", 24); val ah = csv(c, "st_hours", 24)
        for (i in 0 until 24) { wh[i] += pendingHours[i]; ah[i] += pendingHours[i] }
        Prefs.setStr(c, wk + "_h", wh.joinToString(",")); Prefs.setStr(c, "st_hours", ah.joinToString(","))
        pendingKeys = 0; pendingDels = 0; pendingWords = 0; pendingMs = 0L; pendingBest = 0
        pendingLetters.fill(0); pendingHours.fill(0)
        prune(c)
    }

    private fun csv(c: Context, k: String, n: Int): IntArray {
        val a = IntArray(n)
        Prefs.str(c, k, "").split(",").forEachIndexed { i, s -> if (i < n) a[i] = s.toIntOrNull() ?: 0 }
        return a
    }

    /** yyyyMMdd of the Monday that starts the week [back] weeks ago (0 = this week). */
    private fun weekStart(back: Int): String {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -7 * back)
        cal.add(Calendar.DAY_OF_YEAR, -((cal.get(Calendar.DAY_OF_WEEK) + 5) % 7))
        return SimpleDateFormat("yyyyMMdd", Locale.US).format(cal.time)
    }

    /** One week of counts. [days] is keys per day, Monday first. */
    class Week(val start: Date, val keys: Int, val words: Int, val dels: Int, val sec: Int, val best: Int,
               val letters: IntArray, val hours: IntArray, val days: IntArray) {
        val wpm get() = if (sec >= 20) ((keys / 5f) / (sec / 60f)).toInt() else 0
        val accuracy get() = if (keys == 0) 0f else (100f * (1f - dels.toFloat() / keys)).coerceIn(0f, 100f)
    }

    fun week(c: Context, back: Int): Week {
        flush(c)
        val st = weekStart(back); val wk = "stw_$st"
        val fmt = SimpleDateFormat("yyyyMMdd", Locale.US)
        val start = fmt.parse(st) ?: Date()
        val days = IntArray(7) { i ->
            val cal = Calendar.getInstance(); cal.time = start; cal.add(Calendar.DAY_OF_YEAR, i)
            Prefs.int(c, "st_d_" + fmt.format(cal.time), 0)
        }
        return Week(start, Prefs.int(c, wk + "_keys", 0), Prefs.int(c, wk + "_words", 0), Prefs.int(c, wk + "_del", 0),
            Prefs.int(c, wk + "_sec", 0), Prefs.int(c, wk + "_best", 0), csv(c, wk + "_l", 26), csv(c, wk + "_h", 24), days)
    }

    /** Keys typed in the hours [from, to) over all time (night owl / early bird). */
    fun hoursKeys(c: Context, from: Int, to: Int): Int { val h = csv(c, "st_hours", 24); var n = 0; for (i in from until to) n += h[i]; return n }

    /** Days in a row with typing, counted back from today (today may still be empty). */
    fun streak(c: Context): Int {
        var n = 0
        for (i in 0 until 400) {
            if (Prefs.int(c, dayKey(i), 0) > 0) n++ else if (i > 0) break
        }
        return n
    }

    private fun letters(c: Context): IntArray {
        val a = IntArray(26)
        Prefs.str(c, "st_letters", "").split(",").forEachIndexed { i, s -> if (i < 26) a[i] = s.toIntOrNull() ?: 0 }
        return a
    }

    fun reset(c: Context) {
        pendingKeys = 0; pendingDels = 0; pendingWords = 0; pendingMs = 0L; pendingBest = 0; pendingLetters.fill(0); burstChars = 0
        for (k in listOf("st_keys", "st_del", "st_words", "st_sec", "st_best")) Prefs.setInt(c, k, 0)
        Prefs.setStr(c, "st_letters", "")
        for (i in 0 until 400) Prefs.setInt(c, dayKey(i), 0)
        pendingHours.fill(0); Prefs.setStr(c, "st_hours", ""); Prefs.setStr(c, "ach", "")
        for (b in 0 until 60) { val wk = "stw_" + weekStart(b); Prefs.remove(c, listOf("_keys", "_del", "_words", "_sec", "_best", "_l", "_h").map { wk + it }) }
    }

    /** Plain-text report for the Settings dialog. */
    fun report(c: Context): String {
        flush(c)
        val keys = Prefs.int(c, "st_keys", 0)
        if (keys == 0) return "Nothing yet. Type for a bit and come back.\n\nOnly counts are kept, never what you type, and nothing is counted in password fields."
        val dels = Prefs.int(c, "st_del", 0)
        val words = Prefs.int(c, "st_words", 0)
        val sec = Prefs.int(c, "st_sec", 0)
        val avg = if (sec >= 20) ((keys / 5f) / (sec / 60f)).toInt() else 0
        val acc = (100f * (1f - dels.toFloat() / keys.coerceAtLeast(1))).coerceIn(0f, 100f)
        val today = Prefs.int(c, dayKey(0), 0)
        var week = 0; for (i in 0 until 7) week += Prefs.int(c, dayKey(i), 0)
        val top = letters(c).withIndex().filter { it.value > 0 }.sortedByDescending { it.value }.take(5)
            .joinToString("  ") { "${'a' + it.index} ${it.value}" }
        val sb = StringBuilder()
        sb.append("Today: ").append(today).append(" keys\n")
        sb.append("Last 7 days: ").append(week).append(" keys\n")
        sb.append("All time: ").append(keys).append(" keys, ").append(words).append(" words\n\n")
        if (avg > 0) sb.append("Average speed: ").append(avg).append(" WPM\n")
        val best = Prefs.int(c, "st_best", 0)
        if (best > 0) sb.append("Best burst: ").append(best).append(" WPM\n")
        sb.append("Backspaces: ").append(dels).append("  (").append(String.format(Locale.US, "%.1f", acc)).append("% kept)\n")
        if (top.isNotEmpty()) sb.append("\nTop letters: ").append(top)
        return sb.toString()
    }
}
