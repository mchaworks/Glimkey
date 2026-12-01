package dev.pillboard.keyboard

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The moving graphics of the first-run setup: quiet, non-interactive, one idea each. Every one of them stops its clock when it leaves the screen and stays still when system animations are off. */

/** Aurora of three soft colour blobs that drift slowly on their own and glide to a new corner on every step. Nothing else. */
internal class SetupBackdrop(
    ctx: Context,
    private val c1: Int, private val c2: Int, private val c3: Int,
    private val bg: Int, private val night: Boolean,
) : View(ctx) {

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
    private var pos = 0f
    private var phase = 0f
    private var move: ValueAnimator? = null
    private val clock = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 48000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val m = max(w, h).toFloat()
        val rs = floatArrayOf(0.62f, 0.54f, 0.50f)
        val a = if (night) 0x52 else 0x38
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
            duration = 1300; interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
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
            val x = (ax + sin(tau * phase * (b + 1) + b * 2.1f) * 0.035f) * w
            val y = (ay + cos(tau * phase * (b + 1) + b * 1.3f) * 0.03f) * h
            paint.shader = shaders[b]
            c.save(); c.translate(x, y); c.drawCircle(0f, 0f, radii[b], paint); c.restore()
        }
        paint.shader = null
    }
}

/** Welcome hero: two hairline rings, a planet on each, one slow pulse and a soft glow behind the logo. */
internal class OrbitView(
    ctx: Context,
    private val c1: Int, private val c2: Int, private val ring: Int,
) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var phase = 0f
    private var glow: RadialGradient? = null
    private val clock = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 18000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val s = min(w, h).toFloat()
        glow = RadialGradient(0f, 0f, s * 0.34f, intArrayOf(ColorUtils.setAlphaComponent(c1, 0x44), ColorUtils.setAlphaComponent(c1, 0)), null, Shader.TileMode.CLAMP)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (animationsOn(context)) clock.start() else { phase = 0.1f } }
    override fun onDetachedFromWindow() { clock.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val s = min(width, height).toFloat()
        val tau = (2.0 * PI).toFloat()
        c.save(); c.translate(width / 2f, height / 2f)
        p.style = Paint.Style.FILL; p.shader = glow; c.drawCircle(0f, 0f, s * 0.34f, p); p.shader = null
        // one slow pulse
        val t = (phase * 3f) % 1f
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f * d
        p.color = ColorUtils.setAlphaComponent(c1, ((1f - t) * 0.22f * 255).toInt())
        c.drawCircle(0f, 0f, s * (0.16f + 0.30f * t), p)
        // rings
        val rr = floatArrayOf(0.31f, 0.45f)
        p.strokeWidth = 1f * d; p.color = ring
        for (r in rr) c.drawCircle(0f, 0f, s * r, p)
        // planets
        val col = intArrayOf(c1, c2)
        val speed = intArrayOf(1, -1)
        val rad = floatArrayOf(5f, 3.5f)
        p.style = Paint.Style.FILL
        for (i in 0 until 2) {
            val ang = tau * phase * speed[i] + i * 2.6f
            val x = cos(ang) * s * rr[i]; val y = sin(ang) * s * rr[i]
            p.color = col[i]; c.drawCircle(x, y, rad[i] * d, p)
        }
        c.restore()
    }
}

/**
 * The Glimkey card, shown once the username is set: a quiet glass card with the brand, the @name, and a hairline
 * check that draws itself. One soft sheen sweeps across it a single time. Not interactive.
 */
internal class GlimkeyCardView(
    ctx: Context,
    private val name: String,
    private val accent: Int, private val accent2: Int,
    private val surface: Int, private val edge: Int,
    private val ink: Int, private val inkSoft: Int,
    private val night: Boolean, private val face: Typeface?,
) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val logo = ContextCompat.getDrawable(ctx, R.drawable.ic_brand)?.mutate()
    private val tick = Path(); private val seg = Path(); private val pm = PathMeasure()
    private var washA: RadialGradient? = null
    private var washB: RadialGradient? = null
    private var sheenShader: LinearGradient? = null
    private var sheenW = 0f
    private var nameSize = 0f
    private var prog = 0f
    private var sheen = -1f
    private var checkAnim: ValueAnimator? = null
    private var sheenAnim: ValueAnimator? = null

    init {
        face?.let { p.typeface = it }
        contentDescription = "Glimkey card for @$name"
        elevation = 6f * resources.displayMetrics.density
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, 22f * v.resources.displayMetrics.density) }
        }
        clipToOutline = true
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val d = resources.displayMetrics.density
        washA = RadialGradient(w * 0.92f, 0f, w * 0.8f, intArrayOf(ColorUtils.setAlphaComponent(accent, if (night) 0x3A else 0x2C), ColorUtils.setAlphaComponent(accent, 0)), null, Shader.TileMode.CLAMP)
        washB = RadialGradient(w * 0.05f, h.toFloat(), w * 0.6f, intArrayOf(ColorUtils.setAlphaComponent(accent2, if (night) 0x26 else 0x1C), ColorUtils.setAlphaComponent(accent2, 0)), null, Shader.TileMode.CLAMP)
        sheenW = w * 0.45f
        val hi = ColorUtils.setAlphaComponent(Color.WHITE, if (night) 0x2A else 0x8C)
        sheenShader = LinearGradient(0f, 0f, sheenW, 0f, intArrayOf(ColorUtils.setAlphaComponent(Color.WHITE, 0), hi, ColorUtils.setAlphaComponent(Color.WHITE, 0)), null, Shader.TileMode.CLAMP)
        // fit "@name" on one line
        val pad = 20f * d
        p.textSize = 30f * d
        val full = p.measureText("@$name")
        nameSize = if (full > w - pad * 2) 30f * d * (w - pad * 2) / full else 30f * d
        // tick inside the badge, centred on (0,0)
        val r = 10f * d
        tick.reset()
        tick.moveTo(-r * 0.42f, r * 0.02f); tick.lineTo(-r * 0.08f, r * 0.36f); tick.lineTo(r * 0.46f, -r * 0.30f)
    }

    /** Draw the check, then let the sheen cross once. */
    fun play() {
        checkAnim?.cancel(); sheenAnim?.cancel()
        if (!animationsOn(context)) { prog = 1f; sheen = -1f; invalidate(); return }
        prog = 0f; sheen = -1f
        checkAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 750; startDelay = 250; interpolator = PathInterpolator(0.3f, 0f, 0.1f, 1f)
            addUpdateListener { prog = it.animatedValue as Float; invalidate() }
            start()
        }
        sheenAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1500; startDelay = 700; interpolator = PathInterpolator(0.4f, 0f, 0.2f, 1f)
            addUpdateListener { sheen = it.animatedValue as Float; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(a: android.animation.Animator) { sheen = -1f; invalidate() } })
            start()
        }
    }

    override fun onDetachedFromWindow() { checkAnim?.cancel(); sheenAnim?.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val w = width.toFloat(); val h = height.toFloat()
        val pad = 20f * d
        val rad = 22f * d
        // body
        box.set(0f, 0f, w, h)
        p.style = Paint.Style.FILL; p.shader = null; p.color = surface
        c.drawRoundRect(box, rad, rad, p)
        p.shader = washA; c.drawRoundRect(box, rad, rad, p)
        p.shader = washB; c.drawRoundRect(box, rad, rad, p)
        p.shader = null
        box.set(0.5f * d, 0.5f * d, w - 0.5f * d, h - 0.5f * d)
        p.style = Paint.Style.STROKE; p.strokeWidth = 1f * d; p.color = edge
        c.drawRoundRect(box, rad, rad, p)

        // brand, top left
        val ls = 22f * d
        logo?.setBounds(pad.toInt(), pad.toInt(), (pad + ls).toInt(), (pad + ls).toInt())
        logo?.draw(c)
        p.style = Paint.Style.FILL; p.textAlign = Paint.Align.LEFT; p.letterSpacing = 0.02f
        p.textSize = 14f * d; p.color = ink
        c.drawText("Glimkey", pad + ls + 8f * d, pad + ls / 2f - (p.ascent() + p.descent()) / 2f, p)

        // check, top right: a hairline ring that draws itself, then the tick
        val br = 10f * d
        val bx = w - pad - br; val by = pad + ls / 2f
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.6f * d; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
        p.color = accent
        box.set(bx - br, by - br, bx + br, by + br)
        val sweep = (prog / 0.6f).coerceIn(0f, 1f)
        if (sweep > 0f) c.drawArc(box, -90f, 360f * sweep, false, p)
        val k = ((prog - 0.55f) / 0.45f).coerceIn(0f, 1f)
        if (k > 0f) {
            pm.setPath(tick, false); seg.reset()
            pm.getSegment(0f, pm.length * k, seg, true)
            c.save(); c.translate(bx, by); c.drawPath(seg, p); c.restore()
        }
        p.strokeCap = Paint.Cap.BUTT

        // username, bottom left
        p.style = Paint.Style.FILL; p.textSize = nameSize; p.letterSpacing = 0f
        val base = h - pad - p.descent()
        p.color = accent
        val atW = p.measureText("@")
        c.drawText("@", pad, base, p)
        p.color = ink
        c.drawText(name, pad + atW, base, p)
        p.textSize = 10f * d; p.letterSpacing = 0.14f; p.color = inkSoft
        c.drawText("USERNAME", pad, h - pad - nameSize - 4f * d, p)
        p.letterSpacing = 0f

        // one sheen
        if (sheen >= 0f && sheenShader != null) {
            c.save()
            c.rotate(16f, w / 2f, h / 2f)
            c.translate(-sheenW + (w + sheenW * 2f) * sheen, 0f)
            p.shader = sheenShader
            c.drawRect(0f, -h * 0.5f, sheenW, h * 1.5f, p)
            p.shader = null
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
        duration = 4800; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (animationsOn(context)) clock.start() }
    override fun onDetachedFromWindow() { clock.cancel(); super.onDetachedFromWindow() }

    private fun hi(cx: Float, w: Float, wave: Float): Float {
        val k = max(0f, 1f - abs(cx / w - wave) * 4.2f)
        return k * k * (3f - 2f * k)
    }

    private fun key(c: Canvas, x: Float, y: Float, kw: Float, kh: Float, h: Float, d: Float, base: Int) {
        val lift = h * 2f * d
        r.set(x, y - lift, x + kw, y - lift + kh)
        p.style = Paint.Style.FILL
        p.color = ColorUtils.blendARGB(base, accent, h * 0.42f)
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
