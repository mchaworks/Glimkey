package dev.pillboard.keyboard

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The moving graphics of the first-run setup. Every one of them stops its clock when it leaves the screen and stays still when system animations are off. */

/** Aurora of three soft colour blobs that drift on their own and glide to a new corner on every step, with faint keycaps floating up through them. */
internal class SetupBackdrop(
    ctx: Context,
    private val c1: Int, private val c2: Int, private val c3: Int,
    private val bg: Int, private val night: Boolean,
) : View(ctx) {

    private class Cap(val x: Float, val y: Float, val cycles: Int, val dp: Int, val ch: String, val tilt: Float)

    private val anchors = arrayOf(
        floatArrayOf(0.15f, 0.12f, 0.90f, 0.32f, 0.40f, 0.95f),
        floatArrayOf(0.88f, 0.08f, 0.10f, 0.48f, 0.72f, 0.98f),
        floatArrayOf(0.45f, 0.04f, 0.95f, 0.62f, 0.05f, 0.88f),
        floatArrayOf(0.50f, 0.38f, 0.10f, 0.12f, 0.90f, 0.82f),
    )
    private val colors = intArrayOf(c1, c2, c3)
    private val shaders = arrayOfNulls<RadialGradient>(3)
    private val radii = FloatArray(3)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val capRect = RectF()
    private val caps: List<Cap>
    private var pos = 0f
    private var phase = 0f
    private var move: ValueAnimator? = null
    private val clock = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 30000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }

    init {
        val rnd = kotlin.random.Random(7)
        val letters = "GLIMKEYTYPE"
        caps = List(13) { i -> Cap(rnd.nextFloat(), rnd.nextFloat(), 1 + i % 3, 26 + rnd.nextInt(18), letters[i % letters.length].toString(), (rnd.nextFloat() - 0.5f) * 26f) }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val m = max(w, h).toFloat()
        val rs = floatArrayOf(0.62f, 0.54f, 0.50f)
        val a = if (night) 0x70 else 0x4C
        for (i in 0 until 3) {
            radii[i] = rs[i] * m
            shaders[i] = RadialGradient(0f, 0f, radii[i], intArrayOf(ColorUtils.setAlphaComponent(colors[i], a), ColorUtils.setAlphaComponent(colors[i], 0)), null, Shader.TileMode.CLAMP)
        }
    }

    /** Glide the blobs to the layout of [step] (0..3). */
    fun moveTo(step: Int) {
        move?.cancel()
        if (!animationsOn(context)) { pos = step.toFloat(); invalidate(); return }
        move = ValueAnimator.ofFloat(pos, step.toFloat()).apply {
            duration = 1100; interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
            addUpdateListener { pos = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (animationsOn(context)) clock.start() }
    override fun onDetachedFromWindow() { clock.cancel(); move?.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        c.drawColor(bg)
        val w = width.toFloat(); val h = height.toFloat()
        val i0 = floor(pos).toInt().coerceIn(0, anchors.size - 1)
        val i1 = min(i0 + 1, anchors.size - 1)
        val f = (pos - i0).coerceIn(0f, 1f)
        val tau = (2.0 * PI).toFloat()
        for (b in 0 until 3) {
            val ax = anchors[i0][b * 2] + (anchors[i1][b * 2] - anchors[i0][b * 2]) * f
            val ay = anchors[i0][b * 2 + 1] + (anchors[i1][b * 2 + 1] - anchors[i0][b * 2 + 1]) * f
            val x = (ax + sin(tau * phase * (b + 1) + b * 2.1f) * 0.06f) * w
            val y = (ay + cos(tau * phase * (b + 1) + b * 1.3f) * 0.05f) * h
            paint.shader = shaders[b]
            c.save(); c.translate(x, y); c.drawCircle(0f, 0f, radii[b], paint); c.restore()
        }
        paint.shader = null
        val d = resources.displayMetrics.density
        for (k in caps) {
            val yy = ((k.y - phase * k.cycles) % 1f + 1f) % 1f
            val a = sin(PI.toFloat() * yy)
            if (a < 0.03f) continue
            val xx = k.x + sin(tau * phase * k.cycles + k.x * 6f) * 0.02f
            val s = k.dp * d
            c.save()
            c.translate(xx * w, yy * h)
            c.rotate(k.tilt + sin(tau * phase * k.cycles) * 6f)
            capRect.set(-s / 2f, -s / 2f, s / 2f, s / 2f)
            paint.style = Paint.Style.FILL
            paint.color = ColorUtils.setAlphaComponent(Color.WHITE, ((if (night) 0.07f else 0.55f) * a * 255).toInt())
            c.drawRoundRect(capRect, s * 0.28f, s * 0.28f, paint)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 1f * d
            paint.color = ColorUtils.setAlphaComponent(if (night) Color.WHITE else c1, ((if (night) 0.14f else 0.16f) * a * 255).toInt())
            c.drawRoundRect(capRect, s * 0.28f, s * 0.28f, paint)
            paint.style = Paint.Style.FILL
            paint.textAlign = Paint.Align.CENTER; paint.textSize = s * 0.46f
            paint.color = ColorUtils.setAlphaComponent(if (night) Color.WHITE else c1, ((if (night) 0.22f else 0.30f) * a * 255).toInt())
            c.drawText(k.ch, 0f, -(paint.ascent() + paint.descent()) / 2f, paint)
            c.restore()
        }
    }
}

/** Welcome hero: three rings with a planet each, a radar pulse and a soft glow behind the logo. */
internal class OrbitView(
    ctx: Context,
    private val c1: Int, private val c2: Int, private val c3: Int, private val ring: Int,
) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var phase = 0f
    private var glow: RadialGradient? = null
    private val clock = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 12000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val s = min(w, h).toFloat()
        glow = RadialGradient(0f, 0f, s * 0.34f, intArrayOf(ColorUtils.setAlphaComponent(c1, 0x66), ColorUtils.setAlphaComponent(c1, 0)), null, Shader.TileMode.CLAMP)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (animationsOn(context)) clock.start() else { phase = 0.1f } }
    override fun onDetachedFromWindow() { clock.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val s = min(width, height).toFloat()
        val cx = width / 2f; val cy = height / 2f
        val tau = (2.0 * PI).toFloat()
        c.save(); c.translate(cx, cy)
        p.style = Paint.Style.FILL; p.shader = glow; c.drawCircle(0f, 0f, s * 0.34f, p); p.shader = null
        // radar pulses
        p.style = Paint.Style.STROKE; p.strokeWidth = 2f * d
        for (k in 0..1) {
            val t = (phase * 4f + k * 0.5f) % 1f
            p.color = ColorUtils.setAlphaComponent(c1, ((1f - t) * 0.30f * 255).toInt())
            c.drawCircle(0f, 0f, s * (0.16f + 0.32f * t), p)
        }
        // rings
        val rr = floatArrayOf(0.28f, 0.38f, 0.47f)
        p.strokeWidth = 1.2f * d; p.color = ring
        for (r in rr) c.drawCircle(0f, 0f, s * r, p)
        // planets
        val speed = intArrayOf(1, -2, 3)
        val col = intArrayOf(c1, c2, c3)
        val rad = floatArrayOf(6f, 5f, 4f)
        p.style = Paint.Style.FILL
        for (i in 0 until 3) {
            val ang = tau * phase * speed[i] + i * 2.2f
            val x = cos(ang) * s * rr[i]; val y = sin(ang) * s * rr[i]
            p.color = ColorUtils.setAlphaComponent(col[i], 0x44); c.drawCircle(x, y, rad[i] * d * 2.1f, p)
            p.color = col[i]; c.drawCircle(x, y, rad[i] * d, p)
        }
        c.restore()
    }
}

/** A circle that draws itself, fills, and ticks. */
internal class CheckView(ctx: Context, private val color: Int, private val tick: Int) : View(ctx) {
    private val ringP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val discP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tickP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val path = Path(); private val seg = Path(); private val pm = PathMeasure()
    private val box = RectF()
    private var prog = 0f
    private var anim: ValueAnimator? = null

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val s = min(w, h).toFloat()
        path.reset()
        path.moveTo(w / 2f - s * 0.17f, h / 2f + s * 0.01f)
        path.lineTo(w / 2f - s * 0.04f, h / 2f + s * 0.14f)
        path.lineTo(w / 2f + s * 0.19f, h / 2f - s * 0.12f)
    }

    fun play() {
        anim?.cancel()
        if (!animationsOn(context)) { prog = 1f; invalidate(); return }
        prog = 0f
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1200; interpolator = PathInterpolator(0.3f, 0f, 0.1f, 1f)
            addUpdateListener { prog = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() { anim?.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val s = min(width, height).toFloat()
        val cx = width / 2f; val cy = height / 2f; val r = s * 0.42f
        val sweep = (prog / 0.5f).coerceIn(0f, 1f)
        ringP.color = color; ringP.strokeWidth = 4f * d
        box.set(cx - r, cy - r, cx + r, cy + r)
        if (prog < 0.55f) c.drawArc(box, -90f, 360f * sweep, false, ringP)
        val fill = ((prog - 0.40f) / 0.35f).coerceIn(0f, 1f)
        if (fill > 0f) {
            discP.color = color; discP.alpha = (fill * 255).toInt()
            c.drawCircle(cx, cy, r * (0.82f + 0.18f * fill), discP)
        }
        val k = ((prog - 0.62f) / 0.38f).coerceIn(0f, 1f)
        if (k > 0f) {
            tickP.color = tick; tickP.strokeWidth = 5f * d
            pm.setPath(path, false); seg.reset()
            pm.getSegment(0f, pm.length * k, seg, true)
            c.drawPath(seg, tickP)
        }
    }
}

/** One burst of dots, keycaps and letters from a point; it removes itself when it is done. */
internal class SetupConfetti(ctx: Context, private val colors: IntArray) : View(ctx) {
    private class Pt(val vx: Float, val vy: Float, val size: Float, val color: Int, val shape: Int, val spin: Float, val life: Float, val ch: String)

    private val rnd = kotlin.random.Random(42)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private var pts: List<Pt> = emptyList()
    private var ox = 0f; private var oy = 0f
    private var t = 0f
    private var anim: ValueAnimator? = null

    fun fire(x: Float, y: Float) {
        if (!animationsOn(context)) return
        val d = resources.displayMetrics.density
        ox = x; oy = y
        val letters = "GLIMKEY"
        pts = List(46) { i ->
            val ang = rnd.nextFloat() * 2f * PI.toFloat()
            val sp = (240f + rnd.nextFloat() * 640f) * d
            Pt(cos(ang) * sp, sin(ang) * sp - 160f * d, (5f + rnd.nextFloat() * 8f) * d, colors[i % colors.size], i % 3, (rnd.nextFloat() - 0.5f) * 720f, 1.5f + rnd.nextFloat(), letters[i % letters.length].toString())
        }
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, 2.7f).apply {
            duration = 2700; interpolator = LinearInterpolator()
            addUpdateListener { t = it.animatedValue as Float; invalidate() }
            addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(a: Animator) { pts = emptyList(); invalidate() } })
            start()
        }
    }

    override fun onDetachedFromWindow() { anim?.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        if (pts.isEmpty()) return
        val d = resources.displayMetrics.density
        val g = 720f * d
        val drag = (1f - exp(-3f * t)) / 3f
        for (q in pts) {
            if (t > q.life) continue
            val x = ox + q.vx * drag
            val y = oy + q.vy * drag + 0.5f * g * t * t
            val a = (1f - ((t / q.life) - 0.55f) / 0.45f).coerceIn(0f, 1f)
            p.color = ColorUtils.setAlphaComponent(q.color, (a * 255).toInt())
            p.style = Paint.Style.FILL
            c.save(); c.translate(x, y); c.rotate(q.spin * t)
            when (q.shape) {
                0 -> c.drawCircle(0f, 0f, q.size * 0.5f, p)
                1 -> { r.set(-q.size * 0.6f, -q.size * 0.6f, q.size * 0.6f, q.size * 0.6f); c.drawRoundRect(r, q.size * 0.25f, q.size * 0.25f, p) }
                else -> { p.textAlign = Paint.Align.CENTER; p.textSize = q.size * 1.8f; c.drawText(q.ch, 0f, -(p.ascent() + p.descent()) / 2f, p) }
            }
            c.restore()
        }
    }
}

/** A small keyboard with a light that keeps sweeping across the keys. */
internal class MiniKeys(
    ctx: Context,
    private val accent: Int, private val keyBg: Int, private val edge: Int, private val night: Boolean,
) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private var phase = 0.4f
    private val clock = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 3400; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (animationsOn(context)) clock.start() }
    override fun onDetachedFromWindow() { clock.cancel(); super.onDetachedFromWindow() }

    private fun hi(cx: Float, w: Float, wave: Float): Float {
        val k = max(0f, 1f - abs(cx / w - wave) * 4.2f)
        return k * k * (3f - 2f * k)
    }

    private fun key(c: Canvas, x: Float, y: Float, kw: Float, kh: Float, h: Float, d: Float, base: Int) {
        val lift = h * 3f * d
        r.set(x, y - lift, x + kw, y - lift + kh)
        p.style = Paint.Style.FILL
        p.color = ColorUtils.blendARGB(base, accent, h * 0.62f)
        c.drawRoundRect(r, 9f * d, 9f * d, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 1f * d; p.color = edge
        c.drawRoundRect(r, 9f * d, 9f * d, p)
    }

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val w = width.toFloat(); val h = height.toFloat()
        r.set(0f, 0f, w, h)
        p.style = Paint.Style.FILL; p.color = ColorUtils.setAlphaComponent(accent, if (night) 0x22 else 0x14)
        c.drawRoundRect(r, 28f * d, 28f * d, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 1f * d; p.color = edge
        c.drawRoundRect(r, 28f * d, 28f * d, p)
        val padX = 14f * d; val padY = 14f * d; val gap = 6f * d
        val rows = intArrayOf(10, 9, 7)
        val kw = (w - padX * 2 - gap * 9) / 10f
        val kh = (h - padY * 2 - gap * rows.size) / (rows.size + 1)
        val wave = phase * 1.5f - 0.25f
        for (ri in rows.indices) {
            val n = rows[ri]
            val rowW = n * kw + (n - 1) * gap
            val x0 = (w - rowW) / 2f
            val y = padY + ri * (kh + gap)
            for (i in 0 until n) {
                val x = x0 + i * (kw + gap)
                key(c, x, y, kw, kh, hi(x + kw / 2f, w, wave), d, keyBg)
            }
        }
        val y = padY + rows.size * (kh + gap)
        val side = kw * 1.5f
        val inner = w - padX * 2
        key(c, padX, y, side, kh, hi(padX + side / 2f, w, wave), d, keyBg)
        key(c, padX + side + gap, y, inner - side * 2 - gap * 2, kh, hi(w / 2f, w, wave), d, keyBg)
        key(c, w - padX - side, y, side, kh, hi(w - padX - side / 2f, w, wave) * 0.5f + 0.5f, d, keyBg)
    }
}
