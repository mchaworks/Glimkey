package dev.pillboard.keyboard

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/**
 * Studio mode of "Build your own": the keyboard floats over a backdrop that follows the theme being built, and every
 * control lives in a rounded bottom sheet that drags down to a slim bar (and back up) so the keyboard can be judged
 * on its own.
 *
 * The chrome stays neutral (the settings tokens of [SettingsUi]); only the backdrop and the keyboard carry the theme.
 * Tapping a part of the floating keyboard (shell, a letter key, a special key, Enter) opens the colour of that part.
 *
 * The activity owns the content: it renders the keyboard into [keyboardHolder] and the tab strip and pages into
 * [stripHost] and [sheetBody], exactly as on the plain builder page.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
internal class BuilderStudio(
    private val a: Activity,
    private val ui: SettingsUi,
    private val onEditSlot: (ColorSlot) -> Unit,
    private val onDone: () -> Unit,
) : FrameLayout(a) {

    /** Where the activity builds the floating keyboard. */
    val keyboardHolder = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    /** Where the activity puts the tab strip (stays put while the pages scroll). */
    val stripHost = FrameLayout(a)
    /** Where the activity puts the builder pages. */
    val sheetBody = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }

    var isMinimized = false
        private set

    private var insetTop = 0
    private var insetBottom = 0
    private var sheetH = 0
    private var maxShift = 0f
    private var bob = 0f
    private var shellR = 14.dp.toFloat()
    private var settle: ValueAnimator? = null
    private val slop = ViewConfiguration.get(a).scaledTouchSlop
    private val medium = ResourcesCompat.getFont(a, R.font.gsr_medium)
    private val bold = ResourcesCompat.getFont(a, R.font.gsr_bold)

    private val backdrop = Backdrop(a)
    private val nameLabel = TextView(a).apply { textSize = 15f; typeface = medium; setSingleLine(); gravity = Gravity.CENTER }
    private val doneBtn = TextView(a).apply {
        text = "Done"; textSize = 15f; typeface = bold; setPadding(18.dp, 9.dp, 18.dp, 9.dp)
        setOnClickListener { Haptics.play(a, v = this); onDone() }
        SettingsFeel.press(this, 0.94f)
    }
    private val hint = TextView(a).apply { text = "Tap the shell or a key to change its color"; textSize = 12.5f; gravity = Gravity.CENTER }
    private val tapZone = TapZone(a)
    private val floater = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }

    private val chevron = ImageView(a).apply {
        setImageResource(R.drawable.ic_chevron_right); imageTintList = ColorStateList.valueOf(ui.onSurfaceVar); rotation = 90f
    }
    private val header = FrameLayout(a)
    private val scroll = ScrollView(a).apply {
        isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; clipToPadding = false
    }
    private val sheet = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(ui.pageBg); val r = 28.dp.toFloat(); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        elevation = 18.dp.toFloat()
    }

    private val bobAnim = ValueAnimator.ofFloat(0f, (2 * PI).toFloat()).apply {
        duration = 5600; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { bob = sin(it.animatedValue as Float) * 3.dp; layoutFloater() }
    }

    init {
        clipChildren = false
        addView(backdrop, LayoutParams(-1, -1))

        // keyboard + hint, floating
        tapZone.addView(keyboardHolder, FrameLayout.LayoutParams(-1, -2))
        tapZone.clipChildren = false
        tapZone.elevation = 20.dp.toFloat()
        tapZone.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, shellR); o.alpha = 0.6f }
        }
        if (Build.VERSION.SDK_INT >= 28) tapZone.outlineSpotShadowColor = Color.BLACK
        floater.addView(tapZone, LinearLayout.LayoutParams(-1, -2))
        floater.addView(hint, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 18.dp })
        floater.setPadding(12.dp, 0, 12.dp, 0)
        floater.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> layoutFloater() }
        addView(floater, LayoutParams(-1, -2, Gravity.TOP))

        // top bar: the theme name, Done
        addView(nameLabel, LayoutParams(-1, 40.dp, Gravity.TOP).apply { marginStart = 96.dp; marginEnd = 96.dp })
        addView(doneBtn, LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { marginEnd = 16.dp })

        // sheet: header (handle + title + chevron), tab strip, pages
        header.addView(View(a).apply {
            background = GradientDrawable().apply { cornerRadius = 100.dp.toFloat(); setColor(ui.onSurfaceVar); alpha = 0x70 }
        }, FrameLayout.LayoutParams(38.dp, 5.dp, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = 8.dp })
        header.addView(LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(20.dp, 14.dp, 16.dp, 0)
            addView(TextView(a).apply { text = "Edit keyboard"; textSize = 17f; typeface = medium; setTextColor(ui.onSurface) },
                LinearLayout.LayoutParams(0, -2, 1f))
            addView(chevron, LinearLayout.LayoutParams(20.dp, 20.dp))
        }, FrameLayout.LayoutParams(-1, -1))
        header.setOnTouchListener(sheetDrag())
        sheet.addView(header, LinearLayout.LayoutParams(-1, HEADER_H.dp))
        stripHost.setPadding(16.dp, 0, 16.dp, 10.dp)
        sheet.addView(stripHost, LinearLayout.LayoutParams(-1, -2))
        scroll.addView(sheetBody, FrameLayout.LayoutParams(-1, -2))
        sheetBody.setPadding(16.dp, 4.dp, 16.dp, 28.dp)
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        addView(sheet, LayoutParams(-1, 0, Gravity.BOTTOM))

        isClickable = true   // the studio swallows touches meant for the page underneath
    }

    // ---- public ----

    fun setInsets(top: Int, bottom: Int) {
        insetTop = top; insetBottom = bottom
        (nameLabel.layoutParams as LayoutParams).topMargin = top + 8.dp
        (doneBtn.layoutParams as LayoutParams).topMargin = top + 8.dp
        sheetBody.setPadding(16.dp, 4.dp, 16.dp, bottom + 28.dp)
        nameLabel.requestLayout(); doneBtn.requestLayout()
        updateSheet()
    }

    /** The theme changed: the backdrop re-tints (it crossfades), the name and the shadow corner follow. */
    fun refresh(spec: CustomTheme, animate: Boolean = true) {
        nameLabel.text = spec.name
        shellR = spec.shellR.dp.toFloat()
        tapZone.invalidateOutline()
        val (top, bottom, glow) = backdropColors(spec)
        backdrop.set(top, bottom, glow, spec.dark, animate && animationsOn(a))
        val ink = if (ColorUtils.calculateLuminance(ColorUtils.blendARGB(top, bottom, 0.5f)) > 0.5f) 0xFF15151A.toInt() else 0xFFF6F6FA.toInt()
        nameLabel.setTextColor(ink)
        hint.setTextColor(ColorUtils.setAlphaComponent(ink, 0xA8))
        doneBtn.setTextColor(ink)
        doneBtn.background = GradientDrawable().apply { cornerRadius = 100.dp.toFloat(); setColor(ColorUtils.setAlphaComponent(ink, 0x26)) }
    }

    /**
     * The entrance: the backdrop blooms out of the button that was tapped ([originX]/[originY], screen pixels; the bottom centre
     * when unknown), then the keyboard pops in with a little overshoot, the title and Done settle down from the top, the hint
     * fades in, and the sheet springs up from the bottom. Each part is staggered so the studio assembles itself instead of
     * appearing all at once. With animations off everything is simply there.
     */
    fun open(originX: Int = -1, originY: Int = -1) {
        val anim = animationsOn(a)
        if (anim) {
            alpha = 0f
            floater.alpha = 0f; floater.scaleX = 0.88f; floater.scaleY = 0.88f
            hint.alpha = 0f
            nameLabel.alpha = 0f; nameLabel.translationY = -10.dp.toFloat()
            doneBtn.alpha = 0f; doneBtn.translationY = -10.dp.toFloat()
        }
        doOnSized {
            sheet.translationY = sheetH.toFloat()
            if (!anim) { settleTo(minimized = false); return@doOnSized }
            val loc = IntArray(2); getLocationOnScreen(loc)
            val cx = if (originX >= 0) (originX - loc[0]).coerceIn(0, width) else width / 2
            val cy = if (originY >= 0) (originY - loc[1]).coerceIn(0, height) else (height * 0.8f).toInt()
            val radius = hypot(max(cx, width - cx).toFloat(), max(cy, height - cy).toFloat())
            animate().alpha(1f).setDuration(140).start()      // hides the first frame, before the reveal has a radius
            android.view.ViewAnimationUtils.createCircularReveal(this, cx, cy, 0f, radius).apply {
                duration = 560; interpolator = DecelerateInterpolator(1.6f); start()
            }
            floater.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(140).setDuration(560)
                .setInterpolator(OvershootInterpolator(1.1f)).start()
            nameLabel.animate().alpha(1f).translationY(0f).setStartDelay(220).setDuration(360).setInterpolator(DecelerateInterpolator(2f)).start()
            doneBtn.animate().alpha(1f).translationY(0f).setStartDelay(280).setDuration(360).setInterpolator(DecelerateInterpolator(2f)).start()
            hint.animate().alpha(1f).setStartDelay(520).setDuration(320).start()
            postDelayed({ if (isAttachedToWindow) settleTo(minimized = false) }, 200L)      // the sheet springs up last
        }
    }

    fun close(after: () -> Unit) {
        settle?.cancel()
        sheet.animate().translationY(sheetH.toFloat()).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
        floater.animate().scaleX(0.94f).scaleY(0.94f).setDuration(240).setInterpolator(DecelerateInterpolator()).start()
        animate().alpha(0f).setDuration(240).withEndAction { after() }.start()
    }

    fun minimize(on: Boolean) { settleTo(on) }

    /** The sheet's scroll position, kept across a rebuild so editing a value never throws the list back to the top. */
    fun scrollPos(): Int = scroll.scrollY
    fun restoreScroll(y: Int) { scroll.post { scroll.scrollTo(0, y) } }

    // ---- sheet ----

    private fun peek() = HEADER_H.dp + insetBottom

    private fun updateSheet() {
        if (height == 0) return
        sheetH = (height * 0.54f).toInt().coerceAtLeast(320.dp)
        (sheet.layoutParams as LayoutParams).height = sheetH
        sheet.requestLayout()
        maxShift = (sheetH - peek()).toFloat().coerceAtLeast(0f)
        setSheetY(if (isMinimized) maxShift else 0f)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { super.onSizeChanged(w, h, oldw, oldh); updateSheet() }

    private fun setSheetY(y: Float) {
        sheet.translationY = y.coerceIn(-14.dp.toFloat(), maxShift + 14.dp)
        val p = if (maxShift <= 0f) 1f else 1f - sheet.translationY / maxShift
        chevron.rotation = -90f + 180f * p.coerceIn(0f, 1f)
        layoutFloater()
    }

    private fun settleTo(minimized: Boolean, vel: Float = 0f) {
        settle?.cancel()
        isMinimized = minimized
        val from = sheet.translationY
        val to = if (minimized) maxShift else 0f
        if (!animationsOn(a)) { setSheetY(to); return }
        val spring = SpringInterpolator(if (abs(vel) > 1500f) 0.72f else 0.84f, 24f)
        settle = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = spring.settleMs; interpolator = spring
            addUpdateListener { setSheetY(from + (to - from) * (it.animatedValue as Float)) }
            start()
        }
    }

    /** Drag the header to pull the sheet down to a bar or up again; a flick decides by speed, a tap toggles. */
    private fun sheetDrag() = object : View.OnTouchListener {
        var downY = 0f; var startTy = 0f; var dragging = false; var vt: VelocityTracker? = null
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    settle?.cancel(); downY = e.rawY; startTy = sheet.translationY; dragging = false
                    vt = VelocityTracker.obtain().also { it.addMovement(e) }
                }
                MotionEvent.ACTION_MOVE -> {
                    vt?.addMovement(e)
                    val dy = e.rawY - downY
                    if (!dragging && abs(dy) > slop) dragging = true
                    if (dragging) setSheetY((startTy + dy).coerceIn(0f, maxShift))
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    vt?.addMovement(e); vt?.computeCurrentVelocity(1000)
                    val vy = vt?.yVelocity ?: 0f
                    vt?.recycle(); vt = null
                    if (e.actionMasked == MotionEvent.ACTION_UP && !dragging) { Haptics.play(a, v = v); settleTo(!isMinimized) }
                    else {
                        val toMin = if (abs(vy) > 900f) vy > 0f else sheet.translationY > maxShift / 2f
                        if (toMin != isMinimized) Haptics.play(a, v = v)
                        settleTo(toMin, vy)
                    }
                }
            }
            return true
        }
    }

    // ---- keyboard ----

    /** Centres the keyboard in the room above the sheet; it glides as the sheet moves, and bobs a little. */
    private fun layoutFloater() {
        if (height == 0 || floater.height == 0) return
        val freeTop = (insetTop + 56.dp).toFloat()
        val sheetTop = height - (sheetH - sheet.translationY)
        val room = sheetTop - freeTop
        floater.translationY = freeTop + ((room - floater.height) / 2f).coerceAtLeast(0f) + bob
    }

    /** A tap on the floating keyboard opens the colour of the part that was hit; a drag does nothing. */
    private inner class TapZone(ctx: Context) : FrameLayout(ctx) {
        private var dx = 0f
        private var dy = 0f

        override fun onInterceptTouchEvent(e: MotionEvent) = true

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dx = e.rawX; dy = e.rawY
                    animate().scaleX(0.985f).scaleY(0.985f).setDuration(90).start()
                }
                MotionEvent.ACTION_UP -> {
                    animate().scaleX(1f).scaleY(1f).setDuration(200).start()
                    if (abs(e.rawX - dx) < slop && abs(e.rawY - dy) < slop) {
                        Haptics.play(a, v = this)
                        onEditSlot(slotAt(e.rawX.toInt(), e.rawY.toInt()))
                    }
                }
                MotionEvent.ACTION_CANCEL -> animate().scaleX(1f).scaleY(1f).setDuration(200).start()
            }
            return true
        }
    }

    private fun slotAt(x: Int, y: Int): ColorSlot {
        val keys = ArrayList<KeyView>().also { collectKeys(keyboardHolder, it) }
        val r = Rect(); val loc = IntArray(2)
        for (k in keys) {
            k.getLocationOnScreen(loc)
            r.set(loc[0], loc[1], loc[0] + k.width, loc[1] + k.height)
            if (r.contains(x, y)) return when (k.tag as? KeyStyle) {
                KeyStyle.SPECIAL -> ColorSlot.SPECIAL
                KeyStyle.ACCENT, KeyStyle.ACTIVE -> ColorSlot.ACCENT
                else -> ColorSlot.KEY
            }
        }
        return ColorSlot.BG
    }

    private fun collectKeys(v: View, out: MutableList<KeyView>) {
        if (v is KeyView) out.add(v)
        else if (v is ViewGroup) for (i in 0 until v.childCount) collectKeys(v.getChildAt(i), out)
    }

    // ---- lifecycle ----

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (animationsOn(a)) bobAnim.start() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); bobAnim.cancel(); settle?.cancel() }

    private fun doOnSized(block: () -> Unit) {
        if (height > 0 && sheetH > 0) block()
        else addOnLayoutChangeListener(object : OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, oldL: Int, oldT: Int, oldR: Int, oldB: Int) {
                if (height > 0 && sheetH > 0) { removeOnLayoutChangeListener(this); block() }
            }
        })
    }

    // ---- backdrop ----

    /**
     * Backdrop tones from the theme: a deep tint of the shell colour for a dark shell, a pastel wash of the accent for a
     * light one, so the keyboard always stands off the page it floats on.
     */
    private fun backdropColors(t: CustomTheme): Triple<Int, Int, Int> {
        val bg = t.color(ColorSlot.BG) or 0xFF000000.toInt()
        val acc = t.color(ColorSlot.ACCENT) or 0xFF000000.toInt()
        return if (t.dark) {
            val base = ColorUtils.blendARGB(bg, Color.BLACK, 0.62f)
            Triple(ColorUtils.blendARGB(base, acc, 0.28f), ColorUtils.blendARGB(base, Color.BLACK, 0.4f), acc)
        } else {
            val base = ColorUtils.blendARGB(bg, Color.WHITE, 0.5f)
            Triple(ColorUtils.blendARGB(Color.WHITE, acc, 0.30f), ColorUtils.blendARGB(base, acc, 0.18f), acc)
        }
    }

    private class Backdrop(ctx: Context) : View(ctx) {
        private var top = 0xFF202024.toInt()
        private var bottom = 0xFF101014.toInt()
        private var glow = 0xFF8888AA.toInt()
        private var darkBg = true
        private var anim: ValueAnimator? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        // fireflies get their own paint: a paint's alpha also multiplies a shader, so sharing one made the gradient go
        // see-through (the page underneath, title and all, showed through the studio) as soon as a firefly had been drawn
        private val flyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var dirty = true
        private var base: LinearGradient? = null
        private var blobA: RadialGradient? = null
        private var blobB: RadialGradient? = null

        // fireflies: small lights that drift slowly and fade in and out; fixed seeds, so they never jump when the theme changes
        private class Fly(val x: Float, val y: Float, val r: Float, val ax: Float, val ay: Float, val fx: Float, val fy: Float, val fp: Float, val ph: Float, val rise: Float)
        private val flies = run {
            val rnd = java.util.Random(7L)
            List(FLY_COUNT) {
                Fly(
                    x = rnd.nextFloat(), y = rnd.nextFloat(), r = 1.4f + rnd.nextFloat() * 2.2f,
                    ax = 0.02f + rnd.nextFloat() * 0.05f, ay = 0.015f + rnd.nextFloat() * 0.04f,
                    fx = 0.10f + rnd.nextFloat() * 0.18f, fy = 0.08f + rnd.nextFloat() * 0.16f,
                    fp = 0.25f + rnd.nextFloat() * 0.35f, ph = rnd.nextFloat() * 6.2832f, rise = 0.004f + rnd.nextFloat() * 0.010f,
                )
            }
        }
        private var running = false

        fun set(t: Int, b: Int, g: Int, dark: Boolean, animate: Boolean) {
            anim?.cancel()
            darkBg = dark
            if (!animate) { top = t; bottom = b; glow = g; dirty = true; invalidate(); return }
            val t0 = top; val b0 = bottom; val g0 = glow
            anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 380
                addUpdateListener {
                    val f = it.animatedFraction
                    top = ColorUtils.blendARGB(t0, t, f); bottom = ColorUtils.blendARGB(b0, b, f); glow = ColorUtils.blendARGB(g0, g, f)
                    dirty = true; invalidate()
                }
                start()
            }
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); dirty = true }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); running = animationsOn(context); if (running) postInvalidateOnAnimation() }
        override fun onDetachedFromWindow() { super.onDetachedFromWindow(); running = false; anim?.cancel() }

        private fun rebuild() {
            val w = width.toFloat(); val h = height.toFloat()
            base = LinearGradient(0f, 0f, 0f, h, top, bottom, Shader.TileMode.CLAMP)
            fun blob(cx: Float, cy: Float, r: Float, a: Int) =
                RadialGradient(cx, cy, r, ColorUtils.setAlphaComponent(glow, a), ColorUtils.setAlphaComponent(glow, 0), Shader.TileMode.CLAMP)
            blobA = blob(w * 0.15f, h * 0.22f, w * 0.85f, 0x55)
            blobB = blob(w * 0.92f, h * 0.46f, w * 0.7f, 0x3A)
            dirty = false
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            if (dirty || base == null) rebuild()
            paint.alpha = 255
            paint.shader = base; canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = blobA; canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = blobB; canvas.drawRect(0f, 0f, w, h, paint)
            if (!running) return
            val t = SystemClock.uptimeMillis() / 1000f
            // on a dark backdrop the lights are a pale version of the accent; on a pastel one the accent itself, a little deeper
            val c = if (darkBg) ColorUtils.blendARGB(glow, Color.WHITE, 0.55f) else ColorUtils.blendARGB(glow, Color.BLACK, 0.10f)
            val peak = if (darkBg) 200 else 150
            for (f in flies) {
                val pulse = (sin(t * f.fp * 2f * PI.toFloat() + f.ph) + 1f) / 2f
                val a = (pulse * pulse * peak).toInt()
                if (a < 6) continue
                val rise = (f.y - t * f.rise).mod(1f)
                val px = (f.x + sin(t * f.fx + f.ph) * f.ax).mod(1f) * w
                val py = (rise + cos(t * f.fy + f.ph) * f.ay).mod(1f) * h
                val r = f.r * resources.displayMetrics.density / 2f * (0.8f + 0.4f * pulse)
                flyPaint.color = ColorUtils.setAlphaComponent(c, a / 5); canvas.drawCircle(px, py, r * 3.2f, flyPaint)
                flyPaint.color = ColorUtils.setAlphaComponent(c, a / 2); canvas.drawCircle(px, py, r * 1.7f, flyPaint)
                flyPaint.color = ColorUtils.setAlphaComponent(c, a); canvas.drawCircle(px, py, r, flyPaint)
            }
            postInvalidateOnAnimation()
        }

        private companion object { const val FLY_COUNT = 14 }
    }

    private companion object { const val HEADER_H = 64 }
}
