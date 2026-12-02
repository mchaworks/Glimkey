package dev.pillboard.keyboard

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.graphics.ColorUtils
import com.example.liquidglass.LiquidGlassView
import kotlin.math.max
import kotlin.math.min

/**
 * The settings search capsule as real liquid glass, now the Liquid-Glass-Android [LiquidGlassView].
 * The settings page owns what floats under this capsule, so [src] (the list, a sibling that fills the same parent,
 * never an ancestor or child of this view) is its backdrop: rows that slide under it bend and fringe at the rim.
 * The icon and the field are ordinary children drawn over the glass. The library picks its own pipeline per API
 * level (AGSL lens on 33+, blur fallbacks below), so no separate fallback drawable is needed.
 *
 * The glass only re-captures while [pulse]d (typing, page change; scrolling re-captures on its own through the
 * library's scroll listener), so it costs nothing at rest.
 *
 * Dark mode only: a soft light pool on the glass, set in Settings > Advanced > Glow (strength 0-60%, size in dp). It rests
 * as a faint light along the top edge and follows a finger while the capsule is touched, then fades where it was.
 * [refreshGlow] re-reads the two settings, so a slider can restyle every glass control on screen while it is dragged.
 */
class GlassBar(
    ctx: Context,
    private val src: () -> View?,
    tint: Int,
) : LiquidGlassView(ctx) {

    private val idle = Runnable { enableDynamicBackground = false; invalidate() }

    // ---- glow (the settings app's own, not the keyboard's) ----
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowClip = Path()
    private val glowBox = RectF()
    private var glowStrength = 0f          // 0..0.6, 0 = off (light mode is always off)
    private var glowSizePx = 0f
    private var glowShader: RadialGradient? = null
    private var touchAmt = 0f              // 0..1, how strongly a finger is lighting the glass
    private var glowX = 0f
    private var glowY = 0f
    private var touchAnim: ValueAnimator? = null

    init {
        cornerRadius = 999f                       // full capsule (the library clamps to half the height)
        bevelWidth = 20.dp.toFloat()
        refractionHeight = 16.dp.toFloat()
        dispersionStrength = 0.08f
        blurAmount = 0.12f
        glassTint = tint                          // straight ARGB: the alpha is the strength, keeps the field text readable
        enablePressEffect = false                 // a text field lives inside; no press squash while typing
        refreshGlow()
    }

    /** Read Settings > Advanced > Glow again (strength and size), and redraw. */
    fun refreshGlow() {
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        glowStrength = if (night) Prefs.int(context, "glow_dark", 6).coerceIn(0, 60) / 100f else 0f
        glowSizePx = Prefs.int(context, "glow_dark_size", 86).coerceIn(30, 220) * resources.displayMetrics.density
        glowShader = if (glowStrength > 0f) RadialGradient(0f, 0f, glowSizePx,
            intArrayOf(Color.WHITE, ColorUtils.setAlphaComponent(Color.WHITE, 0x55), Color.TRANSPARENT),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP) else null
        invalidate()
    }

    private fun lightTo(target: Float) {
        touchAnim?.cancel()
        val from = touchAmt
        touchAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (target > from) 200L else 520L
            interpolator = DecelerateInterpolator()
            addUpdateListener { touchAmt = from + (target - from) * it.animatedFraction; invalidate() }
            start()
        }
    }

    // only watches the touches (the field and the buttons inside still get them untouched)
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (glowStrength > 0f) when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { glowX = e.x; glowY = e.y; lightTo(1f) }
            MotionEvent.ACTION_MOVE -> { glowX = e.x; glowY = e.y; invalidate() }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> lightTo(0f)
        }
        return super.dispatchTouchEvent(e)
    }

    override fun onDrawForeground(canvas: Canvas) {
        super.onDrawForeground(canvas)
        val sh = glowShader ?: return
        if (width <= 0 || height <= 0) return
        val r = min(cornerRadius, min(width, height) / 2f)
        glowBox.set(0f, 0f, width.toFloat(), height.toFloat())
        glowClip.rewind(); glowClip.addRoundRect(glowBox, r, r, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(glowClip)
        glowPaint.shader = sh
        // at rest: a faint light along the top edge; touched: a pool under the finger
        glowPaint.alpha = (255 * glowStrength * 0.5f * (1f - touchAmt)).toInt().coerceIn(0, 255)
        if (glowPaint.alpha > 0) { canvas.save(); canvas.translate(width / 2f, 0f); canvas.drawPaint(glowPaint); canvas.restore() }
        glowPaint.alpha = (255 * glowStrength * touchAmt).toInt().coerceIn(0, 255)
        if (glowPaint.alpha > 0) { canvas.translate(glowX, glowY); canvas.drawPaint(glowPaint) }
        canvas.restoreToCount(save)
    }

    override fun onAttachedToWindow() {
        if (backdropSource == null) backdropSource = src()
        refreshGlow()
        super.onAttachedToWindow()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(idle)
        touchAnim?.cancel(); touchAmt = 0f
        enableDynamicBackground = false
        super.onDetachedFromWindow()
    }

    /** Keep re-capturing the glass for [ms] (the content under it is moving or changing). */
    fun pulse(ms: Long = 400) {
        enableDynamicBackground = true
        removeCallbacks(idle)
        postDelayed(idle, ms)
    }
}
