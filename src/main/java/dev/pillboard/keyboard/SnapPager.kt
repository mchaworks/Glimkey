package dev.pillboard.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout

/**
 * Sub-pages side by side, turned by the tab strip only ([goTo]), never by a finger: a horizontal drag on the page belongs
 * to what is on it (the sliders), so this never intercepts a touch and never scrolls by hand.
 */
@SuppressLint("ViewConstructor")
internal class SnapPager(ctx: Context, private val pages: List<View>) : HorizontalScrollView(ctx) {
    /** Called while the visible page changes, from a swipe or from [goTo]. */
    var onPage: ((Int) -> Unit)? = null
    var page = 0
        private set
    private val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }

    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        // the top corners of the first card stay round whatever the page does: clip the pager to a rounded rect that
        // runs past its bottom edge, so only the top corners are cut
        val r = 26 * ctx.resources.displayMetrics.density
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height + r.toInt(), r) }
        }
        clipToOutline = true
        pages.forEach { row.addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT)) }
        addView(row, android.widget.FrameLayout.LayoutParams(-2, -2))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        for (i in 0 until row.childCount) { val lp = row.getChildAt(i).layoutParams; if (lp.width != w) lp.width = w }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        scrollTo(page * w, 0)
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        val w = width
        if (w <= 0) return
        val p = ((l + w / 2) / w).coerceIn(0, pages.size - 1)
        if (p != page) { page = p; onPage?.invoke(p) }
    }

    // no swiping: the children get every touch, the sliders included
    override fun onInterceptTouchEvent(e: MotionEvent) = false
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent) = false

    fun goTo(i: Int) { smoothScrollTo(i.coerceIn(0, pages.size - 1) * width, 0) }
    fun jumpTo(i: Int) { page = i.coerceIn(0, pages.size - 1); scrollTo(page * width, 0) }
}
