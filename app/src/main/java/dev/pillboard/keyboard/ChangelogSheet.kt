package dev.pillboard.keyboard

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import kotlin.math.abs

/**
 * The changelog of one build on the Update page: a rounded bottom sheet that rests as a slim bar and opens with a tap or a
 * drag (same handle, corners and spring as the sheet of the theme studio). It shows the notes of a single build; older
 * builds are one tap away on GitHub ([onMore]).
 *
 * It floats over the page without taking its touches: only the bar (and, while open, the dimmed page) answers.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
internal class ChangelogSheet(
    private val a: Activity,
    private val ui: SettingsUi,
    private val onMore: () -> Unit,
) : FrameLayout(a) {

    var isExpanded = false
        private set

    private var insetBottom = 0
    private var sheetH = 0
    private var maxShift = 0f
    private var settle: ValueAnimator? = null
    private var shown = false
    private var shownTitle = ""
    private val slop = ViewConfiguration.get(a).scaledTouchSlop
    private val medium = ResourcesCompat.getFont(a, R.font.gsr_medium)
    private val bold = ResourcesCompat.getFont(a, R.font.gsr_bold)

    private val scrim = View(a).apply { setBackgroundColor(Color.BLACK); alpha = 0f; visibility = View.GONE; setOnClickListener { collapse() } }
    private val badge = ui.badge()
    private val chevron = ImageView(a).apply {
        setImageResource(R.drawable.ic_chevron_right); imageTintList = ColorStateList.valueOf(ui.onSurfaceVar); rotation = -90f
    }
    private val header = FrameLayout(a)
    private val content = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = ScrollView(a).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; clipToPadding = false }
    private val sheet = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(ui.surface); val r = 28.dp.toFloat(); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        elevation = 18.dp.toFloat()
    }

    init {
        addView(scrim, LayoutParams(-1, -1))

        header.addView(View(a).apply {
            background = GradientDrawable().apply { cornerRadius = 100.dp.toFloat(); setColor(ui.onSurfaceVar); alpha = 0x70 }
        }, LayoutParams(38.dp, 5.dp, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = 8.dp })
        header.addView(LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(20.dp, 12.dp, 16.dp, 0)
            addView(TextView(a).apply { text = "Changelog"; textSize = 17f; typeface = medium; setTextColor(ui.onSurface) },
                LinearLayout.LayoutParams(0, -2, 1f))
            addView(badge, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = 10.dp })
            addView(chevron, LinearLayout.LayoutParams(20.dp, 20.dp))
        }, LayoutParams(-1, -1))
        header.setOnTouchListener(drag())
        sheet.addView(header, LinearLayout.LayoutParams(-1, HEADER_H.dp))

        content.setPadding(24.dp, 4.dp, 24.dp, 28.dp)
        scroll.addView(content, LayoutParams(-1, -2))
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        addView(sheet, LayoutParams(-1, 0, Gravity.BOTTOM))
    }

    // ---- public ----

    fun setInsets(bottom: Int) { insetBottom = bottom; content.setPadding(24.dp, 4.dp, 24.dp, bottom + 28.dp); updateSheet() }

    /** Notes of one build: [build] in the bar, [title] and [notes] inside, a button to the commit history under them. */
    fun setContent(build: String, title: String, notes: List<String>) {
        badge.text = build
        val keepY = if (title == shownTitle) scroll.scrollY else 0      // a rebuild of the same notes (a download started) keeps your place
        shownTitle = title
        content.removeAllViews()
        content.addView(TextView(a).apply { text = title; textSize = 16f; setTextColor(ui.primary); bold?.let { typeface = it } })
        if (notes.isEmpty()) content.addView(TextView(a).apply { text = "No notes for this build."; textSize = 15f; setTextColor(ui.onSurfaceVar) },
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = 8.dp })
        else content.addView(TextView(a).apply {
            text = notes.joinToString("\n") { "•  $it" }; textSize = 15f; setLineSpacing(0f, 1.2f); setTextColor(ui.onSurface)
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = 8.dp })
        content.addView(ui.button("See older changes on GitHub", false) { onMore() },
            LinearLayout.LayoutParams(-1, Metrics.BUTTON_H.dp).apply { topMargin = 24.dp })
        content.addView(ui.note("Every build's changes are in the commit history.", top = 10.dp).apply { setPadding(0, 10.dp, 0, 0) })
        if (keepY > 0) scroll.post { scroll.scrollTo(0, keepY) }
    }

    /** Slides up to its resting bar the first time. */
    fun show() {
        if (shown) return
        shown = true
        doOnSized { sheet.translationY = sheetH.toFloat(); settleTo(false) }
    }

    fun hide(after: () -> Unit) {
        settle?.cancel()
        sheet.animate().translationY(sheetH.toFloat()).setDuration(200).setInterpolator(DecelerateInterpolator()).withEndAction { after() }.start()
        scrim.animate().alpha(0f).setDuration(160).start()
    }

    fun collapse(): Boolean { if (!isExpanded) return false; settleTo(false); return true }

    fun peek() = HEADER_H.dp + insetBottom

    // ---- sheet ----

    private fun updateSheet() {
        if (height == 0) return
        sheetH = (height * 0.6f).toInt().coerceAtLeast(300.dp)
        (sheet.layoutParams as LayoutParams).height = sheetH
        sheet.requestLayout()
        maxShift = (sheetH - peek()).toFloat().coerceAtLeast(0f)
        if (shown) setSheetY(if (isExpanded) 0f else maxShift)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { super.onSizeChanged(w, h, oldw, oldh); updateSheet() }

    private fun setSheetY(y: Float) {
        sheet.translationY = y.coerceIn(-14.dp.toFloat(), maxShift + 14.dp)
        val p = (if (maxShift <= 0f) 1f else 1f - sheet.translationY / maxShift).coerceIn(0f, 1f)
        chevron.rotation = -90f + 180f * p
        scroll.alpha = ((p - 0.05f) / 0.3f).coerceIn(0f, 1f)      // the notes never peek out under the bar (the gesture inset is part of the resting bar)
        scrim.alpha = 0.32f * p
        scrim.visibility = if (p > 0.02f) View.VISIBLE else View.GONE
    }

    private fun settleTo(expanded: Boolean, vel: Float = 0f) {
        settle?.cancel()
        isExpanded = expanded
        val from = sheet.translationY
        val to = if (expanded) 0f else maxShift
        if (!animationsOn(a)) { setSheetY(to); return }
        val spring = SpringInterpolator(if (abs(vel) > 1500f) 0.72f else 0.84f, 24f)
        settle = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = spring.settleMs; interpolator = spring
            addUpdateListener { setSheetY(from + (to - from) * (it.animatedValue as Float)) }
            start()
        }
    }

    /** Tap the bar to open or close; drag it, or flick, and it follows your finger and settles on the nearer end. */
    private fun drag() = object : View.OnTouchListener {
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
                    if (e.actionMasked == MotionEvent.ACTION_UP && !dragging) { Haptics.play(a, v = v); settleTo(!isExpanded) }
                    else {
                        val toCollapsed = if (abs(vy) > 900f) vy > 0f else sheet.translationY > maxShift / 2f
                        if (toCollapsed == isExpanded) Haptics.play(a, v = v)
                        settleTo(!toCollapsed, vy)
                    }
                }
            }
            return true
        }
    }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); settle?.cancel() }

    private fun doOnSized(block: () -> Unit) {
        if (height > 0 && sheetH > 0) block()
        else addOnLayoutChangeListener(object : OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, oldL: Int, oldT: Int, oldR: Int, oldB: Int) {
                if (height > 0 && sheetH > 0) { removeOnLayoutChangeListener(this); block() }
            }
        })
    }

    companion object { const val HEADER_H = 64 }
}
