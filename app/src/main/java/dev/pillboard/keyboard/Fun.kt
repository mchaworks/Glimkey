package dev.pillboard.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Handler
import android.os.SystemClock
import android.view.View
import androidx.core.graphics.ColorUtils
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Fun mode: a strip button (Settings > Extras > Fun mode) that switches a little game on. While it is on, every key you
 * type adds one to a streak and the space bar shows your speed and the streak live. When you stop typing, the space bar
 * pops: a ring runs out of its edge, streaks and sparks fly off it, a badge with your wpm and streak rises over it, and a
 * short bright sound plays. The bar itself stays whole. Only counts are kept, never what you typed.
 *
 * Game feel on top of that: streak levels (the bar glows from 25 keys, shakes lightly from 50, catches fire at 100, each
 * with a higher note), a rank on the badge, a live gap to your best wpm, a blink when the pause is about to end the run
 * (and a "saved" burst when you carry on), and optional key notes (one pentatonic step per key).
 */
internal object FunMode {
    /** Extras: adds the strip button. */
    const val PREF = "fun"
    /** The strip button's own switch: the game runs only while this is on. */
    const val ON = "fun_on"
    const val SOUND = "fun_sound"
    const val LIVE = "fun_live"
    const val IDLE = "fun_idle"
    const val COLOR = "fun_color"
    /** Streak levels: glow, shake and fire on the space bar, and a higher note for each level. */
    const val LEVELS = "fun_levels"
    /** Combo warning: the space bar blinks when the pause is about to end the run. */
    const val WARN = "fun_warn"
    /** Key notes: every key plays one step of a pentatonic scale. Off by default: it can clash with a sound pack. */
    const val NOTES = "fun_notes"
    /** Best run so far. The "st_" prefix keeps them out of backups, like the other typing stats. */
    const val BEST_WPM = "st_fun_wpm"
    const val BEST_STREAK = "st_fun_streak"

    /** A run shorter than this ends quietly: no pop. */
    const val MIN_STREAK = 8
    /** The space bar starts showing numbers from this many keys on. */
    const val LIVE_FROM = 3
    /** Only runs at least this long can set a record. */
    const val MIN_BEST = 15

    /** Streak levels start at these keys: 25 glows, 50 shakes lightly, 100 is on fire. */
    private val LEVEL_AT = intArrayOf(25, 50, 100)
    /** Speed of the milestone note for each level: it climbs with the level. */
    val LEVEL_RATE = floatArrayOf(1.26f, 1.5f, 1.89f)

    val KEYS = listOf(PREF, ON, SOUND, LIVE, IDLE, COLOR, LEVELS, WARN, NOTES)

    /** 0 below 25 keys, then 1, 2 or 3. */
    fun levelOf(keys: Int): Int = if (keys >= LEVEL_AT[2]) 3 else if (keys >= LEVEL_AT[1]) 2 else if (keys >= LEVEL_AT[0]) 1 else 0

    private const val ROW1 = "qwertyuiop"
    private const val ROW2 = "asdfghjkl"
    private const val ROW3 = "zxcvbnm"

    /**
     * Which of the ten steps of the note ladder a key plays: left to right across the keyboard (each row a step further
     * along, like the keys' own stagger), space the lowest, any other character by its code. No allocation: it runs on the key path.
     */
    fun noteStep(s: String): Int {
        val ch = s.firstOrNull() ?: return 0
        if (ch == ' ') return 0
        val l = ch.lowercaseChar()
        var i = ROW1.indexOf(l)
        if (i >= 0) return i
        i = ROW2.indexOf(l)
        if (i >= 0) return i + 1
        i = ROW3.indexOf(l)
        if (i >= 0) return i + 2
        return ch.code % 10
    }

    fun enabled(c: Context) = Prefs.bool(c, PREF, false)
    fun on(c: Context) = enabled(c) && Prefs.bool(c, ON, false)
    fun idleMs(c: Context): Long = Prefs.str(c, IDLE, "1200").toLongOrNull()?.coerceIn(500L, 4000L) ?: 1200L
    fun icon(c: Context) = if (Prefs.bool(c, ON, false)) R.drawable.ic_fun_on else R.drawable.ic_fun
}

/** What a finished run looks like. */
internal class FunResult(val wpm: Int, val streak: Int, val big: Boolean, val best: Boolean, val rank: Int)

/** The rank on the badge: it needs both a long enough streak and enough speed. */
internal object FunRank {
    val NAMES = arrayOf("Warm-up", "Rolling", "Turbo", "Blazing", "Legend")
    private val STREAK = intArrayOf(20, 35, 60, 100)
    private val WPM = intArrayOf(25, 40, 55, 75)

    /** 0 (Warm-up) to 4 (Legend). */
    fun of(wpm: Int, streak: Int): Int {
        var r = 0
        for (i in 0..3) if (streak >= STREAK[i] && wpm >= WPM[i]) r = i + 1
        return r
    }
}

/**
 * One run at a time. [key] is called for every key that counts (letters, digits, punctuation, space; not backspace).
 * It only bumps two numbers: the work happens on a slow tick, never on the key path. The run ends when no key came for
 * the idle time; [onLive] gets the text for the space bar (null = put "space" back) and whether you are ahead of your
 * best wpm, and [onPop] gets the result.
 *
 * The game feel rides on the same two numbers: [onLevel] when the streak reaches a new level, [onMood] when the level or
 * the "pause is about to end the run" state changes (level 0 and no danger = back to normal), [onSaved] when you carry
 * on typing while it was blinking. These only fire when something changes, never per key.
 */
internal class FunSession(
    private val c: Context,
    private val handler: Handler,
    private val onLive: (String?, Boolean) -> Unit,
    private val onPop: (FunResult) -> Unit,
    private val onLevel: (Int) -> Unit = {},
    private val onMood: (Int, Boolean) -> Unit = { _, _ -> },
    private val onSaved: () -> Unit = {},
) {
    private var keys = 0
    private var startAt = 0L
    private var lastAt = 0L
    private var ticking = false
    private val tick = Runnable { step() }

    // read once at the start of a run, so a key only touches plain fields
    private var record = 0           // best wpm when the run began (0 = none yet)
    private var levelsOn = true
    private var warnOn = true
    private var level = 0
    private var danger = false
    private var ahead = false

    val active: Boolean get() = keys > 0

    fun key() {
        val now = SystemClock.uptimeMillis()
        if (keys == 0) {
            startAt = now
            record = Prefs.int(c, FunMode.BEST_WPM, 0)
            levelsOn = Prefs.bool(c, FunMode.LEVELS, true)
            warnOn = Prefs.bool(c, FunMode.WARN, true)
            level = 0; danger = false; ahead = false
        }
        keys++; lastAt = now
        if (danger) { danger = false; onMood(level, false); onSaved() }
        val lv = if (levelsOn) FunMode.levelOf(keys) else 0
        if (lv != level) {
            // a new level: one brighter, higher note than the ten-key ones, and the bar changes
            level = lv
            FunSound.play(c, FunSound.Cue.MILESTONE, FunMode.LEVEL_RATE[lv - 1], 1.9f)
            onLevel(lv); onMood(lv, false)
        } else if (keys % 10 == 0) {
            // every tenth key of a streak: one bright note, a little higher each time
            FunSound.play(c, FunSound.Cue.MILESTONE, (1f + (keys / 10 - 1) * 0.06f).coerceAtMost(1.5f))
        }
        if (!ticking) { ticking = true; handler.postDelayed(tick, TICK_MS) }
    }

    /** Words per minute, five keys a word. The first seconds count as at least 2.5 s so the first keys do not spike. */
    private fun wpm(now: Long, final: Boolean): Int {
        val end = if (final) lastAt else min(now, lastAt + 700L)
        val ms = max(end - startAt, if (final) 1200L else 2500L).toDouble()
        return (keys / 5.0 / (ms / 60000.0)).roundToInt().coerceIn(0, 300)
    }

    private fun step() {
        if (keys == 0) { ticking = false; return }
        val now = SystemClock.uptimeMillis()
        val gap = now - lastAt
        val idle = FunMode.idleMs(c)
        if (gap >= idle) { ticking = false; finish(); return }
        // the pause is getting long: blink, until a key saves the run or it pops
        val warn = warnOn && keys >= FunMode.MIN_STREAK && gap >= max(450L, idle * 55L / 100L)
        if (warn != danger) { danger = warn; onMood(level, warn) }
        if (keys >= FunMode.LIVE_FROM && Prefs.bool(c, FunMode.LIVE, true)) {
            val w = wpm(now, false)
            // the gap to your best: +6 when you are past it, a minus when behind. A little hysteresis so the colour does not flicker
            ahead = record > 0 && (if (ahead) w >= record else w > record)
            val tail = if (record > 0) " \u00B7 " + (if (w >= record) "+" + (w - record) else "\u2212" + (record - w)) else ""
            onLive("$w wpm \u00B7 \u00D7$keys$tail", ahead)
        }
        handler.postDelayed(tick, TICK_MS)
    }

    private fun finish() {
        val k = keys
        val w = wpm(0L, true)
        keys = 0; level = 0; danger = false; ahead = false
        onLive(null, false)
        onMood(0, false)
        if (k < FunMode.MIN_STREAK) return
        var best = false
        if (k >= FunMode.MIN_BEST) {
            val pw = Prefs.int(c, FunMode.BEST_WPM, 0); val ps = Prefs.int(c, FunMode.BEST_STREAK, 0)
            best = (pw > 0 || ps > 0) && (w > pw || k > ps)
            if (w > pw) Prefs.setInt(c, FunMode.BEST_WPM, w)
            if (k > ps) Prefs.setInt(c, FunMode.BEST_STREAK, k)
        }
        val big = k >= 40 || (k >= 20 && w >= 70)
        onPop(FunResult(w, k, big, best, FunRank.of(w, k)))
    }

    /** Ends the run without a pop (keyboard hidden, switched off, field changed). */
    fun cancel() {
        handler.removeCallbacks(tick); ticking = false
        if (keys > 0) { keys = 0; level = 0; danger = false; ahead = false; onLive(null, false); onMood(0, false) }
    }

    private companion object { const val TICK_MS = 150L }
}

/** The short sounds of Fun mode (assets/fun, built by tools/gen_fun_sounds.py). They play as system sounds, so silent mode mutes them. */
internal object FunSound {
    enum class Cue(val file: String, val vol: Float) {
        POP("pop", 0.55f), BIG("big", 0.65f), BEST("best", 0.62f), MILESTONE("milestone", 0.30f), ON("on", 0.38f), OFF("off", 0.30f),
        NOTE("note", 0.30f),
    }

    /** The key-note ladder: D major pentatonic from D4 to B5, as playback speeds of the B4 pluck (note.wav). */
    private val NOTE_RATE = FloatArray(10) { i -> 2.0.pow(intArrayOf(-9, -7, -5, -2, 0, 3, 5, 7, 10, 12)[i] / 12.0).toFloat() }

    private var pool: SoundPool? = null
    private val ids = ConcurrentHashMap<Cue, Int>()
    private val ready = ConcurrentHashMap.newKeySet<Int>()
    @Volatile private var wanted: Cue? = null          // asked for before its file had loaded
    @Volatile private var wantedAt = 0L

    /** Load everything ahead of the first sound (call off the main thread). */
    fun warm(c: Context) { ensure(c) }

    @Synchronized
    private fun ensure(c: Context): SoundPool {
        pool?.let { return it }
        val app = c.applicationContext
        val sp = SoundPool.Builder()
            .setMaxStreams(6)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .build()
        sp.setOnLoadCompleteListener { p, id, status ->
            if (status != 0) return@setOnLoadCompleteListener
            ready.add(id)
            val w = wanted
            if (w != null && ids[w] == id && SystemClock.uptimeMillis() - wantedAt < 900L) {
                wanted = null
                p.play(id, w.vol, w.vol, 1, 0, 1f)
            }
        }
        pool = sp
        for (cue in Cue.values()) {
            val id = try { app.assets.openFd("fun/${cue.file}.wav").use { sp.load(it, 1) } } catch (_: Exception) { 0 }
            if (id != 0) ids[cue] = id
        }
        return sp
    }

    /** [gain] scales the cue's own loudness (level notes are a little louder than the ten-key ones). */
    fun play(c: Context, cue: Cue, rate: Float = 1f, gain: Float = 1f) {
        if (!Prefs.bool(c, FunMode.SOUND, true)) return
        val sp = ensure(c)
        val id = ids[cue] ?: return
        if (id !in ready) { wantedAt = SystemClock.uptimeMillis(); wanted = cue; return }
        val v = (cue.vol * gain).coerceAtMost(1f)
        sp.play(id, v, v, 1, 0, rate.coerceIn(0.5f, 2f))
    }

    /**
     * One key's note ([step] 0..9 from [FunMode.noteStep]). Runs on the key path: no pref read, no allocation, and a note
     * that arrives before its file has loaded is simply skipped. The caller checks the switches once per field. Lowest
     * priority, so a pop or a level note is never the one a busy ladder steals the stream from.
     */
    fun note(c: Context, step: Int) {
        val sp = pool ?: return
        val id = ids[Cue.NOTE] ?: return
        if (id !in ready) return
        sp.play(id, Cue.NOTE.vol, Cue.NOTE.vol, 0, 0, NOTE_RATE[step.coerceIn(0, 9)])
    }

    /** One sound from Settings, to hear what the switch does. */
    fun preview(c: Context) = play(c, Cue.POP)

    /** The first steps of the note ladder, from Settings, to hear what Key notes does. */
    fun previewNote(c: Context) {
        play(c, Cue.NOTE, NOTE_RATE[4])
        val h = Handler(android.os.Looper.getMainLooper())
        h.postDelayed({ play(c, Cue.NOTE, NOTE_RATE[6]) }, 110L)
        h.postDelayed({ play(c, Cue.NOTE, NOTE_RATE[8]) }, 220L)
    }

    @Synchronized
    fun release() { wanted = null; pool?.release(); pool = null; ids.clear(); ready.clear() }
}

/**
 * Overlay above the keys that draws the pop: a flash and two or three rings running out of the space bar's own shape,
 * streaks, rings, dots and four-point sparks flying off it (no gravity, strong drag: they burst and stall, which is what
 * keeps them from reading as confetti), and the result badge that rises over the bar. It never takes touches, keeps one
 * pool of particles and only animates while something is alive.
 *
 * It also paints the run while it is going: the level glow (25 keys), the light shake (50) and the embers (100) around the
 * space bar, the blink when the pause is about to end the run, the burst when a level is reached and the "saved" burst
 * when typing carries on after the blink. The shake and the blink move the space bar view itself (translation, alpha) and
 * [stopLive] puts it back.
 */
internal class FunFxView(ctx: Context, private val t: KbTokens) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    private val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); letterSpacing = 0.08f }
    private val rnd = java.util.Random()
    private val a = IntArray(2); private val b = IntArray(2)

    // particles
    private val n = 72
    private val alive = BooleanArray(n); private val kind = IntArray(n)
    private val x = FloatArray(n); private val y = FloatArray(n)
    private val vx = FloatArray(n); private val vy = FloatArray(n); private val sp0 = FloatArray(n)
    private val age = FloatArray(n); private val life = FloatArray(n)
    private val size = FloatArray(n); private val rot = FloatArray(n); private val vr = FloatArray(n)
    private val col = IntArray(n)

    // the bar that popped, in this view's coordinates
    private val bar = RectF()
    private val box = RectF()
    private var barR = 0f
    private var ringT = -1f
    private var rings = 2
    private var big = false

    // the badge
    private var badgeT = -1f
    private var bWpm = 0; private var bStreak = 0; private var bBest = false
    private var bRank = 0; private var bRankTxt = ""; private var rankW = 0f; private var row1W = 0f
    private var bw = 0f; private var bh = 0f
    private var wNumW = 0f; private var wUnitW = 0f; private var sUnitW = 0f
    private var shownWpm = -1; private var shownStreak = -1
    private var wTxt = ""; private var sTxt = ""

    private var running = false
    private var last = 0L

    // the run while it is going
    private val lb = RectF()                    // the space bar's body in this view's coordinates
    private var lbR = 0f
    private var liveSrc: View? = null
    private var lvl = 0
    private var dng = false
    private var calm = false                    // animations off: no shake, a steady outline instead of a blink
    private var liveT = 0f
    private var lvlFlashT = -1f
    private var lvlFlashColor = 0
    private var lvlFlashStrength = 1f
    private var savedT = -1f
    private val lvCol = intArrayOf(0xFFFFC857.toInt(), 0xFFFF8A3D.toInt(), 0xFFFF4D3D.toInt())

    // embers rising off the bar at level 3
    private val em = 18
    private val emAlive = BooleanArray(em)
    private val emX = FloatArray(em); private val emY = FloatArray(em)
    private val emVx = FloatArray(em); private val emVy = FloatArray(em)
    private val emAge = FloatArray(em); private val emLife = FloatArray(em); private val emSize = FloatArray(em)
    private var emAcc = 0f

    private val star = Path().apply {
        moveTo(0f, -1f); lineTo(0.2f, -0.2f); lineTo(1f, 0f); lineTo(0.2f, 0.2f)
        lineTo(0f, 1f); lineTo(-0.2f, 0.2f); lineTo(-1f, 0f); lineTo(-0.2f, -0.2f); close()
    }
    private val mix = longArrayOf(0xFFFFC857, 0xFFFF6B9A, 0xFF5EEAD4, 0xFF7DB8FF)

    init {
        isClickable = false; isFocusable = false; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        tagPaint.textSize = 9.5f * d
    }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(resolveSize(0, w), resolveSize(0, h))

    private fun r(lo: Float, hi: Float) = lo + rnd.nextFloat() * (hi - lo)
    private fun alpha(c: Int, a: Float) = ColorUtils.setAlphaComponent(c, a.toInt().coerceIn(0, 255))

    private fun kick() { if (!running) { running = true; last = System.nanoTime(); postInvalidateOnAnimation() } }

    /** The space bar's body in this view's coordinates, not counting the shake it is in right now. */
    private fun placeBar(src: View, insetX: Int, insetY: Int) {
        src.getLocationInWindow(a); getLocationInWindow(b)
        val ox = (a[0] - b[0]).toFloat() - src.translationX; val oy = (a[1] - b[1]).toFloat() - src.translationY
        lb.set(ox + insetX, oy + insetY, ox + src.width - insetX, oy + src.height - insetY)
        lbR = min(Prefs.keyRadius(context, t.theme) * d, lb.height() / 2f)
    }

    /** The run's state: [level] 0..3 (glow, light shake, fire) and [danger] (the pause is about to end it). 0 and false puts the bar back. */
    fun mood(src: View, insetX: Int, insetY: Int, level: Int, danger: Boolean, still: Boolean) {
        if (level == 0 && !danger) { stopLive(); return }
        if (width == 0) return
        placeBar(src, insetX, insetY)
        liveSrc = src; lvl = level; dng = danger; calm = still
        kick()
    }

    /** Back to a plain bar: the shake and the blink are undone, the embers gone. */
    fun stopLive() {
        liveSrc?.let { it.translationX = 0f; it.translationY = 0f; it.alpha = 1f }
        liveSrc = null; lvl = 0; dng = false
        for (i in 0 until em) emAlive[i] = false
    }

    /** A new level: a flash and a ring in the level's colour and a few sparks. */
    fun levelUp(src: View, insetX: Int, insetY: Int, level: Int) {
        if (width == 0) return
        placeBar(src, insetX, insetY)
        lvlFlashColor = lvCol[(level - 1).coerceIn(0, 2)]
        lvlFlashStrength = 0.7f + 0.3f * level
        lvlFlashT = 0f
        burst(if (level >= 3) 24 else 14, lvlFlashColor, level >= 3)
        kick()
    }

    /** Typing carried on after the blink: a calm mint ring closes on the bar and a small "SAVED" rises. */
    fun saved(src: View, insetX: Int, insetY: Int) {
        if (width == 0) return
        placeBar(src, insetX, insetY)
        savedT = 0f
        burst(10, 0xFF5EEAD4.toInt(), false)
        kick()
    }

    /** A few particles up and out of the bar ([lb]) in [color]. Uses the same pool as the pop. */
    private fun burst(count: Int, color: Int, hot: Boolean) {
        var made = 0
        for (i in 0 until n) {
            if (made >= count) break
            if (alive[i]) continue
            val rad = Math.toRadians(r(-165f, -15f).toDouble()).toFloat()
            val ca = cos(rad); val sa = sin(rad)
            x[i] = lb.centerX() + ca * lb.width() / 2f * r(0.3f, 1f)
            y[i] = lb.centerY() + sa * lb.height() / 2f
            val speed = r(160f, 380f) * d * (if (hot) 1.25f else 1f)
            vx[i] = ca * speed; vy[i] = sa * speed; sp0[i] = speed
            kind[i] = if (rnd.nextInt(3) == 0) 3 else if (rnd.nextBoolean()) 2 else 0
            size[i] = d * when (kind[i]) { 0 -> r(2f, 3f); 2 -> r(1.8f, 3f); else -> r(4f, 7f) }
            life[i] = r(0.4f, 0.8f); age[i] = 0f
            rot[i] = r(0f, 360f); vr[i] = r(-300f, 300f)
            col[i] = if (rnd.nextInt(4) == 0) 0xFFFFFFFF.toInt() else color
            alive[i] = true; made++
        }
    }

    /** [src] popped: its body is the key minus the touch inset ([insetX], [insetY]). */
    fun pop(src: View, insetX: Int, insetY: Int, res: FunResult, colorful: Boolean) {
        if (width == 0) return
        src.getLocationInWindow(a); getLocationInWindow(b)
        val ox = (a[0] - b[0]).toFloat(); val oy = (a[1] - b[1]).toFloat()
        bar.set(ox + insetX, oy + insetY, ox + src.width - insetX, oy + src.height - insetY)
        barR = min(Prefs.keyRadius(context, t.theme) * d, bar.height() / 2f)
        big = res.big
        rings = if (res.big) 3 else 2
        ringT = 0f

        // particles: out of the bar's own ellipse, mostly upward, fast, then dragged to a stop
        val count = if (res.big) 52 else 34
        var made = 0
        for (i in 0 until n) {
            if (made >= count) break
            if (alive[i]) continue
            val up = rnd.nextFloat() < 0.78f
            val deg = if (up) r(-172f, -8f) else r(-8f, 188f)
            val rad = Math.toRadians(deg.toDouble()).toFloat()
            val ca = cos(rad); val sa = sin(rad)
            val r0 = r(0.35f, 1f)
            x[i] = bar.centerX() + ca * bar.width() / 2f * r0
            y[i] = bar.centerY() + sa * bar.height() / 2f * r0
            val speed = r(210f, 560f) * d * (if (res.big) 1.2f else 1f)
            vx[i] = ca * speed; vy[i] = sa * speed; sp0[i] = speed
            val k = rnd.nextFloat()
            kind[i] = when { k < 0.45f -> 0; k < 0.60f -> 1; k < 0.80f -> 2; else -> 3 }
            size[i] = d * when (kind[i]) { 0 -> r(2.2f, 3.6f); 1 -> r(3f, 5.5f); 2 -> r(1.6f, 3.2f); else -> r(4f, 8f) }
            life[i] = r(0.5f, 0.95f); age[i] = 0f
            rot[i] = r(0f, 360f); vr[i] = r(-300f, 300f)
            col[i] = if (colorful) {
                if (rnd.nextInt(5) == 0) t.accent else mix[rnd.nextInt(mix.size)].toInt()
            } else {
                if (rnd.nextInt(10) < 7) t.accent else t.keyText
            }
            alive[i] = true; made++
        }

        // the badge: both numbers count up from zero while it pops in
        bWpm = res.wpm; bStreak = res.streak; bBest = res.best
        bRank = res.rank.coerceIn(0, FunRank.NAMES.size - 1)
        bRankTxt = FunRank.NAMES[bRank].uppercase()
        numPaint.textSize = 21f * d; unitPaint.textSize = 11f * d; tagPaint.textSize = 9.5f * d
        wNumW = numPaint.measureText(bWpm.toString())
        val sNumW = numPaint.measureText(bStreak.toString())
        wUnitW = unitPaint.measureText("wpm"); sUnitW = unitPaint.measureText("streak")
        row1W = 16f * d + wNumW + 4f * d + wUnitW + 20f * d + sNumW + 4f * d + sUnitW + 16f * d
        rankW = tagPaint.measureText(bRankTxt)
        bw = max(row1W, 16f * d + bRank * STAR_STEP * d + rankW + 16f * d)
        bh = (if (res.big) 54f else 50f) * d
        shownWpm = -1; shownStreak = -1
        badgeT = 0f

        if (!running) { running = true; last = System.nanoTime(); postInvalidateOnAnimation() }
    }

    override fun onDraw(c: Canvas) {
        val now = System.nanoTime()
        val dt = ((now - last) / 1e9f).coerceIn(0f, 0.05f)
        last = now
        var any = false

        if (ringT >= 0f) {
            ringT += dt
            drawShock(c)
            if (ringT < RING_LIFE + 0.2f) any = true else ringT = -1f
        }

        val ls = liveSrc
        if (ls != null && (lvl > 0 || dng)) {
            liveT += dt
            drawLive(c, ls, dt)
            any = true
        }
        if (lvlFlashT >= 0f) {
            lvlFlashT += dt
            drawLevelFlash(c)
            if (lvlFlashT < LEVEL_FLASH) any = true else lvlFlashT = -1f
        }
        if (savedT >= 0f) {
            savedT += dt
            drawSaved(c)
            if (savedT < SAVED_END) any = true else savedT = -1f
        }

        val drag = exp(-3.4f * dt)
        for (i in 0 until n) {
            if (!alive[i]) continue
            age[i] += dt
            if (age[i] >= life[i]) { alive[i] = false; continue }
            any = true
            val p = age[i] / life[i]
            vx[i] *= drag; vy[i] *= drag
            x[i] += vx[i] * dt; y[i] += vy[i] * dt
            rot[i] += vr[i] * dt
            val fade = if (p < 0.55f) 1f else (1f - p) / 0.45f
            val color = alpha(col[i], 255f * fade)
            when (kind[i]) {
                0 -> {      // a streak that shortens as it slows
                    val sp = sqrt(vx[i] * vx[i] + vy[i] * vy[i])
                    val len = size[i] * (1.2f + 5f * (sp / sp0[i]).coerceIn(0f, 1f))
                    val inv = if (sp > 1f) len / sp else 0f
                    paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND
                    paint.strokeWidth = size[i]; paint.color = color
                    c.drawLine(x[i] - vx[i] * inv, y[i] - vy[i] * inv, x[i], y[i], paint)
                }
                1 -> {      // a small ring that opens
                    paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.6f * d; paint.color = color
                    c.drawCircle(x[i], y[i], size[i] * (0.8f + 0.5f * p), paint)
                }
                2 -> {
                    paint.style = Paint.Style.FILL; paint.color = color
                    c.drawCircle(x[i], y[i], size[i] * (1f - 0.5f * p), paint)
                }
                else -> {   // four-point spark
                    paint.style = Paint.Style.FILL; paint.color = color
                    val s = size[i] * (1f - 0.4f * p)
                    c.save(); c.translate(x[i], y[i]); c.rotate(rot[i]); c.scale(s, s)
                    c.drawPath(star, paint)
                    c.restore()
                }
            }
        }
        paint.strokeCap = Paint.Cap.BUTT

        if (badgeT >= 0f) {
            badgeT += dt
            drawBadge(c)
            if (badgeT < BADGE_END) any = true else badgeT = -1f
        }

        if (any) postInvalidateOnAnimation() else running = false
    }

    /** A soft flash over the bar, then rings that leave its edge in its own rounded shape. */
    private fun drawShock(c: Canvas) {
        if (ringT < 0.22f) {
            val f = 1f - ringT / 0.22f
            paint.style = Paint.Style.FILL; paint.color = alpha(t.accent, 110f * f * f)
            c.drawRoundRect(bar, barR, barR, paint)
        }
        for (i in 0 until rings) {
            val tt = (ringT - i * 0.085f) / RING_LIFE
            if (tt <= 0f || tt >= 1f) continue
            val e = 1f - (1f - tt) * (1f - tt) * (1f - tt)
            val grow = (if (big) 34f else 24f) * d * e
            box.set(bar.left - grow, bar.top - grow * 0.8f, bar.right + grow, bar.bottom + grow * 0.8f)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = (3.4f * (1f - tt) + 0.6f) * d
            paint.color = alpha(t.accent, 210f * (1f - tt))
            val rr = barR + grow * 0.6f
            c.drawRoundRect(box, rr, rr, paint)
        }
    }

    /**
     * The run while it goes. Level 1 a soft pulsing glow, level 2 the glow a little stronger with a light tremble of the bar
     * itself, level 3 a flickering glow, a stronger tremble and embers rising off the top edge. The blink (the pause is about
     * to end the run) is the bar's own alpha plus a red outline. Colours: amber, orange, red.
     */
    private fun drawLive(c: Canvas, src: View, dt: Float) {
        var sx = 0f; var sy = 0f
        if (lvl >= 2 && !calm) {
            val amp = (if (lvl >= 3) 1.3f else 0.8f) * d
            sx = sin(liveT * TAU * 19f) * amp
            if (lvl >= 3) sy = sin(liveT * TAU * 23f + 1f) * amp * 0.6f
        }
        src.translationX = sx; src.translationY = sy
        val blink = if (dng && !calm) 0.5f + 0.5f * sin(liveT * TAU * 2.2f) else 0f
        src.alpha = if (!dng) 1f else if (calm) 0.7f else 1f - 0.5f * blink

        if (lvl > 0) {
            val col = lvCol[(lvl - 1).coerceIn(0, 2)]
            val base = when (lvl) { 1 -> 0.55f; 2 -> 0.75f; else -> 0.95f }
            var p = 0.5f + 0.5f * sin(liveT * TAU * (if (lvl == 1) 1.1f else if (lvl == 2) 1.8f else 2.7f))
            if (lvl >= 3) p = (p * 0.6f + 0.4f * (0.5f + 0.5f * sin(liveT * TAU * 9.3f + 2f))).coerceIn(0f, 1f)   // flicker
            val glow = base * (0.55f + 0.45f * p)
            paint.style = Paint.Style.FILL; paint.color = alpha(col, 40f * glow)
            box.set(lb.left + sx, lb.top + sy, lb.right + sx, lb.bottom + sy)
            c.drawRoundRect(box, lbR, lbR, paint)
            paint.style = Paint.Style.STROKE
            for (k in 0..2) {
                val grow = (1.5f + k * 2.6f) * d * (1f + 0.3f * p)
                box.set(lb.left + sx - grow, lb.top + sy - grow, lb.right + sx + grow, lb.bottom + sy + grow)
                paint.strokeWidth = (2.2f + k * 2.2f) * d
                paint.color = alpha(col, (150f - k * 45f) * glow)
                c.drawRoundRect(box, lbR + grow, lbR + grow, paint)
            }
            if (lvl >= 3 && !calm) embers(c, dt, sx, sy)
        }

        if (dng) {
            box.set(lb.left + sx, lb.top + sy, lb.right + sx, lb.bottom + sy)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 2f * d
            paint.color = alpha(0xFFFF5A5A.toInt(), if (calm) 170f else 70f + 170f * blink)
            c.drawRoundRect(box, lbR, lbR, paint)
        }
    }

    /** Level 3: small embers leave the top edge, drift up, shrink and cool from yellow to red. */
    private fun embers(c: Canvas, dt: Float, sx: Float, sy: Float) {
        emAcc += dt * 26f
        while (emAcc >= 1f) {
            emAcc -= 1f
            for (i in 0 until em) {
                if (emAlive[i]) continue
                emX[i] = lb.left + lbR * 0.5f + rnd.nextFloat() * max(1f, lb.width() - lbR)
                emY[i] = lb.top + r(0f, 4f) * d
                emVx[i] = r(-14f, 14f) * d; emVy[i] = -r(50f, 130f) * d
                emLife[i] = r(0.45f, 0.85f); emAge[i] = 0f; emSize[i] = r(1.6f, 3.2f) * d
                emAlive[i] = true
                break
            }
        }
        paint.style = Paint.Style.FILL
        for (i in 0 until em) {
            if (!emAlive[i]) continue
            emAge[i] += dt
            if (emAge[i] >= emLife[i]) { emAlive[i] = false; continue }
            val p = emAge[i] / emLife[i]
            emX[i] += emVx[i] * dt; emY[i] += emVy[i] * dt
            val sway = sin(emAge[i] * 14f + i) * 2f * d
            paint.color = alpha(ColorUtils.blendARGB(0xFFFFE08A.toInt(), 0xFFFF4D3D.toInt(), p), 255f * (1f - p) * (1f - p * 0.3f))
            c.drawCircle(emX[i] + sway + sx, emY[i] + sy, emSize[i] * (1f - 0.6f * p), paint)
        }
    }

    /** A new level: a flash on the bar and a ring leaving it, in the level's colour. */
    private fun drawLevelFlash(c: Canvas) {
        val tt = (lvlFlashT / LEVEL_FLASH).coerceIn(0f, 1f)
        if (tt < 0.3f) {
            paint.style = Paint.Style.FILL; paint.color = alpha(lvlFlashColor, 120f * (1f - tt / 0.3f))
            c.drawRoundRect(lb, lbR, lbR, paint)
        }
        val e = 1f - (1f - tt) * (1f - tt) * (1f - tt)
        val grow = (18f + 12f * lvlFlashStrength) * d * e
        box.set(lb.left - grow, lb.top - grow * 0.8f, lb.right + grow, lb.bottom + grow * 0.8f)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = (3.4f * (1f - tt) + 0.6f) * d
        paint.color = alpha(lvlFlashColor, 230f * (1f - tt))
        val rr = lbR + grow * 0.6f
        c.drawRoundRect(box, rr, rr, paint)
    }

    /** Saved: a mint ring closes in on the bar (the opposite of the pop's rings) and a small SAVED sticker rises and fades. */
    private fun drawSaved(c: Canvas) {
        val mint = 0xFF5EEAD4.toInt()
        val tt = (savedT / 0.32f).coerceIn(0f, 1f)
        if (tt < 1f) {
            val e = 1f - tt * tt
            val grow = 14f * d * e
            box.set(lb.left - grow, lb.top - grow * 0.8f, lb.right + grow, lb.bottom + grow * 0.8f)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = (1f + 2.2f * (1f - tt)) * d
            paint.color = alpha(mint, 220f * (1f - tt * 0.5f))
            val rr = lbR + grow * 0.6f
            c.drawRoundRect(box, rr, rr, paint)
        }
        if (savedT < 0.3f) {
            paint.style = Paint.Style.FILL; paint.color = alpha(mint, 80f * (1f - savedT / 0.3f))
            c.drawRoundRect(lb, lbR, lbR, paint)
        }
        val al = min(1f, savedT / 0.1f) * (1f - ((savedT - 0.55f) / (SAVED_END - 0.55f)).coerceIn(0f, 1f))
        if (al <= 0f) return
        val label = "SAVED"
        val tw = tagPaint.measureText(label) + 14f * d
        val th = 16f * d
        val cx = lb.centerX().coerceIn(tw / 2f + 6f * d, max(tw / 2f + 6f * d, width - tw / 2f - 6f * d))
        val top = lb.top - th - 3f * d - 8f * d * min(1f, savedT / 0.4f)
        box.set(cx - tw / 2f, top, cx + tw / 2f, top + th)
        paint.style = Paint.Style.FILL; paint.color = alpha(mint, 255f * al)
        c.drawRoundRect(box, th / 2f, th / 2f, paint)
        tagPaint.color = alpha(0xFF0B3B33.toInt(), 255f * al)
        c.drawText(label, cx - (tw - 14f * d) / 2f, box.centerY() + tagPaint.textSize * 0.35f, tagPaint)
    }

    private fun easeOutBack(v: Float): Float {
        val c1 = 1.70158f; val c3 = c1 + 1f; val u = v - 1f
        return 1f + c3 * u * u * u + c1 * u * u
    }

    /** The result badge: pops in over the bar, counts up, holds, drifts up and fades. */
    private fun drawBadge(c: Canvas) {
        val tIn = (badgeT / 0.24f).coerceIn(0f, 1f)
        val s = 0.5f + 0.5f * easeOutBack(tIn)
        val out = ((badgeT - BADGE_HOLD) / 0.35f).coerceIn(0f, 1f)
        val al = min(1f, badgeT / 0.1f) * (1f - out)
        if (al <= 0f) return
        val ty = -out * 10f * d

        val k = ((badgeT - 0.05f) / 0.5f).coerceIn(0f, 1f)
        val e = 1f - (1f - k).pow(3)
        val w = (bWpm * e).roundToInt(); val st = (bStreak * e).roundToInt()
        if (w != shownWpm) { shownWpm = w; wTxt = w.toString() }
        if (st != shownStreak) { shownStreak = st; sTxt = st.toString() }

        val m = 6f * d
        val left = (bar.centerX() - bw / 2f).coerceIn(m, max(m, width - bw - m))
        val bottom = bar.top - 6f * d
        val top = bottom - bh
        val on = t.onAccent

        c.save()
        c.translate(0f, ty)
        c.scale(s, s, left + bw / 2f, bottom)
        paint.style = Paint.Style.FILL
        paint.color = alpha(0xFF000000.toInt(), 46f * al)
        box.set(left, top + 3f * d, left + bw, bottom + 3f * d); c.drawRoundRect(box, bh / 2f, bh / 2f, paint)
        paint.color = alpha(t.accent, 245f * al)
        box.set(left, top, left + bw, bottom); c.drawRoundRect(box, bh / 2f, bh / 2f, paint)

        // row 1: the two numbers; row 2: the rank (a small spark for each step above Warm-up, then its name)
        val cy1 = top + 19.5f * d
        val base = cy1 + numPaint.textSize * 0.35f
        val ubase = base
        var px = left + (bw - row1W) / 2f + 16f * d
        numPaint.color = alpha(on, 255f * al); unitPaint.color = alpha(on, 200f * al)
        c.drawText(wTxt, px, base, numPaint)
        px += wNumW + 4f * d
        c.drawText("wpm", px, ubase, unitPaint)
        px += wUnitW + 10f * d
        paint.color = alpha(on, 90f * al)
        c.drawRect(px - 0.6f * d, cy1 - 8f * d, px + 0.6f * d, cy1 + 8f * d, paint)
        px += 10f * d
        c.drawText(sTxt, px, base, numPaint)
        px += numPaint.measureText(bStreak.toString()) + 4f * d
        c.drawText("streak", px, ubase, unitPaint)

        val cy2 = bottom - 11.5f * d
        val rowW = bRank * STAR_STEP * d + rankW
        var rx = left + (bw - rowW) / 2f
        paint.color = alpha(on, 235f * al)
        for (i in 0 until bRank) {
            c.save(); c.translate(rx + 3.6f * d, cy2); c.scale(3.6f * d, 3.6f * d)
            c.drawPath(star, paint)
            c.restore()
            rx += STAR_STEP * d
        }
        tagPaint.color = alpha(on, 225f * al)
        c.drawText(bRankTxt, rx, cy2 + tagPaint.textSize * 0.35f, tagPaint)

        if (bBest) {        // a small sticker on the badge's top edge
            val label = "NEW BEST"
            val tw = tagPaint.measureText(label) + 14f * d
            val th = 16f * d
            val cx = left + bw / 2f
            box.set(cx - tw / 2f, top - 11f * d, cx + tw / 2f, top - 11f * d + th)
            paint.color = alpha(0xFFFFC857.toInt(), 255f * al)
            c.drawRoundRect(box, th / 2f, th / 2f, paint)
            tagPaint.color = alpha(0xFF3B2A00.toInt(), 255f * al)
            c.drawText(label, cx - (tw - 14f * d) / 2f, box.centerY() + tagPaint.textSize * 0.35f, tagPaint)
        }
        c.restore()
    }

    private companion object {
        const val RING_LIFE = 0.55f
        const val BADGE_HOLD = 1.9f
        const val BADGE_END = 2.3f
        const val LEVEL_FLASH = 0.5f
        const val SAVED_END = 0.85f
        const val STAR_STEP = 8.5f                  // dp per rank spark on the badge
        const val TAU = 6.2831855f
    }
}
