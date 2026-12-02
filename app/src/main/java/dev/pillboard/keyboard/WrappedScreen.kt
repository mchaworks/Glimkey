package dev.pillboard.keyboard

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ArgbEvaluator
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import androidx.core.widget.TextViewCompat
import java.io.File
import androidx.core.graphics.ColorUtils
import java.util.Locale
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Typing Wrapped: a full-screen layer over Settings. A Glimkey card (your @name) arrives, flips over to a scratch voucher,
 * the foil comes off, a barcode is scanned: it fails until you have used Glimkey for a week ([Wrapped.ready]) and is
 * verified after. Then the week plays as stories (tap right / left, hold to pause), like a year-end recap.
 * Counts only, from [TypingStats]; nothing leaves the device unless you press Share.
 */
internal class WrappedScreen(
    private val act: Activity,
    private val ui: SettingsUi,
    private val onStoryStart: () -> Unit,
    debug: Boolean = false,
    private val onClose: () -> Unit,
) : FrameLayout(act) {

    private val bold = ResourcesCompat.getFont(act, R.font.gsr_bold)
    private val medium = ResourcesCompat.getFont(act, R.font.gsr_medium)
    private val soft = SpringInterpolator(0.80f, 13f)
    private val bouncy = SpringInterpolator(0.55f, 24f)
    private val anim = animationsOn(act)
    private val name = Profile.name(act).ifEmpty { "you" }
    /** Hidden test mode: hold the Glimkey logo on the card. Skips the one-week wait and uses demo numbers when there is too little typing. */
    private var debug = debug
    private val real = Wrapped.pick(act)
    private val realOk = TypingStats.enabled(act) && real.w.keys >= 50
    private val demo by lazy { demoPick(real.w.start) }
    private val ready get() = debug || Wrapped.ready(act)
    private val pk get() = if (debug && !realOk) demo else real
    private val rangeText = Wrapped.range(pk.w)
    private val hasData get() = debug || realOk
    private val live = ArrayList<Animator>()

    private val backdrop = SetupBackdrop(act, ui.primary, ui.tertiary, ui.secondaryContainer, ui.pageBg, ui.night)
    private val cardLayer = FrameLayout(act)
    private val cardBox = FrameLayout(act)
    private val front = GlimkeyCardView(act, name, ui.primary, ui.tertiary, ui.surface, ui.hairline, ui.onSurface, ui.onSurfaceVar, ui.night, bold)
    private val voucher = Voucher()
    private val titleTv = TextView(act)
    private val hint = TextView(act)
    private val okBtn = ui.button("Okay", true) { leave() }
    private val closeBtn = TextView(act)
    private var story: Story? = null
    private var autoHold = false
    private var flipped = false
    private var inTop = 0
    private var inBottom = 0

    init {
        isClickable = true
        setBackgroundColor(ui.pageBg)
        addView(backdrop, LayoutParams(-1, -1))
        cardLayer.clipChildren = false
        addView(cardLayer, LayoutParams(-1, -1))

        titleTv.apply {
            text = if (debug) "Typing Wrapped · DEBUG" else "Typing Wrapped"; textSize = 15f; setTextColor(ui.onSurfaceVar); typeface = bold; letterSpacing = 0.12f; alpha = 0f
        }
        cardLayer.addView(titleTv, LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = 40.dp })

        val sw = resources.displayMetrics.widthPixels
        val cw = min(sw - 48.dp, 360.dp)
        val ch = (cw / 1.38f).toInt()
        cardBox.clipChildren = false; cardBox.clipToPadding = false
        cardBox.cameraDistance = 9000f * resources.displayMetrics.density
        cardBox.addView(front, LayoutParams(-1, -1))
        voucher.visibility = View.INVISIBLE; voucher.rotationY = 180f
        cardBox.addView(voucher, LayoutParams(-1, -1))
        cardBox.alpha = 0f
        cardBox.setOnClickListener { flip() }
        // hold the Glimkey logo (top left of the card) to switch the debug mode on or off
        var tx = 0f; var ty = 0f
        front.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { tx = e.x; ty = e.y; autoHold = true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> autoHold = false
            }
            false
        }
        front.setOnClickListener { flip() }
        front.setOnLongClickListener {
            if (flipped || tx > 150.dp || ty > 64.dp) false else { toggleDebug(); true }
        }
        cardLayer.addView(cardBox, LayoutParams(cw, ch, Gravity.CENTER))

        hint.apply { text = "Your Glimkey card"; textSize = 15f; setTextColor(ui.onSurfaceVar); typeface = medium; gravity = Gravity.CENTER; alpha = 0f; setPadding(32.dp, 0, 32.dp, 0); setLineSpacing(0f, 1.15f) }
        cardLayer.addView(hint, LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = 96.dp })

        okBtn.alpha = 0f; okBtn.visibility = View.GONE
        cardLayer.addView(okBtn, LayoutParams(-1, 56.dp, Gravity.BOTTOM).apply { setMargins(20.dp, 0, 20.dp, 16.dp) })

        closeBtn.apply {
            text = "✕"; textSize = 16f; setTextColor(ui.onSurface); gravity = Gravity.CENTER; typeface = bold
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ui.surface); setStroke(1.dp, ui.hairline) }
            contentDescription = "Close"
            setOnClickListener { leave() }
        }
        addView(closeBtn, LayoutParams(40.dp, 40.dp, Gravity.TOP or Gravity.END).apply { topMargin = 12.dp; marginEnd = 16.dp })

        voucher.onResult = { ok -> verdict(ok) }
    }

    fun setInsets(top: Int, bottom: Int) {
        inTop = top; inBottom = bottom
        (titleTv.layoutParams as LayoutParams).topMargin = top + 44.dp
        (hint.layoutParams as LayoutParams).bottomMargin = bottom + 96.dp
        (okBtn.layoutParams as LayoutParams).bottomMargin = bottom + 16.dp
        (closeBtn.layoutParams as LayoutParams).topMargin = top + 12.dp
        story?.applyInsets()
        requestLayout()
    }

    /** Back: the layer closes, whichever step it is on. */
    fun back(): Boolean { leave(); return true }

    /** Closing: a quick breath, played fast so it ends before the layer has faded out. */
    private fun leave() {
        WrappedSound.ambient(act, 0f, 200L)      // the pad goes with the layer
        if (anim) WrappedSound.play(act, WrappedSound.Cue.SWISH, 1.8f, 0.8f)
        onClose()
    }

    fun start() {
        backdrop.moveTo(3)
        WrappedSound.begin()
        WrappedSound.play(act, WrappedSound.Cue.INTRO)
        if (anim) {      // the title and the hint settle in, each with a tiny tap
            postDelayed({ WrappedSound.play(act, WrappedSound.Cue.RISE, 0.9f) }, 120L)
            postDelayed({ WrappedSound.play(act, WrappedSound.Cue.RISE, 1.12f) }, 720L)
        }
        fun rise(v: View, delay: Long, dy: Float) {
            if (!anim) { v.alpha = 1f; return }
            v.translationY = dy
            v.animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(soft.settleMs).setInterpolator(soft).start()
        }
        rise(titleTv, 100, 14.dp.toFloat())
        rise(hint, 700, 14.dp.toFloat())
        if (anim) { cardBox.rotation = -5f; cardBox.scaleX = 0.92f; cardBox.scaleY = 0.92f; cardBox.animate().rotation(0f).scaleX(1f).scaleY(1f).setStartDelay(150).setDuration(soft.settleMs).setInterpolator(soft).start() }
        rise(cardBox, 150, 110.dp.toFloat())
        front.play()
        if (anim) postDelayed({ WrappedSound.play(act, WrappedSound.Cue.CHECK) }, 250L)      // the ring and tick draw after the same 250 ms
        postDelayed({ autoFlip() }, if (anim) 1900L else 400L)
    }

    /** The card turns over by itself, unless a finger is still on it (holding the logo). */
    private fun autoFlip() {
        if (flipped) return
        if (autoHold) postDelayed({ autoFlip() }, 300L) else flip()
    }

    private fun toggleDebug() {
        debug = !debug
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        titleTv.text = if (debug) "Typing Wrapped · DEBUG" else "Typing Wrapped"
        swapHint(if (debug) "Debug on. The week check is skipped" else "Your Glimkey card")
    }

    private fun swapHint(t: String) {
        if (!anim) { hint.text = t; return }
        WrappedSound.play(act, WrappedSound.Cue.RISE, 1.3f, 0.8f)
        hint.animate().alpha(0f).setStartDelay(0).setDuration(140).withEndAction {
            hint.text = t
            hint.animate().alpha(1f).setDuration(260).start()
        }.start()
    }

    private fun flip() {
        if (flipped) return
        flipped = true
        WrappedSound.play(act, WrappedSound.Cue.FLIP)
        swapHint("Scratch the foil to verify your week")
        fun done() {
            cardBox.rotationY = 0f; voucher.rotationY = 0f
            front.visibility = View.GONE; voucher.visibility = View.VISIBLE
            cardBox.scaleX = 1f; cardBox.scaleY = 1f
            voucher.armed = true
        }
        if (!anim) { done(); return }
        ValueAnimator.ofFloat(0f, 180f).apply {
            duration = 950; interpolator = PathInterpolator(0.3f, 0f, 0.1f, 1f)
            addUpdateListener {
                val r = it.animatedValue as Float
                cardBox.rotationY = r
                val back = r > 90f
                front.visibility = if (back) View.INVISIBLE else View.VISIBLE
                voucher.visibility = if (back) View.VISIBLE else View.INVISIBLE
                val s = 1f + 0.06f * sin(PI * (r / 180f)).toFloat()
                cardBox.scaleX = s; cardBox.scaleY = s
            }
            addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(a: Animator) { done() } })
            start()
        }
    }

    private fun verdict(ok: Boolean) {
        if (ok) {
            swapHint("Verified. Here is your week")
            postDelayed({ startStory() }, if (anim) 1700L else 300L)
        } else {
            val left = Wrapped.daysLeft(act)
            swapHint("Wrapped unlocks after a week with Glimkey.\nCome back in $left ${if (left == 1) "day" else "days"}.")
            okBtn.visibility = View.VISIBLE
            okBtn.animate().alpha(1f).setStartDelay(500).setDuration(300).start()
            if (anim) postDelayed({ WrappedSound.play(act, WrappedSound.Cue.RISE, 1.0f) }, 560L)
        }
    }

    private fun startStory() {
        if (story != null) return
        val s = Story()
        story = s
        s.alpha = 0f
        addView(s, childCount - 1, LayoutParams(-1, -1))      // under the close button
        s.applyInsets()
        onStoryStart()
        if (anim) WrappedSound.play(act, WrappedSound.Cue.SWISH, 0.9f)      // the card gives way to the story
        s.animate().alpha(1f).setDuration(if (anim) 450 else 0).withEndAction {
            cardLayer.visibility = View.GONE; backdrop.visibility = View.GONE
        }.start()
        s.post { s.begin() }
    }

    override fun onDetachedFromWindow() { live.forEach { it.cancel() }; WrappedSound.release(); super.onDetachedFromWindow() }

    // =============================================================================================================
    // The scratch voucher: foil over a barcode panel. Scratch about half of it and the rest comes off by itself.
    // =============================================================================================================
    private inner class Voucher : View(act) {
        private val d = resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val panel = RectF()
        private val inner = RectF()
        private var foil: Bitmap? = null
        private var fc: Canvas? = null
        private val erase = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; strokeWidth = 40f * d
        }
        private val bars = ArrayList<FloatArray>()
        private var code = ""
        private var lx = 0f
        private var ly = 0f
        private var moves = 0
        private var lastTick = 0L
        private var foilA = 1f
        private var revealed = false
        private var scanX = -1f
        private var verdictState = 0          // 0 pending, 1 verified, 2 failed
        private var stamp = 0f
        private var flash = 0f
        var armed = false
        var onResult: ((Boolean) -> Unit)? = null

        init {
            elevation = 6f * d
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, 22f * d) }
            }
            clipToOutline = true
            contentDescription = "Scratch card"
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            val pad = 16f * d
            panel.set(pad, h * 0.45f, w - pad, h - 34f * d)
            inner.set(panel.left + 18f * d, panel.top + 16f * d, panel.right - 18f * d, panel.bottom - 16f * d)
            val bw = panel.width().toInt().coerceAtLeast(1); val bh = panel.height().toInt().coerceAtLeast(1)
            foil?.recycle()
            foil = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).also { fc = Canvas(it) }
            drawFoil(); grid.fill(false); covered = 0; hinted = false
            // the barcode is the same for the same name and week
            val seed = name.hashCode().toLong() * 31L + pk.w.start.time / 86_400_000L
            val rnd = Random(seed)
            bars.clear()
            var u = 0
            val total = 92
            while (u < total) {
                val gap = 1 + rnd.nextInt(2); val wd = 1 + rnd.nextInt(3)
                u += gap
                if (u + wd > total) break
                bars.add(floatArrayOf(u / total.toFloat(), (u + wd) / total.toFloat()))
                u += wd
            }
            code = "GK-" + String.format(Locale.US, "%06d", abs(seed % 1_000_000L))
        }

        private fun drawFoil() {
            val b = foil ?: return; val cv = fc ?: return
            val w = b.width.toFloat(); val h = b.height.toFloat()
            b.eraseColor(Color.TRANSPARENT)
            val q = Paint(Paint.ANTI_ALIAS_FLAG)
            q.color = if (ui.night) 0xFF3A3A3E.toInt() else 0xFFCFD1D6.toInt()
            cv.drawRoundRect(0f, 0f, w, h, 14f * d, 14f * d, q)
            q.style = Paint.Style.STROKE; q.strokeWidth = 1.5f * d; q.color = 0x1AFFFFFF
            var x = -h
            while (x < w) { cv.drawLine(x, h, x + h, 0f, q); x += 12f * d }
            q.style = Paint.Style.FILL; q.color = ui.onSurfaceVar; q.textAlign = Paint.Align.CENTER; q.typeface = bold; q.letterSpacing = 0.18f
            q.textSize = 14f * d
            cv.drawText("SCRATCH", w / 2f, h / 2f + 5f * d, q)
        }

        private val gx = 24
        private val gy = 10
        private val grid = BooleanArray(gx * gy)
        private var covered = 0
        private var hinted = false

        private fun mark(x: Float, y: Float) {
            val b = foil ?: return
            val r = erase.strokeWidth / 2f
            for (i in 0 until gx) for (j in 0 until gy) {
                if (grid[i * gy + j]) continue
                val dx = (i + 0.5f) / gx * b.width - x; val dy = (j + 0.5f) / gy * b.height - y
                if (dx * dx + dy * dy < r * r) { grid[i * gy + j] = true; covered++ }
            }
        }

        private fun markLine(x0: Float, y0: Float, x1: Float, y1: Float) {
            val n = max(1, (kotlin.math.hypot(x1 - x0, y1 - y0) / (erase.strokeWidth * 0.4f)).toInt())
            for (k in 0..n) mark(x0 + (x1 - x0) * k / n, y0 + (y1 - y0) * k / n)
        }

        private fun coverage() = covered / (gx * gy).toFloat()

        private var grain = 0
        /** A grain of foil, a little higher the more is scratched away; two samples, alternated, so it never sounds like a loop. */
        private fun scratchSound() {
            grain++
            val cue = if (grain % 2 == 0) WrappedSound.Cue.SCRATCH1 else WrappedSound.Cue.SCRATCH2
            WrappedSound.play(act, cue, 0.85f + coverage() * 0.55f + (grain % 3) * 0.04f)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val cv = fc ?: return false
            if (!armed || revealed) return false
            val x = e.x - panel.left; val y = e.y - panel.top
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); lx = x; ly = y; cv.drawLine(x, y, x + 0.1f, y, erase); mark(x, y); invalidate(); scratchSound() }
                MotionEvent.ACTION_MOVE -> {
                    cv.drawLine(lx, ly, x, y, erase); markLine(lx, ly, x, y); lx = x; ly = y; invalidate()
                    val now = e.eventTime
                    if (now - lastTick > 80) { lastTick = now; performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); scratchSound() }
                    if (!hinted && coverage() > 0.45f) { hinted = true; swapHint("Lift your finger to scan") }
                }
                // the scan only starts once the finger is up: nothing moves under it while it scratches
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (coverage() > 0.45f) reveal()
            }
            return true
        }

        private fun reveal() {
            if (revealed) return
            revealed = true
            WrappedSound.play(act, WrappedSound.Cue.FOIL)
            if (!anim) { foilA = 0f; scan(); return }
            ValueAnimator.ofFloat(1f, 0f).apply {
                duration = 340
                addUpdateListener { foilA = it.animatedValue as Float; invalidate() }
                addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(a: Animator) { foilA = 0f; scan() } })
                start()
            }
        }

        private fun scan() {
            if (!anim) { finish(); return }
            WrappedSound.play(act, WrappedSound.Cue.SCAN)       // its glide follows the light across the card
            ValueAnimator.ofFloat(0f, 1f, 0f, 1f).apply {
                duration = 2000; interpolator = LinearInterpolator()
                addUpdateListener { scanX = it.animatedValue as Float; invalidate() }
                addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(a: Animator) { finish() } })
                start()
            }
        }

        private fun finish() {
            scanX = -1f
            val ok = ready
            verdictState = if (ok) 1 else 2
            val kind = if (Build.VERSION.SDK_INT >= 30) (if (ok) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.REJECT) else HapticFeedbackConstants.LONG_PRESS
            performHapticFeedback(kind)
            WrappedSound.play(act, if (ok) WrappedSound.Cue.OK else WrappedSound.Cue.NO)
            if (!anim) { stamp = 1f; invalidate(); onResult?.invoke(ok); return }
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = soft.settleMs; interpolator = soft
                addUpdateListener { stamp = it.animatedValue as Float; invalidate() }
                start()
            }
            if (!ok) {
                ObjectAnimator.ofFloat(this, View.TRANSLATION_X, 0f, -16f * d, 16f * d, -12f * d, 12f * d, -6f * d, 6f * d, 0f).setDuration(520).start()
            }
            onResult?.invoke(ok)
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat(); val pad = 16f * d
            p.reset(); p.isAntiAlias = true
            p.color = ui.surface; c.drawRect(0f, 0f, w, h, p)
            p.typeface = bold; p.textSize = 11f * d; p.letterSpacing = 0.2f; p.color = ui.onSurfaceVar
            p.textAlign = Paint.Align.LEFT; c.drawText("GLIMKEY WRAPPED", pad + 4f * d, pad + 14f * d, p)
            p.textAlign = Paint.Align.RIGHT; c.drawText(rangeText.uppercase(), w - pad - 4f * d, pad + 14f * d, p)
            p.letterSpacing = 0f; p.textAlign = Paint.Align.LEFT; p.color = ui.onSurface
            var size = 30f * d; p.textSize = size
            val full = p.measureText("@$name"); val maxW = w - pad * 2 - 8f * d
            if (full > maxW) { size *= maxW / full; p.textSize = size }
            c.drawText("@$name", pad + 4f * d, pad + 14f * d + 14f * d + size, p)
            // the panel with the barcode: flat, hairline
            p.color = ui.pageBg; c.drawRoundRect(panel, 14f * d, 14f * d, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 1f * d; p.color = ui.hairline; c.drawRoundRect(panel, 14f * d, 14f * d, p)
            p.style = Paint.Style.FILL
            val settle = if (verdictState != 0) stamp.coerceIn(0f, 1f) else 0f
            p.color = ColorUtils.setAlphaComponent(ui.onSurface, (255 * (1f - 0.88f * settle)).toInt())
            val bt = inner.top; val bb = inner.bottom - 14f * d
            for (b in bars) c.drawRect(inner.left + b[0] * inner.width(), bt, inner.left + b[1] * inner.width(), bb, p)
            p.typeface = Typeface.MONOSPACE; p.textSize = 10f * d; p.textAlign = Paint.Align.CENTER; p.letterSpacing = 0.12f; p.color = ui.onSurfaceVar
            c.drawText(code, panel.centerX(), panel.bottom - 8f * d, p)
            p.letterSpacing = 0f
            val fb = foil
            if (fb != null && foilA > 0f) {
                val q = Paint(Paint.ANTI_ALIAS_FLAG); q.alpha = (foilA * 255).toInt()
                c.drawBitmap(fb, panel.left, panel.top, q)
            }
            if (scanX >= 0f) {
                val x = inner.left + scanX * inner.width()
                p.color = ui.onSurface; c.drawRect(x - 1f * d, panel.top + 6f * d, x + 1f * d, panel.bottom - 6f * d, p)
            }
            if (verdictState != 0 && stamp > 0f) drawStatus(c)
        }

        private fun drawStatus(c: Canvas) {
            val ok = verdictState == 1
            val a = (255 * stamp.coerceIn(0f, 1f)).toInt()
            val cx = panel.centerX(); val cy = panel.centerY()
            p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER; p.letterSpacing = 0f
            p.typeface = bold; p.textSize = 20f * d; p.color = ColorUtils.setAlphaComponent(ui.onSurface, a)
            c.drawText(if (ok) "✓  Verified" else "Not yet", cx, cy + (if (ok) 7f else -2f) * d, p)
            if (!ok) {
                val left = Wrapped.daysLeft(act)
                p.typeface = medium; p.textSize = 13f * d; p.color = ColorUtils.setAlphaComponent(ui.onSurfaceVar, a)
                c.drawText("scan failed · $left ${if (left == 1) "day" else "days"} to go", cx, cy + 18f * d, p)
            }
        }

        override fun onDetachedFromWindow() { foil?.recycle(); foil = null; fc = null; super.onDetachedFromWindow() }
    }

    // =============================================================================================================
    // The story
    // =============================================================================================================
    private class Built(val root: View, val kids: List<View>, val play: () -> Unit = {})
    private class Slide(val color: Int, val build: () -> Built)

    private inner class Story : FrameLayout(act) {
        private val slides = ArrayList<Slide>()
        private val ambient = Ambient(act)
        private val host = FrameLayout(act)
        private val seg: Segments
        private val touch = View(act)
        private val endRow = LinearLayout(act)
        private var idx = -1
        private var curBg = 0
        private var bgAnim: ValueAnimator? = null
        private var tick: ValueAnimator? = null
        private var downAt = 0L
        private var held = false
        private val holdSound = Runnable { held = true; WrappedSound.play(act, WrappedSound.Cue.HOLD) }
        private val dur = 5200L

        init {
            storyInk = ui.onSurface
            val a = Wrapped.achievements(act)           // before the slides, so the NEW marks are read once, here
            if (!hasData) slides += Slide(0) { sEmpty() }
            else {
                slides += Slide(0) { sIntro() }
                slides += Slide(1) { sKeys() }
                slides += Slide(2) { sWords() }
                slides += Slide(3) { sSpeed() }
                slides += Slide(4) { sDays() }
                slides += Slide(5) { sHours() }
                if (pk.w.letters.any { it > 0 }) slides += Slide(6) { sLetters() }
                slides += Slide(7) { sClean() }
                slides += Slide(8) { sAch(a) }
                slides += Slide(9) { sSummary() }
            }
            seg = Segments(act, slides.size)
            addView(ambient, LayoutParams(-1, -1))
            addView(host, LayoutParams(-1, -1))
            touch.setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downAt = e.eventTime; tick?.pause(); host.animate().scaleX(0.985f).scaleY(0.985f).setDuration(150).start()
                        held = false; host.removeCallbacks(holdSound); if (anim) host.postDelayed(holdSound, 240L)      // only a real hold makes a sound, a tap does not
                    }
                    MotionEvent.ACTION_UP -> {
                        host.removeCallbacks(holdSound)
                        host.animate().scaleX(1f).scaleY(1f).setDuration(220).start()
                        tick?.resume()
                        if (held) { held = false; WrappedSound.play(act, WrappedSound.Cue.HOLD, 1.4f, 0.8f) }
                        if (e.eventTime - downAt < 240) { if (e.x < v.width * 0.3f) prev() else next() }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        host.removeCallbacks(holdSound)
                        host.animate().scaleX(1f).scaleY(1f).setDuration(220).start(); tick?.resume()
                        if (held) { held = false; WrappedSound.play(act, WrappedSound.Cue.HOLD, 1.4f, 0.8f) }
                    }
                }
                true
            }
            addView(touch, LayoutParams(-1, -1))
            addView(seg, LayoutParams(-1, 3.dp, Gravity.TOP).apply { setMargins(16.dp, 12.dp, 16.dp, 0) })
            endRow.orientation = LinearLayout.HORIZONTAL; endRow.alpha = 0f; endRow.visibility = View.INVISIBLE
            if (hasData) endRow.addView(pill("Share", true) { shareCard() }, LinearLayout.LayoutParams(0, 52.dp, 1f).apply { marginEnd = 10.dp })
            endRow.addView(pill("Done", false) { leave() }, LinearLayout.LayoutParams(0, 52.dp, 1f))
            addView(endRow, LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(20.dp, 0, 20.dp, 16.dp) })
        }

        fun applyInsets() {
            (seg.layoutParams as LayoutParams).topMargin = inTop + 12.dp
            (endRow.layoutParams as LayoutParams).bottomMargin = inBottom + 16.dp
            host.setPadding(0, inTop + 64.dp, 0, inBottom + 24.dp)
            seg.requestLayout()
        }

        fun begin() { show(0, 1) }

        private fun next() { if (idx < slides.size - 1) show(idx + 1, 1) }
        private fun prev() { if (idx > 0) show(idx - 1, -1) else show(0, -1) }

        private fun show(i: Int, dir: Int) {
            if (i !in slides.indices) return
            tick?.cancel(); live.forEach { it.cancel() }; live.clear()
            val old = if (host.childCount > 0) host.getChildAt(host.childCount - 1) else null
            idx = i
            val s = slides[i]
            if (curBg == 0) { curBg = ui.pageBg; setBackgroundColor(curBg) }
            val b = s.build()
            host.addView(b.root, LayoutParams(-1, -1))
            if (old != null) {
                if (!anim) host.removeView(old)
                else old.animate().alpha(0f).scaleX(0.96f).scaleY(0.96f).translationX(-dir * 28.dp.toFloat()).setDuration(220).withEndAction { host.removeView(old) }.start()
            }
            if (anim) b.kids.forEachIndexed { k, v ->
                v.alpha = 0f; v.translationY = 26.dp.toFloat()
                v.animate().alpha(1f).translationY(0f).setStartDelay(160L + k * 90L).setDuration(soft.settleMs).setInterpolator(soft).start()
                // each line settles with its own tiny tap, a little higher than the one before
                host.postDelayed({ if (idx == i) WrappedSound.play(act, WrappedSound.Cue.RISE, 0.85f + 0.07f * k) }, 160L + k * 90L)
            }
            if (anim && old != null) WrappedSound.play(act, WrappedSound.Cue.SWISH, if (dir > 0) 1f else 0.8f)
            b.play()
            // one pluck per slide, a step higher each time; the last slide resolves
            if (i == slides.size - 1 && slides.size > 1) WrappedSound.play(act, WrappedSound.Cue.END)
            else WrappedSound.play(act, WrappedSound.Cue.SLIDE, WrappedSound.slideRate(i))
            seg.set(i, 0f)
            val last = i == slides.size - 1
            // the pad rises under the first slide and sinks away on the last, so the closing arpeggio settles into silence
            if (slides.size > 1) { if (last) WrappedSound.ambient(act, 0f, 3600L) else WrappedSound.ambient(act, 1f, if (old == null) 1800L else 900L) }
            if (last) {
                seg.set(i, 1f); endRow.visibility = View.VISIBLE; endRow.animate().alpha(1f).setStartDelay(500).setDuration(300).start()
                if (anim) host.postDelayed({ if (idx == i) WrappedSound.play(act, WrappedSound.Cue.RISE, 1.25f) }, 560L)
            }
            else {
                endRow.animate().cancel(); endRow.alpha = 0f; endRow.visibility = View.INVISIBLE
                if (anim) startTick()
            }
            if (slides.size == 1) { endRow.visibility = View.VISIBLE; endRow.alpha = 1f }
        }

        private fun startTick() {
            tick = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = dur; interpolator = LinearInterpolator()
                addUpdateListener { seg.set(idx, it.animatedValue as Float) }
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(a: Animator) { cancelled = true }
                    override fun onAnimationEnd(a: Animator) { if (!cancelled) next() }
                })
                start()
            }
        }

        // ---------- share as a picture (story size, 1080 x 1920) ----------
        private fun renderShare(): File {
            val w = 1080; val h = 1920
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.drawColor(ui.pageBg)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.style = Paint.Style.STROKE; p.strokeWidth = 3f; p.color = ColorUtils.setAlphaComponent(ui.onSurface, 0x1C)
            c.drawCircle(w * 0.12f, h * 0.10f, w * 0.60f, p)
            c.drawCircle(w * 0.98f, h * 0.48f, w * 0.48f, p)
            c.drawCircle(w * 0.40f, h * 0.95f, w * 0.55f, p)
            // the card is laid out at about phone size and drawn bigger, so its text stays sharp
            val k = 1.3f; val side = 88
            val card = summaryCard()
            card.measure(View.MeasureSpec.makeMeasureSpec(((w - 2 * side) / k).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            card.layout(0, 0, card.measuredWidth, card.measuredHeight)
            val top = (h - card.measuredHeight * k) / 2f - 60f
            c.save(); c.translate(side.toFloat(), top); c.scale(k, k); card.draw(c); c.restore()
            p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER
            p.typeface = bold; p.textSize = 54f; p.letterSpacing = 0.02f; p.color = ui.onSurface
            c.drawText("Glimkey", w / 2f, h - 200f, p)
            p.typeface = medium; p.textSize = 30f; p.letterSpacing = 0f; p.color = ui.onSurfaceVar
            c.drawText("github.com/mchaworks/Glimkey", w / 2f, h - 150f, p)
            val dir = File(act.cacheDir, "wrapped").apply { mkdirs() }
            val f = File(dir, "glimkey-wrapped.png")
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
            return f
        }

        private fun shareCard() {
            val file = try { renderShare() } catch (e: Throwable) { null }
            val send = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, Wrapped.shareText(act))
            if (file != null) {
                val uri = FileProvider.getUriForFile(act, "${act.packageName}.update", file)
                send.setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).clipData = ClipData.newRawUri("", uri)
            } else send.setType("text/plain")
            act.startActivity(Intent.createChooser(send, "Share your week"))
        }

        // ---------- small builders ----------
        private fun tv(t: String, sp: Float, a: Float = 1f, b: Boolean = false, top: Int = 0): TextView = TextView(act).apply {
            text = t; textSize = sp; includeFontPadding = false
            setTextColor(ColorUtils.setAlphaComponent(ui.onSurface, (a * 255).toInt()))
            typeface = if (b) bold else medium
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = top }
        }

        private fun kicker(t: String) = tv(t, 13f, 0.7f, true).apply { letterSpacing = 0.24f }

        private fun page(vararg v: View, bg: View? = null, play: () -> Unit = {}): Built {
            val col = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; setPadding(28.dp, 0, 28.dp, 0)
                v.forEach { addView(it) }
            }
            val f = FrameLayout(act)
            bg?.let { f.addView(it, LayoutParams(-1, -1)) }
            f.addView(col, LayoutParams(-1, -1))
            return Built(f, v.toList(), play)
        }

        private fun countUp(t: TextView, to: Int, delay: Long = 380L, fmt: (Int) -> String = { Wrapped.n(it) }) {
            if (!anim || to == 0) { t.text = fmt(to); return }
            t.text = fmt(0)
            var step = 0
            val a = ValueAnimator.ofInt(0, to).apply {
                startDelay = delay; duration = 1300; interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
                addUpdateListener {
                    val v = it.animatedValue as Int
                    t.text = fmt(v)
                    // a tick for every 1/24 of the way, so the ticks come fast and then slow down with the number
                    val s = (v.toLong() * 24 / to).toInt()
                    if (s > step) { step = s; WrappedSound.play(act, WrappedSound.Cue.TICK, 0.8f + 0.9f * s / 24f, 0.7f) }
                }
            }
            live += a; a.start()
        }

        private fun pill(label: String, filled: Boolean, onClick: () -> Unit) = TextView(act).apply {
            text = label; textSize = 16f; typeface = bold; gravity = Gravity.CENTER
            setTextColor(if (filled) ui.pageBg else ui.onSurface)
            background = GradientDrawable().apply {
                cornerRadius = 28.dp.toFloat()
                if (filled) setColor(ui.onSurface) else { setColor(ui.surface); setStroke(1.dp, ui.hairline) }
            }
            setOnClickListener { onClick() }
        }

        private fun chip(t: String) = tv(t, 15f, 0.7f, false, 14.dp)

        // ---------- slides ----------
        private fun sEmpty(): Built {
            val msg = if (!TypingStats.enabled(act)) "Typing stats are off. Turn on Collect typing stats under Typing, then come back next week."
                else "Not enough typing to wrap yet. Type for a while and come back."
            return page(kicker("TYPING WRAPPED"), tv("Nothing to wrap yet", 34f, 1f, true, 10.dp), tv(msg, 16f, 0.85f, false, 14.dp).apply { setLineSpacing(0f, 1.15f) })
        }

        private fun sIntro(): Built {
            val nm = tv("@$name", 52f, 1f, true, 10.dp).apply { layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 10.dp }; fit(24, 52) }
            return page(kicker("TYPING WRAPPED"), nm, tv("Your week on Glimkey", 20f, 0.9f, false, 12.dp), tv("${pk.label} · $rangeText", 14f, 0.6f, false, 6.dp))
        }

        private fun sKeys(): Built {
            val n = tv("0", 78f, 1f, true, 8.dp)
            val dl = Wrapped.delta(pk.w.keys, pk.p.keys)
            val kids = mutableListOf<View>(kicker("YOU PRESSED"), n, tv("keys this week", 22f, 0.9f))
            if (dl.isNotEmpty()) kids += chip(dl)
            return page(*kids.toTypedArray()) { countUp(n, pk.w.keys) }
        }

        private fun sWords(): Built {
            val n = tv("0", 78f, 1f, true, 8.dp)
            val pages = pk.w.words / 250f
            val line = when {
                pages >= 10f -> "about ${pages.toInt()} pages of a novel"
                pages >= 1f -> "about ${String.format(Locale.US, "%.1f", pages)} pages of a novel"
                else -> "every word counts"
            }
            val dl = Wrapped.delta(pk.w.words, pk.p.words)
            val kids = mutableListOf<View>(kicker("THAT'S"), n, tv("words", 22f, 0.9f), tv(line, 16f, 0.7f, false, 14.dp))
            if (dl.isNotEmpty()) kids += chip(dl)
            return page(*kids.toTypedArray()) { countUp(n, pk.w.words) }
        }

        private fun sSpeed(): Built {
            val wpm = pk.w.wpm
            val gauge = Gauge(act, ui.onSurface, (wpm / 100f).coerceIn(0f, 1f))
            val num = tv(if (wpm > 0) "0" else "–", 56f, 1f, true)
            val unit = tv("WPM", 13f, 0.7f, true).apply { letterSpacing = 0.2f }
            val nc = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; addView(num); addView(unit) }
            val fr = FrameLayout(act).apply {
                layoutParams = LinearLayout.LayoutParams(260.dp, 150.dp).apply { topMargin = 22.dp }
                addView(gauge, LayoutParams(-1, -1)); addView(nc, LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM))
            }
            val tag = when { wpm >= 60 -> "Speed demon"; wpm >= 40 -> "Quick fingers"; wpm >= 20 -> "Steady typist"; wpm > 0 -> "Taking it easy"; else -> "Not enough bursts to measure" }
            val kids = mutableListOf<View>(kicker("YOUR SPEED"), fr, tv(tag, 26f, 1f, true, 20.dp))
            if (pk.w.best > 0) kids += tv("best burst: ${pk.w.best} WPM", 15f, 0.7f, false, 6.dp)
            val dl = Wrapped.delta(wpm, pk.p.wpm); if (dl.isNotEmpty()) kids += chip(dl)
            return page(*kids.toTypedArray()) { gauge.go(anim, voice = 0); if (wpm > 0) countUp(num, wpm, 350L) { it.toString() } }
        }

        private fun sDays(): Built {
            val day = Wrapped.busiestDay(pk.w)
            val hi = pk.w.days.indices.maxByOrNull { pk.w.days[it] } ?: 0
            val bars = Bars(act, pk.w.days.toList(), "MTWTFSS".map { it.toString() }, hi, ui.onSurface).apply { layoutParams = LinearLayout.LayoutParams(-1, 190.dp).apply { topMargin = 26.dp } }
            return page(kicker("YOUR RHYTHM"), tv(day ?: "No pattern yet", 44f, 1f, true, 8.dp), tv(if (day != null) "was your busiest day" else "type a few more days", 18f, 0.85f, false, 6.dp), bars) { bars.go(anim, voice = 1) }
        }

        private fun sHours(): Built {
            val h = pk.w.hours.indices.maxByOrNull { pk.w.hours[it] } ?: 0
            val dial = Dial(act, pk.w.hours.toList(), h, Wrapped.busiestHour(pk.w) ?: "–", ui.onSurface).apply {
                layoutParams = LinearLayout.LayoutParams(290.dp, 290.dp).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = 12.dp }
            }
            return page(kicker("YOUR HOUR"), dial, tv(Wrapped.hourTag(h), 30f, 1f, true, 18.dp), tv("when your keys were busiest", 15f, 0.7f, false, 6.dp)) { dial.go(anim, voice = 2) }
        }

        private fun sLetters(): Built {
            val top = pk.w.letters.withIndex().filter { it.value > 0 }.sortedByDescending { it.value }.take(5)
            val big = tv(('a' + top[0].index).uppercaseChar().toString(), 150f, 1f, true, 0)
            val bars = Bars(act, top.map { it.value }, top.map { ('a' + it.index).uppercaseChar().toString() }, 0, ui.onSurface).apply { layoutParams = LinearLayout.LayoutParams(-1, 150.dp).apply { topMargin = 20.dp } }
            return page(kicker("YOUR LETTERS"), big, tv("your favourite, ${Wrapped.n(top[0].value)} times", 18f, 0.85f, false, 4.dp), bars) { bars.go(anim, voice = 3) }
        }

        private fun sClean(): Built {
            val acc = Math.round(pk.w.accuracy)
            val ring = Ring(act, ui.onSurface, acc / 100f)
            val num = tv("0%", 54f, 1f, true)
            val fr = FrameLayout(act).apply {
                layoutParams = LinearLayout.LayoutParams(220.dp, 220.dp).apply { topMargin = 22.dp }
                addView(ring, LayoutParams(-1, -1)); addView(num, LayoutParams(-2, -2, Gravity.CENTER))
            }
            val st = TypingStats.streak(act)
            val kids = mutableListOf<View>(kicker("KEEPING IT CLEAN"), fr, tv("of your keys stayed", 20f, 0.9f, true, 20.dp), tv("${Wrapped.n(pk.w.dels)} backspaces", 15f, 0.7f, false, 6.dp))
            if (st >= 2) kids += chip("$st-day streak")
            return page(*kids.toTypedArray()) { ring.go(anim, voice = 4); countUp(num, acc, 350L) { "$it%" } }
        }

        private fun sAch(all: List<Wrapped.AchState>): Built {
            val done = all.filter { it.unlocked }.sortedByDescending { it.isNew }
            val kids = mutableListOf<View>(kicker("ACHIEVEMENTS"), tv("${done.size}/${all.size}", 64f, 1f, true, 8.dp), tv("unlocked", 20f, 0.9f))
            if (done.isEmpty()) kids += tv("Nothing yet. Keep typing.", 17f, 0.8f, false, 18.dp)
            else done.take(5).forEach { kids += tv("✓  " + it.ach.title + if (it.isNew) "   NEW" else "", 18f, 1f, it.isNew, 12.dp) }
            if (done.size > 5) kids += tv("+${done.size - 5} more", 14f, 0.6f, false, 10.dp)
            val next = all.filter { !it.unlocked }.maxByOrNull { it.value.toFloat() / it.ach.target }
            if (next != null) kids += tv("Next up: ${next.ach.title} · ${Wrapped.n(next.value)} / ${Wrapped.n(next.ach.target)}", 14f, 0.65f, false, 22.dp)
            return page(*kids.toTypedArray())
        }

        /** The recap card: shown as the last slide, and drawn into the picture that Share sends. */
        private fun summaryCard(): LinearLayout {
            val ink = ui.onSurface; val soft2 = ui.onSurfaceVar
            val accent = ui.onSurface
            fun t(text: String, sp: Float, c: Int, b: Boolean, top: Int = 0) = tv(text, sp, 1f, b, top).apply { setTextColor(c) }
            fun stat(n: String, label: String) = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                addView(t(n, 28f, ink, true)); addView(t(label, 12f, soft2, false, 2.dp))
            }
            fun row(a: View, b: View) = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL; layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 18.dp }; addView(a); addView(b)
            }
            return LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL; setPadding(24.dp, 22.dp, 24.dp, 24.dp)
                background = GradientDrawable().apply { cornerRadius = 26.dp.toFloat(); setColor(ui.surface); setStroke(1.dp, ui.hairline) }
                addView(t("GLIMKEY WRAPPED", 11f, soft2, true).apply { letterSpacing = 0.2f })
                addView(t("@$name", 30f, ink, true).apply { layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8.dp }; fit(16, 30) })
                addView(t(rangeText, 13f, soft2, false, 2.dp))
                addView(t(Wrapped.persona(pk.w), 24f, accent, true, 18.dp))
                addView(row(stat(Wrapped.n(pk.w.keys), "keys"), stat(Wrapped.n(pk.w.words), "words")))
                addView(row(stat(if (pk.w.wpm > 0) "${pk.w.wpm}" else "–", "WPM"), stat("${Math.round(pk.w.accuracy)}%", "keys kept")))
                layoutParams = LinearLayout.LayoutParams(-1, -2)
            }
        }

        private fun sSummary(): Built {
            val card = summaryCard()
            val b = page(card)
            b.root.setPadding(0, 0, 0, 72.dp)
            return b
        }
    }
}

/** Sample week for the debug mode, so every story slide has something to show. */
private fun demoPick(start: java.util.Date): Wrapped.Pick {
    fun week(k: Float) = TypingStats.Week(
        start, (12480 * k).toInt(), (2310 * k).toInt(), (748 * k).toInt(), (3256 * k).toInt(), 68,
        IntArray(26) { i -> if (i < 5) intArrayOf(1420, 1130, 980, 910, 870)[i] else 40 + i * 11 },
        intArrayOf(40, 5, 0, 0, 0, 10, 90, 220, 380, 610, 540, 420, 380, 450, 520, 480, 390, 330, 610, 820, 1240, 1480, 980, 310),
        intArrayOf(1800, 2200, 1500, 2600, 1900, 1400, 1080),
    )
    return Wrapped.Pick(week(1f), week(0.87f), "This week")
}

// ================================================================================================================
// Drawing helpers
// ================================================================================================================

/** One line, shrinking the text (down to [minSp]) instead of wrapping when the name is long. Needs a fixed width, so give it MATCH_PARENT. */
private fun TextView.fit(minSp: Int, maxSp: Int) {
    maxLines = 1
    TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(this, minSp, maxSp, 1, TypedValue.COMPLEX_UNIT_SP)
}

private var storyInk = Color.WHITE
private fun inkA(a: Int) = ColorUtils.setAlphaComponent(storyInk, a)

/** A view whose picture grows with [k] (0..1) once [go] is called. */
private abstract class Prog(ctx: android.content.Context) : View(ctx) {
    protected var k = 0f
    private var a: ValueAnimator? = null
    protected val d = resources.displayMetrics.density
    private var voice = 0
    private val fillSound = Runnable { WrappedSound.play(context, WrappedSound.fillCue(voice)) }
    private val ease = PathInterpolator(0.2f, 0f, 0f, 1f)
    private val pops = ArrayList<Runnable>()

    /** Values of [k] at which one part of the picture starts to rise (a bar), each given a small sound of its own. */
    protected open fun starts(): List<Float> = emptyList()
    /** The sound of the i-th part starting: a note of the scale for a bar, unless a picture says otherwise. */
    protected open fun pop(i: Int) { WrappedSound.play(context, WrappedSound.Cue.BAR, WrappedSound.barRate(i)) }

    private fun clearSounds() { removeCallbacks(fillSound); pops.forEach { removeCallbacks(it) }; pops.clear() }

    /** [voice]: which fill glide this picture uses; every chart slide has its own. */
    fun go(on: Boolean, delay: Long = 380L, ms: Long = 1400L, voice: Int = 0) {
        this.voice = voice
        a?.cancel(); clearSounds()
        if (!on) { k = 1f; invalidate(); return }
        k = 0f; invalidate()
        postDelayed(fillSound, delay)       // the glide rises with the same ease-out as the fill
        starts().forEachIndexed { i, kv ->
            // when does the ease-out reach kv? the sound waits until then, so it lands with the bar
            var lo = 0f; var hi = 1f
            repeat(14) { val m = (lo + hi) / 2f; if (ease.getInterpolation(m) < kv) lo = m else hi = m }
            val r = Runnable { pop(i) }
            pops += r; postDelayed(r, delay + (hi * ms).toLong())
        }
        a = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = delay; duration = ms; interpolator = ease
            addUpdateListener { k = it.animatedValue as Float; invalidate() }
            start()
        }
    }
    override fun onDetachedFromWindow() { a?.cancel(); clearSounds(); super.onDetachedFromWindow() }
}

/** Half-circle speed gauge. */
private class Gauge(ctx: android.content.Context, private val col: Int, private val target: Float) : Prog(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val r = RectF()
    override fun onDraw(c: Canvas) {
        val sw = 16f * d; p.strokeWidth = sw
        val rad = width / 2f - sw; val cx = width / 2f; val cy = rad + sw
        r.set(cx - rad, cy - rad, cx + rad, cy + rad)
        p.color = inkA(0x22); c.drawArc(r, 180f, 180f, false, p)
        p.color = col; c.drawArc(r, 180f, 180f * target * k, false, p)
    }
}

/** Full ring that fills to [target]. */
private class Ring(ctx: android.content.Context, private val col: Int, private val target: Float) : Prog(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val r = RectF()
    override fun onDraw(c: Canvas) {
        val sw = 18f * d; p.strokeWidth = sw
        val rad = min(width, height) / 2f - sw
        r.set(width / 2f - rad, height / 2f - rad, width / 2f + rad, height / 2f + rad)
        p.color = inkA(0x22); c.drawArc(r, 0f, 360f, false, p)
        p.color = col; c.drawArc(r, -90f, 360f * target.coerceIn(0f, 1f) * k, false, p)
    }
}

/** Bars that grow one after another; the [hi] bar is the bright one. */
private class Bars(ctx: android.content.Context, private val values: List<Int>, private val labels: List<String>, private val hi: Int, private val accent: Int) : Prog(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val r = RectF()
    override fun starts(): List<Float> = values.indices.filter { values[it] > 0 }.map { (0.12f * it + 0.1f) / (1f + 0.12f * values.size) }.map { it.coerceAtMost(0.97f) }
    override fun onDraw(c: Canvas) {
        val n = values.size
        if (n == 0) return
        val labelH = 26f * d; val maxV = (values.maxOrNull() ?: 0).coerceAtLeast(1)
        val gap = 10f * d; val bw = (width - gap * (n - 1)) / n
        val chart = height - labelH
        for (i in 0 until n) {
            val f = values[i].toFloat() / maxV
            val bp = (k * (1f + 0.12f * n) - 0.12f * i).coerceIn(0f, 1f)
            val e = bp * bp * (3f - 2f * bp)
            val bh = max(6f * d, chart * f * e)
            val x = i * (bw + gap)
            p.color = if (i == hi && values[i] > 0) accent else inkA(0x2E)
            r.set(x, chart - bh, x + bw, chart)
            val rad = min(bw / 2f, 10f * d)
            c.drawRoundRect(r, rad, rad, p)
            t.textSize = 13f * d; t.isFakeBoldText = i == hi
            t.color = if (i == hi) storyInk else inkA(0x99)
            c.drawText(labels[i], x + bw / 2f, height - 6f * d, t)
        }
    }
}

/** 24 ticks around a clock face (midnight at the top), the busiest hour bright. */
private class Dial(ctx: android.content.Context, private val values: List<Int>, private val peak: Int, private val centre: String, private val accent: Int) : Prog(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    // like the numbers counting up: one dry tick per hour that has typing, climbing as the ticks grow around the dial
    private val used = values.indices.filter { values[it] > 0 }
    override fun starts(): List<Float> = used.map { ((it * 0.025f + 0.05f) / 1.5f).coerceAtMost(0.97f) }
    override fun pop(i: Int) { WrappedSound.play(context, WrappedSound.Cue.TICK, 0.8f + 0.9f * i / used.size.coerceAtLeast(1), 0.6f) }
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val cx = w / 2f; val cy = height / 2f
        val r0 = w * 0.27f; val maxLen = w * 0.2f; val minLen = 5f * d
        val maxV = (values.maxOrNull() ?: 0).coerceAtLeast(1)
        p.strokeWidth = 5f * d
        for (i in 0 until 24) {
            val f = values.getOrElse(i) { 0 }.toFloat() / maxV
            val bp = (k * 1.5f - i * 0.025f).coerceIn(0f, 1f)
            val len = minLen + (maxLen - minLen) * f * bp
            val a = (i / 24f) * 2f * PI.toFloat() - PI.toFloat() / 2f
            p.color = if (i == peak && values.getOrElse(i) { 0 } > 0) accent else inkA(0x40)
            c.drawLine(cx + cos(a) * r0, cy + sin(a) * r0, cx + cos(a) * (r0 + len), cy + sin(a) * (r0 + len), p)
        }
        t.typeface = Typeface.DEFAULT_BOLD; t.textSize = 11f * d; t.color = inkA(0x99)
        listOf("12a", "6a", "12p", "6p").forEachIndexed { q, s ->
            val a = q * (PI.toFloat() / 2f) - PI.toFloat() / 2f
            c.drawText(s, cx + cos(a) * (r0 - 18f * d), cy + sin(a) * (r0 - 18f * d) + 4f * d, t)
        }
        t.textSize = 34f * d; t.color = storyInk
        c.drawText(centre, cx, cy + 8f * d, t)
        t.textSize = 11f * d; t.color = inkA(0x99)
        c.drawText("PEAK HOUR", cx, cy + 28f * d, t)
    }
}

/** Big hairline rings slowly drifting behind the whole story. */
private class Ambient(ctx: android.content.Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE }
    private var t = 0f
    private val clock = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 40000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (animationsOn(context)) clock.start() }
    override fun onDetachedFromWindow() { clock.cancel(); super.onDetachedFromWindow() }
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val d = resources.displayMetrics.density
        p.strokeWidth = 1.2f * d
        for (i in 0 until 4) {
            val a = (t + i * 0.25f) * 2f * PI.toFloat()
            p.color = inkA(24 - i * 4)
            c.drawCircle(w * (0.5f + 0.42f * cos(a + i)), h * (0.45f + 0.30f * sin(a + i * 1.7f)), w * (0.35f + 0.14f * i), p)
        }
    }
}

/** Story progress: one thin bar per slide. */
private class Segments(ctx: android.content.Context, private val n: Int) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private var cur = 0
    private var frac = 0f
    fun set(i: Int, f: Float) { cur = i; frac = f; invalidate() }
    override fun onDraw(c: Canvas) {
        if (n == 0) return
        val d = resources.displayMetrics.density
        val gap = 4f * d; val sw = (width - gap * (n - 1)) / n; val h = height.toFloat()
        for (i in 0 until n) {
            val x = i * (sw + gap)
            p.color = inkA(0x26); r.set(x, 0f, x + sw, h); c.drawRoundRect(r, h / 2f, h / 2f, p)
            val f = if (i < cur) 1f else if (i == cur) frac else 0f
            if (f > 0f) { p.color = storyInk; r.set(x, 0f, x + sw * f, h); c.drawRoundRect(r, h / 2f, h / 2f, p) }
        }
    }
}
