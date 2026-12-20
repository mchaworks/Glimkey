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
    /** Best run so far. The "st_" prefix keeps them out of backups, like the other typing stats. */
    const val BEST_WPM = "st_fun_wpm"
    const val BEST_STREAK = "st_fun_streak"

    /** A run shorter than this ends quietly: no pop. */
    const val MIN_STREAK = 8
    /** The space bar starts showing numbers from this many keys on. */
    const val LIVE_FROM = 3
    /** Only runs at least this long can set a record. */
    const val MIN_BEST = 15

    val KEYS = listOf(PREF, ON, SOUND, LIVE, IDLE, COLOR)

    fun enabled(c: Context) = Prefs.bool(c, PREF, false)
    fun on(c: Context) = enabled(c) && Prefs.bool(c, ON, false)
    fun idleMs(c: Context): Long = Prefs.str(c, IDLE, "1200").toLongOrNull()?.coerceIn(500L, 4000L) ?: 1200L
    fun icon(c: Context) = if (Prefs.bool(c, ON, false)) R.drawable.ic_fun_on else R.drawable.ic_fun
}

/** What a finished run looks like. */
internal class FunResult(val wpm: Int, val streak: Int, val big: Boolean, val best: Boolean)

/**
 * One run at a time. [key] is called for every key that counts (letters, digits, punctuation, space; not backspace).
 * It only bumps two numbers: the work happens on a slow tick, never on the key path. The run ends when no key came for
 * the idle time; [onLive] gets the text for the space bar (null = put "space" back) and [onPop] gets the result.
 */
internal class FunSession(
    private val c: Context,
    private val handler: Handler,
    private val onLive: (String?) -> Unit,
    private val onPop: (FunResult) -> Unit,
) {
    private var keys = 0
    private var startAt = 0L
    private var lastAt = 0L
    private var ticking = false
    private val tick = Runnable { step() }

    val active: Boolean get() = keys > 0

    fun key() {
        val now = SystemClock.uptimeMillis()
        if (keys == 0) startAt = now
        keys++; lastAt = now
        // every tenth key of a streak: one bright note, a little higher each time
        if (keys % 10 == 0) FunSound.play(c, FunSound.Cue.MILESTONE, (1f + (keys / 10 - 1) * 0.06f).coerceAtMost(1.5f))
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
        if (now - lastAt >= FunMode.idleMs(c)) { ticking = false; finish(); return }
        if (keys >= FunMode.LIVE_FROM && Prefs.bool(c, FunMode.LIVE, true)) onLive("${wpm(now, false)} wpm \u00B7 \u00D7$keys")
        handler.postDelayed(tick, TICK_MS)
    }

    private fun finish() {
        val k = keys
        val w = wpm(0L, true)
        keys = 0
        onLive(null)
        if (k < FunMode.MIN_STREAK) return
        var best = false
        if (k >= FunMode.MIN_BEST) {
            val pw = Prefs.int(c, FunMode.BEST_WPM, 0); val ps = Prefs.int(c, FunMode.BEST_STREAK, 0)
            best = (pw > 0 || ps > 0) && (w > pw || k > ps)
            if (w > pw) Prefs.setInt(c, FunMode.BEST_WPM, w)
            if (k > ps) Prefs.setInt(c, FunMode.BEST_STREAK, k)
        }
        val big = k >= 40 || (k >= 20 && w >= 70)
        onPop(FunResult(w, k, big, best))
    }

    /** Ends the run without a pop (keyboard hidden, switched off, field changed). */
    fun cancel() {
        handler.removeCallbacks(tick); ticking = false
        if (keys > 0) { keys = 0; onLive(null) }
    }

    private companion object { const val TICK_MS = 150L }
}

/** The short sounds of Fun mode (assets/fun, built by tools/gen_fun_sounds.py). They play as system sounds, so silent mode mutes them. */
internal object FunSound {
    enum class Cue(val file: String, val vol: Float) {
        POP("pop", 0.55f), BIG("big", 0.65f), BEST("best", 0.62f), MILESTONE("milestone", 0.30f), ON("on", 0.38f), OFF("off", 0.30f),
    }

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
            .setMaxStreams(4)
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

    fun play(c: Context, cue: Cue, rate: Float = 1f) {
        if (!Prefs.bool(c, FunMode.SOUND, true)) return
        val sp = ensure(c)
        val id = ids[cue] ?: return
        if (id !in ready) { wantedAt = SystemClock.uptimeMillis(); wanted = cue; return }
        sp.play(id, cue.vol, cue.vol, 1, 0, rate.coerceIn(0.5f, 2f))
    }

    /** One sound from Settings, to hear what the switch does. */
    fun preview(c: Context) = play(c, Cue.POP)

    @Synchronized
    fun release() { wanted = null; pool?.release(); pool = null; ids.clear(); ready.clear() }
}

/**
 * Overlay above the keys that draws the pop: a flash and two or three rings running out of the space bar's own shape,
 * streaks, rings, dots and four-point sparks flying off it (no gravity, strong drag: they burst and stall, which is what
 * keeps them from reading as confetti), and the result badge that rises over the bar. It never takes touches, keeps one
 * pool of particles and only animates while something is alive.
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
    private var bw = 0f; private var bh = 0f
    private var wNumW = 0f; private var wUnitW = 0f; private var sUnitW = 0f
    private var shownWpm = -1; private var shownStreak = -1
    private var wTxt = ""; private var sTxt = ""

    private var running = false
    private var last = 0L

    private val star = Path().apply {
        moveTo(0f, -1f); lineTo(0.2f, -0.2f); lineTo(1f, 0f); lineTo(0.2f, 0.2f)
        lineTo(0f, 1f); lineTo(-0.2f, 0.2f); lineTo(-1f, 0f); lineTo(-0.2f, -0.2f); close()
    }
    private val mix = longArrayOf(0xFFFFC857, 0xFFFF6B9A, 0xFF5EEAD4, 0xFF7DB8FF)

    init { isClickable = false; isFocusable = false; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(resolveSize(0, w), resolveSize(0, h))

    private fun r(lo: Float, hi: Float) = lo + rnd.nextFloat() * (hi - lo)
    private fun alpha(c: Int, a: Float) = ColorUtils.setAlphaComponent(c, a.toInt().coerceIn(0, 255))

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
        numPaint.textSize = 21f * d; unitPaint.textSize = 11f * d; tagPaint.textSize = 9.5f * d
        wNumW = numPaint.measureText(bWpm.toString())
        val sNumW = numPaint.measureText(bStreak.toString())
        wUnitW = unitPaint.measureText("wpm"); sUnitW = unitPaint.measureText("streak")
        bw = 16f * d + wNumW + 4f * d + wUnitW + 20f * d + sNumW + 4f * d + sUnitW + 16f * d
        bh = (if (res.big) 44f else 40f) * d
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

        val base = (top + bottom) / 2f + numPaint.textSize * 0.35f
        val ubase = base
        var px = left + 16f * d
        numPaint.color = alpha(on, 255f * al); unitPaint.color = alpha(on, 200f * al)
        c.drawText(wTxt, px, base, numPaint)
        px += wNumW + 4f * d
        c.drawText("wpm", px, ubase, unitPaint)
        px += wUnitW + 10f * d
        paint.color = alpha(on, 90f * al)
        c.drawRect(px - 0.6f * d, (top + bottom) / 2f - 8f * d, px + 0.6f * d, (top + bottom) / 2f + 8f * d, paint)
        px += 10f * d
        c.drawText(sTxt, px, base, numPaint)
        px += numPaint.measureText(bStreak.toString()) + 4f * d
        c.drawText("streak", px, ubase, unitPaint)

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
    }
}
