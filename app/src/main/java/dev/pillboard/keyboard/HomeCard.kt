package dev.pillboard.keyboard

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * The card at the top of Home. Tap it and it turns over to your Glimkey card (@name); tap again and it turns back.
 * Pull it down and let go to open Typing Wrapped (the scratch card, then your week).
 * [hero] is the status row (icon, greeting, Active); the card supplies the surface around it.
 */
internal class HomeCard(
    private val act: Activity,
    private val ui: SettingsUi,
    hero: View,
    name: String,
    private val onPull: () -> Unit,
) : FrameLayout(act) {

    private val bold = ResourcesCompat.getFont(act, R.font.gsr_bold)
    private val medium = ResourcesCompat.getFont(act, R.font.gsr_medium)
    private val soft = SpringInterpolator(0.80f, 13f)
    private val anim = animationsOn(act)

    private val faces = FrameLayout(act)
    private val front = FrameLayout(act)
    private val back = GlimkeyCardView(act, name, ui.primary, ui.tertiary, ui.surface, ui.hairline, ui.onSurface, ui.onSurfaceVar, ui.night, bold, Metrics.BOX_RADIUS.toFloat())
    private val grab = View(act)
    private val cap = TextView(act)

    private var shown = 0                 // 0 = status face, 1 = Glimkey card
    private var busy = false              // mid-flip
    private var downX = 0f
    private var downY = 0f
    private var pulling = false
    private var armed = false
    private val slop = ViewConfiguration.get(act).scaledTouchSlop
    private val maxPull = 110.dp.toFloat()
    private val armAt = 54.dp.toFloat()

    init {
        minimumHeight = 168.dp
        isClickable = true
        contentDescription = "Glimkey card. Tap to turn it over, pull down for Typing Wrapped"
        faces.cameraDistance = 9000f * resources.displayMetrics.density

        front.background = GradientDrawable().apply { setColor(ui.surface); cornerRadius = ui.boxRadius }
        front.clipToOutline = true
        front.addView(hero, LayoutParams(-1, -2, Gravity.CENTER_VERTICAL).apply { setMargins(16.dp, 0, 16.dp, 0) })
        faces.addView(front, LayoutParams(-1, -1))

        back.elevation = 0f
        back.visibility = View.GONE
        faces.addView(back, LayoutParams(-1, -1))
        addView(faces, LayoutParams(-1, -1))

        cap.apply {
            text = IDLE; textSize = 12f; setTextColor(ColorUtils.setAlphaComponent(ui.onSurfaceVar, 0xCC)); typeface = medium
            gravity = Gravity.CENTER
        }
        addView(cap, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = 20.dp })
        grab.background = GradientDrawable().apply { cornerRadius = 4.dp.toFloat(); setColor(ColorUtils.setAlphaComponent(ui.onSurfaceVar, 0x66)) }
        addView(grab, LayoutParams(36.dp, 4.dp, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = 9.dp })
    }

    /**
     * FrameLayout only re-measures its match_parent children against its own final size when there are TWO or more of
     * them. [faces] is the only one here, so under a wrap_content parent it kept the height of the status row (~64dp)
     * while the card itself grew to [minimumHeight]: a short card, a gap below it, the caption floating, and the
     * Glimkey card squashed so its text overlapped. Measure [faces] to the card's final size ourselves.
     */
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        super.onMeasure(widthSpec, heightSpec)
        faces.measure(
            View.MeasureSpec.makeMeasureSpec(measuredWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(measuredHeight, View.MeasureSpec.EXACTLY),
        )
    }

    override fun performClick(): Boolean { flip(); return super.performClick() }

    // ---------------------------------------------------------------------------------------------------------
    // turn over
    // ---------------------------------------------------------------------------------------------------------
    fun flip() {
        if (busy || pulling) return
        busy = true
        val from = if (shown == 0) front else back
        val to = if (shown == 0) back else front
        val toBack = shown == 0
        fun done() {
            faces.rotationY = 0f; to.rotationY = 0f; from.rotationY = 0f
            from.visibility = View.GONE; to.visibility = View.VISIBLE
            faces.scaleX = 1f; faces.scaleY = 1f
            shown = if (toBack) 1 else 0
            cap.animate().alpha(if (shown == 0) 1f else 0f).setDuration(180).start()
            busy = false
        }
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        cap.animate().alpha(0f).setDuration(120).start()
        if (!anim) { done(); return }
        to.rotationY = 180f
        ValueAnimator.ofFloat(0f, 180f).apply {
            duration = 650; interpolator = PathInterpolator(0.3f, 0f, 0.1f, 1f)
            addUpdateListener {
                val r = it.animatedValue as Float
                faces.rotationY = r
                val past = r > 90f
                from.visibility = if (past) View.INVISIBLE else View.VISIBLE
                to.visibility = if (past) View.VISIBLE else View.INVISIBLE
                val s = 1f + 0.05f * sin(PI * (r / 180f)).toFloat()
                faces.scaleX = s; faces.scaleY = s
            }
            addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(a: Animator) { done() } })
            start()
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // pull down to open Wrapped
    // ---------------------------------------------------------------------------------------------------------
    private fun atTop(): Boolean {
        var p = parent
        while (p != null) { if (p is ScrollView) return p.scrollY <= 0; p = p.parent }
        return true
    }

    /** While the card is pulled it has to draw over the rows below it, past the edge of its own parent. */
    private fun lift(on: Boolean) {
        val top = parent as? ViewGroup ?: return
        top.clipChildren = !on
        (top.parent as? ViewGroup)?.clipChildren = !on
        top.translationZ = if (on) 8f else 0f
    }

    private fun setPull(dy: Float) {
        val p = maxPull * (1f - exp(-0.55f * dy.coerceAtLeast(0f) / maxPull))
        translationY = p
        grab.scaleX = 1f + 0.9f * (p / maxPull)
        val a = p >= armAt
        if (a != armed) {
            armed = a
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            cap.text = if (a) ARMED else IDLE
        }
    }

    private fun settle(open: Boolean) {
        pulling = false
        armed = false
        cap.text = IDLE
        grab.animate().scaleX(1f).setDuration(200).start()
        val end = Runnable { lift(false) }
        if (!anim) { translationY = 0f; end.run() }
        else animate().translationY(0f).setStartDelay(0).setDuration(soft.settleMs).setInterpolator(soft).withEndAction(end).start()
        if (open) onPull()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (busy) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX; downY = e.rawY; pulling = false
                animate().cancel()
                if (translationY != 0f) { translationY = 0f; lift(false) }       // caught while it was still springing back
                if (atTop()) parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = e.rawY - downY; val dx = e.rawX - downX
                if (!pulling) {
                    if (dy < -slop) parent?.requestDisallowInterceptTouchEvent(false)      // scrolling up: let the list have it
                    else if (dy > slop && dy > abs(dx) && atTop()) { pulling = true; lift(true) }
                }
                if (pulling) setPull(dy - slop)
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (pulling) settle(armed)
                else if (abs(e.rawX - downX) < slop && abs(e.rawY - downY) < slop) performClick()
            }
            MotionEvent.ACTION_CANCEL -> { parent?.requestDisallowInterceptTouchEvent(false); if (pulling) settle(false) }
        }
        return true
    }

    private companion object {
        const val IDLE = "Pull down for your Wrapped"
        const val ARMED = "Release to open Wrapped"
    }
}
