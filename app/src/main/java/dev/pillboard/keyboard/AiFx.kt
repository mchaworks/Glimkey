package dev.pillboard.keyboard

import android.animation.ValueAnimator
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.TextView
import androidx.core.graphics.ColorUtils

/** Looks and motion of the AI dock: bouncing dots while it thinks, a flowing reveal for the answer. */
internal class AiFx {
    private var loop: ValueAnimator? = null
    private var reveal: ValueAnimator? = null

    fun stop() {
        loop?.cancel(); loop = null
        reveal?.cancel(); reveal = null
    }

    fun thinking(dots: View) {
        loop?.cancel()
        loop = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
            addUpdateListener { (dots as? Dots)?.let { d -> d.phase = it.animatedValue as Float; d.invalidate() } }
            start()
        }
    }

    /** Three dots, blue to violet, rising one after another. */
    class Dots(c: android.content.Context) : View(c) {
        var phase = 0f
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val colors = intArrayOf(0xFF8FB0FF.toInt(), 0xFFA9A5FF.toInt(), 0xFFC99BFF.toInt())
        override fun onDraw(c: Canvas) {
            val r = height / 4f
            for (i in 0..2) {
                val up = maxOf(0f, kotlin.math.sin((phase - i * 0.15f) * 2 * Math.PI.toFloat()))
                p.color = colors[i]
                c.drawCircle(r + i * r * 3.5f, height - r - up * r * 1.6f, r, p)
            }
        }
    }

    /** The text slides up and fades in. */
    fun rise(v: View, to: Float) {
        v.animate().cancel()
        v.alpha = 0f; v.translationY = 10f * v.resources.displayMetrics.density
        v.animate().alpha(to).translationY(0f).setDuration(320).setInterpolator(DecelerateInterpolator(2f)).start()
    }

    /** Shows [full] from [from] on as a soft wave of letters. The layout is final from the start, so nothing jumps. */
    fun type(t: TextView, full: CharSequence, from: Int, color: Int) {
        val sb = SpannableStringBuilder(full)
        val tail = 14
        reveal = ValueAnimator.ofInt(from, full.length + tail).apply {
            duration = ((full.length - from) * 9L).coerceIn(250L, 1600L); interpolator = LinearInterpolator()
            addUpdateListener {
                val head = it.animatedValue as Int
                sb.getSpans(0, sb.length, Wave::class.java).forEach { s -> sb.removeSpan(s) }
                for (i in maxOf(from, head - tail) until minOf(head, sb.length)) {
                    sb.setSpan(Wave(ColorUtils.setAlphaComponent(color, 255 * (head - i) / (tail + 1))), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                if (head < sb.length) sb.setSpan(Wave(0), maxOf(from, head), sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                t.text = sb
            }
            start()
        }
    }

    private class Wave(c: Int) : ForegroundColorSpan(c)

    companion object {
        fun accent(radius: Float) = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF8FB0FF.toInt(), 0xFFC99BFF.toInt())).apply {
            cornerRadius = radius
        }

        /** Like [soft], with a smaller bottom-right corner so the question reads as said by the person. */
        fun softBubble(color: Int, alpha: Int, radius: Float, tail: Float) = GradientDrawable().apply {
            setColor(ColorUtils.setAlphaComponent(color, alpha))
            cornerRadii = floatArrayOf(radius, radius, radius, radius, tail, tail, radius, radius)
        }

        /** A faint fill of the text color, rounded: sits on any theme. */
        fun soft(color: Int, alpha: Int, radius: Float) = GradientDrawable().apply {
            setColor(ColorUtils.setAlphaComponent(color, alpha)); cornerRadius = radius
        }
    }
}
