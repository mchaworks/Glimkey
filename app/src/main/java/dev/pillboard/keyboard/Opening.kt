package dev.pillboard.keyboard

import android.animation.ValueAnimator
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import androidx.core.splashscreen.SplashScreenViewProvider
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * App opening, ported from Glimfiles: the system grows the icon into the splash (page colour + big logo), the splash holds
 * until the home is ready, then the logo shrinks and glides into the brand capsule (it ends up as the small mark beside
 * "Glimkey") while the splash dissolves and the content springs in top to bottom. Without a target (a sub-page) the logo
 * just blurs away.
 */
internal object Opening {
    /** Logo never leaves before this (no flash on fast starts) and never stays longer than MAX_MS (no stuck splash). */
    const val MIN_MS = 700L
    const val MAX_MS = 2500L
    /** Width of the glyph as a share of the splash drawable (drawable-nodpi/ic_splash.png: the glyph is 457 of 1152 px wide). */
    private const val SPLASH_GLYPH = 457f / 1152f
    private const val FLY_MS = 640L
    /** After arriving the splash mark keeps following the real mark (the capsule can still settle a few px) and only then hands over. */
    private const val TAIL_MS = 400L
    private val flyP = PathInterpolator(0.30f, 0f, 0.10f, 1f)
    private val flyS = PathInterpolator(0.30f, 0f, 0.10f, 1f)
    /** How far the arc bulges sideways, as a share of the start-to-target distance. */
    private const val BOW = 0.07f
    private val pop = SpringInterpolator(0.88f, 15f)

    fun play(p: SplashScreenViewProvider, content: List<View>, logo: View? = null, pill: View? = null) {
        if (!animationsOn(p.view.context)) { pill?.alpha = 1f; p.remove(); return }
        val icon = p.iconView
        val fly = logo != null && logo.isAttachedToWindow && logo.width > 0 && icon.width > 0
        if (fly) logo!!.alpha = 0f                  // the real mark appears the instant the splash logo lands on it

        // the content already sits under the splash: hide it, then let it arrive one piece after another
        content.forEachIndexed { i, v ->
            v.animate().cancel()
            v.alpha = 0f; v.translationY = 18.dp.toFloat(); v.scaleX = 0.97f; v.scaleY = 0.97f
            v.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(150L + i * 32L).setDuration(pop.settleMs).setInterpolator(pop).start()
        }

        // safety net: whatever happens to the animators (recreate, cancelled splash), the page ends fully visible and sharp
        p.view.postDelayed({
            content.forEach { v -> v.animate().cancel(); v.alpha = 1f; v.translationY = 0f; v.scaleX = 1f; v.scaleY = 1f; if (Build.VERSION.SDK_INT >= 31) v.setRenderEffect(null) }
            pill?.alpha = 1f
            logo?.alpha = 1f
        }, 1400)

        if (fly) { flyInto(p, logo!!, pill); return }
        pill?.animate()?.alpha(1f)?.setDuration(240)?.start()

        // logo: blur + swell + fade
        var last = -1f
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 340; interpolator = BlurTextTokens.outEase
            addUpdateListener {
                val k = it.animatedValue as Float
                icon.alpha = 1f - k; icon.scaleX = 1f + 0.14f * k; icon.scaleY = 1f + 0.14f * k
                if (Build.VERSION.SDK_INT >= 31) {
                    val r = (26.dp * k / 2f).toInt() * 2f
                    if (r != last) { last = r; icon.setRenderEffect(if (r > 0.5f) RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP) else null) }
                }
            }
            start()
        }
        // the splash background dissolves a beat later, so the logo is already going when the page shows through
        p.view.animate().alpha(0f).setStartDelay(140).setDuration(280).setInterpolator(BlurTextTokens.outEase).withEndAction { p.remove() }.start()
    }

    /**
     * The splash logo shrinks to the size of [logo] and swings onto it along an arc while the splash background fades out underneath.
     * While it moves it is blurred along its own velocity (wide on the axis it travels fastest on, sharp again when it lands).
     * [pill] is the glass capsule the real mark lives in: it fades in while the mark is still on its way.
     */
    private fun flyInto(p: SplashScreenViewProvider, logo: View, pill: View?) {
        val icon = p.iconView
        // The system draws the splash drawable 288dp wide, centred on the icon view, whatever size the view itself reports.
        val drawn = 288.dp.toFloat()
        val pivX = icon.width / 2f
        val pivY = icon.height / 2f                  // the glyph is centred in the drawable
        icon.pivotX = pivX; icon.pivotY = pivY
        val srcW = drawn * SPLASH_GLYPH
        val at = IntArray(2); icon.getLocationInWindow(at)
        val sx = at[0] + pivX; val sy = at[1] + pivY
        val bg = p.view.background?.mutate()
        val loc = IntArray(2)
        val dp = 1.dp.toFloat()

        if (pill != null) {
            pill.animate().cancel()
            pill.animate().alpha(1f).setStartDelay(260).setDuration(240).setInterpolator(BlurTextTokens.outEase).start()
            (pill as? GlassBar)?.pulse(1400)
        }

        var px = sx; var py = sy; var pt = 0L
        var lastRx = -1f; var lastRy = -1f
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = FLY_MS + TAIL_MS; interpolator = LinearInterpolator()
            addUpdateListener {
                val tf = it.animatedFraction * (FLY_MS + TAIL_MS) / FLY_MS      // > 1 during the tail
                val t = tf.coerceAtMost(1f)
                logo.getLocationInWindow(loc)                       // read every frame: the capsule itself may still be arriving
                val tx = loc[0] + logo.width / 2f; val ty = loc[1] + logo.height / 2f
                val e = flyP.getInterpolation(t)
                val dx = tx - sx; val dy = ty - sy
                val len = kotlin.math.sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
                var nx = dy / len; var ny = -dx / len
                if (nx * dx < 0f) { nx = -nx; ny = -ny }
                val bow = sin(PI * e).toFloat() * len * BOW
                val x = sx + dx * e + nx * bow
                val y = sy + dy * e + ny * bow
                val sc = 1f + (logo.width / srcW - 1f) * flyS.getInterpolation(t)
                icon.scaleX = sc; icon.scaleY = sc; icon.translationX = x - sx; icon.translationY = y - sy

                val now = it.currentPlayTime
                val dt = (now - pt).coerceAtLeast(1L)
                val vx = abs(x - px) / dt * 16.7f / dp; val vy = abs(y - py) / dt * 16.7f / dp
                px = x; py = y; pt = now

                val bell = sin(PI * t).toFloat()
                icon.alpha = 1f - 0.35f * bell
                if (Build.VERSION.SDK_INT >= 31) {
                    val rx = ((vx * 0.55f).coerceAtMost(13f) + 2.5f * bell) * dp
                    val ry = ((vy * 0.55f).coerceAtMost(13f) + 2.5f * bell) * dp
                    val qx = (rx / 0.5f).toInt() * 0.5f; val qy = (ry / 0.5f).toInt() * 0.5f
                    if (qx != lastRx || qy != lastRy) {
                        lastRx = qx; lastRy = qy
                        icon.setRenderEffect(if (qx > 0.5f || qy > 0.5f) RenderEffect.createBlurEffect(maxOf(qx, 0.01f), maxOf(qy, 0.01f), Shader.TileMode.DECAL) else null)
                    }
                }
                // background dissolves over the first half of the flight
                val f = flyS.getInterpolation((t / 0.55f).coerceIn(0f, 1f))
                if (bg != null) bg.alpha = ((1f - f) * 255).toInt() else p.view.alpha = 1f - f
                // hand over to the real mark in the last stretch: both are at the same spot, so there is no pop
                logo.alpha = ((tf - 1.1f) / 0.3f).coerceIn(0f, 1f)
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) {
                    logo.alpha = 1f
                    if (Build.VERSION.SDK_INT >= 31) icon.setRenderEffect(null)
                    p.remove()
                }
            })
            start()
        }
    }
}
