package dev.pillboard.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout

/** Sub-pages side by side: swipe left/right, they snap to one at a time (a drag past 15% of the width turns the page). */
@SuppressLint("ViewConstructor")
internal class SnapPager(ctx: Context, private val pages: List<View>) : HorizontalScrollView(ctx) {
    /** Called while the visible page changes, from a swipe or from [goTo]. */
    var onPage: ((Int) -> Unit)? = null
    var page = 0
        private set
    private var startPage = 0
    private val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }

    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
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

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) startPage = page
        val r = super.dispatchTouchEvent(e)
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) snap()
        return r
    }

    private fun snap() {
        val w = width
        if (w <= 0) return
        val d = scrollX - startPage * w
        val target = when { d > w * 0.15f -> startPage + 1; d < -w * 0.15f -> startPage - 1; else -> startPage }
        smoothScrollTo(target.coerceIn(0, pages.size - 1) * w, 0)
    }

    fun goTo(i: Int) { smoothScrollTo(i.coerceIn(0, pages.size - 1) * width, 0) }
    fun jumpTo(i: Int) { page = i.coerceIn(0, pages.size - 1); scrollTo(page * width, 0) }
}
