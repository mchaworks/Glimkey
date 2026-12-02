package dev.pillboard.keyboard

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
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
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Studio mode of "Build your own": the keyboard floats over a neutral, monochrome backdrop and every control lives in a
 * rounded bottom sheet that drags down to a slim bar (and back up) so the keyboard can be judged on its own.
 *
 * The chrome is black or white only. The theme is carried by the keyboard alone, so its colours are never judged against a
 * tinted backdrop. The one moving thing is the backdrop: rings spread out of the keyboard like a pulse and a grid of dots
 * ripples with them. Everything else is still.
 *
 * The keyboard is the real keyboard at its real size (see SettingsActivity.buildPreview); when the sheet leaves less room
 * than it needs, it is scaled down evenly to fit and grows back as the sheet is pulled down.
 *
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
    /** Runs once, the first time the studio has a size and right before the sheet rises: the activity renders the sheet again then. */
    var onFirstLayout: (() -> Unit)? = null

    var isMinimized = false
        private set

    private val dpf = a.resources.displayMetrics.density
    private var insetTop = 0
    private var insetBottom = 0
    private var sheetH = 0
    private var maxShift = 0f
    private var bob = 0f
    private var enter = 1f                 // 0 = keyboard not there yet, 1 = settled (overshoots a little on the way)
    private var sheetShown = false         // false until the sheet has been told to rise: it waits below the screen
    private var firstLayoutDone = false
    private var shellR = 14.dp.toFloat()
    private var settle: ValueAnimator? = null
    private var enterAnim: ValueAnimator? = null
    private var closeAnim: ValueAnimator? = null
    private val slop = ViewConfiguration.get(a).scaledTouchSlop
    private val medium = ResourcesCompat.getFont(a, R.font.gsr_medium)
    private val bold = ResourcesCompat.getFont(a, R.font.gsr_bold)

    private val backdrop = Backdrop(a) { ink -> applyInk(ink) }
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
            setStroke(1.dp, ColorUtils.setAlphaComponent(ui.onSurfaceVar, 0x2E))
        }
        elevation = 18.dp.toFloat()
    }

    private val bobAnim = ValueAnimator.ofFloat(0f, (2 * PI).toFloat()).apply {
        duration = 6400; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { bob = sin(it.animatedValue as Float) * 2f * dpf; layoutFloater() }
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
        floater.setPadding(6.dp, 0, 6.dp, 0)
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

    /** The theme changed: the name and the shadow corner follow, and the backdrop turns black or white to match the shell. */
    fun refresh(spec: CustomTheme, animate: Boolean = true) {
        nameLabel.text = spec.name
        shellR = spec.shellR.dp.toFloat()
        tapZone.invalidateOutline()
        backdrop.setTone(if (spec.dark) 0f else 1f, animate && animationsOn(a))
    }

    /**
     * The entrance, in one breath: the backdrop opens out of the button that was tapped ([originX]/[originY], screen
     * pixels; the bottom centre when unknown) and its rings start to travel, the keyboard rises into place with a little
     * overshoot, the title and Done settle down from the top and the sheet springs up last. With animations off everything
     * is simply there.
     */
    fun open(originX: Int = -1, originY: Int = -1) {
        val anim = animationsOn(a)
        enterAnim?.cancel()
        if (anim) {
            enter = 0f; floater.alpha = 0f
            hint.alpha = 0f
            nameLabel.alpha = 0f; nameLabel.translationY = -8f * dpf
            doneBtn.alpha = 0f; doneBtn.translationY = -8f * dpf
        } else enter = 1f
        doOnSized {
            if (!firstLayoutDone) { firstLayoutDone = true; onFirstLayout?.invoke() }
            layoutFloater()
            if (!anim) { settleTo(false); return@doOnSized }
            val loc = IntArray(2); getLocationOnScreen(loc)
            val cx = if (originX >= 0) (originX - loc[0]).toFloat().coerceIn(0f, width.toFloat()) else width / 2f
            val cy = if (originY >= 0) (originY - loc[1]).toFloat().coerceIn(0f, height.toFloat()) else height * 0.8f
            backdrop.startReveal(cx, cy)
            enterAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                startDelay = 150; duration = 640; interpolator = OvershootInterpolator(0.8f)
                addUpdateListener { enter = it.animatedValue as Float; layoutFloater() }
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(an: Animator) { cancelled = true }
                    override fun onAnimationEnd(an: Animator) { if (!cancelled) { enter = 1f; layoutFloater() } }
                })
                start()
            }
            nameLabel.animate().alpha(1f).translationY(0f).setStartDelay(180).setDuration(360).setInterpolator(DecelerateInterpolator(2f)).start()
            doneBtn.animate().alpha(1f).translationY(0f).setStartDelay(240).setDuration(360).setInterpolator(DecelerateInterpolator(2f)).start()
            hint.animate().alpha(1f).setStartDelay(620).setDuration(360).start()
            postDelayed({ if (isAttachedToWindow && !sheetShown) settleTo(false) }, 300L)      // the sheet springs up last
        }
        // belt and braces: whatever happened above, the sheet is never left waiting below the screen
        postDelayed({ if (isAttachedToWindow && !sheetShown && closeAnim == null) settleTo(false) }, 1600L)
    }

    fun close(after: () -> Unit) {
        settle?.cancel(); enterAnim?.cancel()
        if (!animationsOn(a)) { after(); return }
        val from = sheet.translationY
        closeAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260; interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener {
                val f = it.animatedValue as Float
                setSheetY(from + (sheetH - from) * f)
                enter = 1f - f; layoutFloater()
                alpha = 1f - f * f
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(an: Animator) { cancelled = true }
                override fun onAnimationEnd(an: Animator) { closeAnim = null; if (!cancelled) after() }
            })
            start()
        }
    }

    fun minimize(on: Boolean) { settleTo(on) }

    /** The sheet's scroll position, kept across a rebuild so editing a value never throws the list back to the top. */
    fun scrollPos(): Int = scroll.scrollY
    fun restoreScroll(y: Int) { scroll.post { scroll.scrollTo(0, y) } }

    // ---- ink: texts follow the backdrop (white on black, black on white) ----

    private fun applyInk(ink: Int) {
        nameLabel.setTextColor(ink)
        hint.setTextColor(ColorUtils.setAlphaComponent(ink, 0x99))
        doneBtn.setTextColor(ink)
        doneBtn.background = GradientDrawable().apply {
            cornerRadius = 100.dp.toFloat(); setStroke(max(1, dpf.toInt()), ColorUtils.setAlphaComponent(ink, 0x66))
        }
    }

    // ---- sheet ----

    private fun peek() = HEADER_H.dp + insetBottom

    private fun updateSheet() {
        if (height == 0) return
        sheetH = (height * 0.52f).toInt().coerceAtLeast(320.dp)
        (sheet.layoutParams as LayoutParams).height = sheetH
        sheet.requestLayout()
        maxShift = (sheetH - peek()).toFloat().coerceAtLeast(0f)
        // until the sheet is told to rise it waits below the screen; afterwards it keeps its rest position
        if (settle?.isRunning == true || closeAnim != null) return
        setSheetY(if (!sheetShown) sheetH.toFloat() else if (isMinimized) maxShift else 0f)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { super.onSizeChanged(w, h, oldw, oldh); updateSheet() }

    private fun setSheetY(y: Float) {
        sheet.translationY = y.coerceIn(-14.dp.toFloat(), sheetH.toFloat().coerceAtLeast(maxShift + 14.dp))
        val p = if (maxShift <= 0f) 1f else 1f - sheet.translationY / maxShift
        chevron.rotation = -90f + 180f * p.coerceIn(0f, 1f)
        layoutFloater()
    }

    private fun settleTo(minimized: Boolean, vel: Float = 0f) {
        settle?.cancel()
        sheetShown = true
        isMinimized = minimized
        val from = sheet.translationY
        val to = if (minimized) maxShift else 0f
        if (!animationsOn(a)) { setSheetY(to); return }
        val spring = SpringInterpolator(if (abs(vel) > 1500f) 0.72f else 0.84f, 24f)
        settle = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = spring.settleMs; interpolator = spring
            addUpdateListener { setSheetY(from + (to - from) * (it.animatedValue as Float)) }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(an: Animator) { cancelled = true }
                override fun onAnimationEnd(an: Animator) { if (!cancelled) setSheetY(to) }      // always ends exactly at rest
            })
            start()
        }
    }

    /** Drag the header to pull the sheet down to a bar or up again; a flick decides by speed, a tap toggles. */
    private fun sheetDrag() = object : View.OnTouchListener {
        var downY = 0f; var startTy = 0f; var dragging = false; var vt: VelocityTracker? = null
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    settle?.cancel(); sheetShown = true; downY = e.rawY; startTy = sheet.translationY; dragging = false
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

    /**
     * Puts the keyboard in the room above the sheet: centred, at its real size, or scaled down evenly when the room is
     * smaller than the keyboard. It glides as the sheet moves and bobs a little.
     */
    private fun layoutFloater() {
        if (height == 0 || floater.height == 0) return
        val freeTop = (insetTop + 52.dp).toFloat()
        val sheetTop = height - (sheetH - sheet.translationY).coerceAtLeast(0f)
        val room = (sheetTop - freeTop - 8.dp).coerceAtLeast(120.dp.toFloat())
        val fit = min(1f, room / floater.height)
        val s = fit * (0.94f + 0.06f * enter)
        val h = floater.height * s
        floater.pivotX = floater.width / 2f
        floater.pivotY = 0f
        floater.scaleX = s; floater.scaleY = s
        floater.alpha = enter.coerceIn(0f, 1f)
        floater.translationY = freeTop + ((room - h) / 2f).coerceAtLeast(0f) + bob + (1f - enter) * 26f * dpf
        backdrop.focus(floater.translationY + h * 0.5f)
    }

    /** A tap on the floating keyboard opens the colour of the part that was hit; a drag does nothing. */
    private inner class TapZone(ctx: Context) : FrameLayout(ctx) {
        private var dx = 0f
        private var dy = 0f
        private var hit = ColorSlot.BG

        override fun onInterceptTouchEvent(e: MotionEvent) = true

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dx = e.rawX; dy = e.rawY
                    hit = slotAt(e.x.toInt(), e.y.toInt())      // decided where the finger lands, before the press scale moves anything
                    animate().scaleX(0.985f).scaleY(0.985f).setDuration(90).start()
                }
                MotionEvent.ACTION_UP -> {
                    animate().scaleX(1f).scaleY(1f).setDuration(200).start()
                    if (abs(e.rawX - dx) < slop && abs(e.rawY - dy) < slop) {
                        Haptics.play(a, v = this)
                        onEditSlot(hit)
                    }
                }
                MotionEvent.ACTION_CANCEL -> animate().scaleX(1f).scaleY(1f).setDuration(200).start()
            }
            return true
        }

        /** [x]/[y] are in this view's own coordinates, so the studio's scale-to-fit does not matter. */
        private fun slotAt(x: Int, y: Int): ColorSlot {
            val keys = ArrayList<KeyView>().also { collectKeys(keyboardHolder, it) }
            val r = Rect()
            for (k in keys) {
                r.set(0, 0, k.width, k.height)
                offsetDescendantRectToMyCoords(k, r)
                if (r.contains(x, y)) return when (k.tag as? KeyStyle) {
                    KeyStyle.SPECIAL -> ColorSlot.SPECIAL
                    KeyStyle.ACCENT, KeyStyle.ACTIVE -> ColorSlot.ACCENT
                    else -> ColorSlot.KEY
                }
            }
            return ColorSlot.BG
        }
    }

    private fun collectKeys(v: View, out: MutableList<KeyView>) {
        if (v is KeyView) out.add(v)
        else if (v is ViewGroup) for (i in 0 until v.childCount) collectKeys(v.getChildAt(i), out)
    }

    // ---- lifecycle ----

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (animationsOn(a)) bobAnim.start() }
    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        bobAnim.cancel(); settle?.cancel(); enterAnim?.cancel(); closeAnim?.cancel()
    }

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
     * Black or white, nothing else. From the middle of the keyboard, thin rings spread out and fade, and a field of dots
     * ripples in step with them, brightest near the keyboard and gone toward the corners. [onTone] hands the current ink
     * colour to the studio so its texts follow while the backdrop turns from one to the other.
     */
    private class Backdrop(ctx: Context, private val onTone: (Int) -> Unit) : View(ctx) {
        private var tone = 0f                      // 0 = black, 1 = white
        private var toneAnim: ValueAnimator? = null
        private var reveal = 1f
        private var ox = 0f
        private var oy = 0f
        private var fy = -1f
        private val d = ctx.resources.displayMetrics.density
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = max(1f, d) }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        private var glowShader: RadialGradient? = null
        private var glowInk = 0
        private var glowW = 0f
        private val clip = Path()
        private val t0 = SystemClock.uptimeMillis()
        private var running = false

        private fun bg() = ColorUtils.blendARGB(BG_DARK, BG_LIGHT, tone)
        private fun ink() = ColorUtils.blendARGB(INK_DARK, INK_LIGHT, tone)

        fun setTone(target: Float, animate: Boolean) {
            toneAnim?.cancel()
            if (!animate) { tone = target; onTone(ink()); invalidate(); return }
            val from = tone
            toneAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 360
                addUpdateListener { tone = from + (target - from) * it.animatedFraction; onTone(ink()); invalidate() }
                start()
            }
        }

        /** The backdrop opens as a circle that grows out of ([x], [y]). */
        fun startReveal(x: Float, y: Float) {
            ox = x; oy = y; reveal = 0f
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 640; interpolator = DecelerateInterpolator(1.8f)
                addUpdateListener { reveal = it.animatedValue as Float; invalidate() }
                start()
            }
        }

        /** Vertical centre of the keyboard: the rings and the ripple spread from here. */
        fun focus(y: Float) { fy = y; if (!running) invalidate() }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); running = animationsOn(context); if (running) postInvalidateOnAnimation() }
        override fun onDetachedFromWindow() { super.onDetachedFromWindow(); running = false; toneAnim?.cancel() }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val save = canvas.save()
            if (reveal < 1f) {
                val far = hypot(max(ox, w - ox), max(oy, h - oy))
                clip.reset(); clip.addCircle(ox, oy, far * reveal, Path.Direction.CW); canvas.clipPath(clip)
            }
            canvas.drawColor(bg())
            val ink = ink()
            val t = if (running) (SystemClock.uptimeMillis() - t0) / 1000f else 0f
            val cx = w / 2f
            val cy = if (fy >= 0f) fy else h * 0.38f

            // a faint light behind the keyboard, breathing very slowly
            if (glowShader == null || glowInk != ink || glowW != w) {
                glowInk = ink; glowW = w
                glowShader = RadialGradient(0f, 0f, w * 0.95f, intArrayOf(ColorUtils.setAlphaComponent(ink, 0x30), ColorUtils.setAlphaComponent(ink, 0)), null, Shader.TileMode.CLAMP)
                glow.shader = glowShader
            }
            glow.alpha = (205 + 50 * sin(t * 0.5f)).toInt()
            val gs = canvas.save(); canvas.translate(cx, cy); canvas.drawCircle(0f, 0f, w * 0.95f, glow); canvas.restoreToCount(gs)

            // dots: a grid that ripples outward from the keyboard
            val step = 34f * d
            val cols = (w / step).toInt() + 2
            val rows = (h / step).toInt() + 2
            val gx = (w - (cols - 1) * step) / 2f
            val gy = (h - (rows - 1) * step) / 2f
            val reach = hypot(w, h) * 0.62f
            val k = (2.0 * PI / (230f * d)).toFloat()
            for (r in 0 until rows) {
                val y = gy + r * step
                for (c in 0 until cols) {
                    val x = gx + c * step
                    val dist = hypot(x - cx, y - cy)
                    val fall = (1f - dist / reach).coerceIn(0f, 1f)
                    if (fall <= 0f) continue
                    val wave = 0.5f + 0.5f * sin(dist * k - t * 1.1f)
                    val al = (0.05f + 0.30f * wave * wave) * fall
                    if (al < 0.012f) continue
                    dot.color = ColorUtils.setAlphaComponent(ink, (al * 255f).toInt())
                    canvas.drawCircle(x, y, (0.7f + 0.9f * wave * wave) * d, dot)
                }
            }

            // rings: five of them, always at different stages, spreading and fading
            val maxR = hypot(w, h) * 0.6f
            for (i in 0 until 5) {
                val p = (t * 0.06f + i / 5f) % 1f
                val r = 48f * d + p * maxR
                val a = (1f - p) * (1f - p) * min(1f, p * 7f) * 0.26f
                ring.color = ColorUtils.setAlphaComponent(ink, (a * 255f).toInt())
                canvas.drawCircle(cx, cy, r, ring)
            }
            canvas.restoreToCount(save)
            if (running) postInvalidateOnAnimation()
        }

        private companion object {
            const val BG_DARK = 0xFF000000.toInt()
            const val BG_LIGHT = 0xFFEDEDED.toInt()
            const val INK_DARK = 0xFFF2F2F2.toInt()
            const val INK_LIGHT = 0xFF0C0C0C.toInt()
        }
    }

    private companion object { const val HEADER_H = 64 }
}
