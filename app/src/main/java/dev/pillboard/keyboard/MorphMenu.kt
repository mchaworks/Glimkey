package dev.pillboard.keyboard

import android.content.Context
import android.content.res.Configuration
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.min

internal class MenuEntry(val label: String, val icon: Int = 0, val danger: Boolean = false, val act: () -> Unit)

/** One damped spring (value 0 -> 1), stepped by hand so two axes can travel on different ones. */
internal class MenuSpring {
    var x = 0f; var v = 0f; var target = 0f
    var stiffness = 480f; var damping = 31f
    fun step(dt: Float) {
        var left = dt
        while (left > 0f) {
            val h = min(left, 1f / 240f)
            v += (-stiffness * (x - target) - damping * v) * h
            x += v * h
            left -= h
        }
    }
    val settled get() = abs(x - target) < 0.0008f && abs(v) < 0.01f
    companion object {
        const val OPEN_X_K = 480f;  const val OPEN_X_D = 31f      // width: first reaches the menu at ~0.2 s, a little overshoot
        const val OPEN_Y_K = 400f;  const val OPEN_Y_D = 26f      // height: a bit slower and bouncier, so the blob stretches like a drop
        const val CLOSE_X_K = 560f; const val CLOSE_X_D = 36f     // closing is quicker and tighter
        const val CLOSE_Y_K = 500f; const val CLOSE_Y_D = 33f
        const val CLOSE_VELOCITY_HINT = -1.4f
    }
}

/**
 * Menu of a top button, ported from Glimfiles: in the window (not a popup) so it is real liquid glass like the button itself.
 * ONE spring per axis drives the four edges of the glass from the button's rectangle to the menu's rectangle, so the blob is
 * always the button itself growing. The corner radius goes from a full circle to the card radius, the button's own icon rides
 * the button's centre and fades out, and the rows blur in only once the glass is big enough to hold them. Closing runs the
 * same spring back until the blob is exactly the button again.
 */
internal class MenuMorph(
    private val ctx: Context, private val root: FrameLayout, private val src: () -> View?, private val tint: Int,
    private val ink: Int, private val danger: Int, private val hl: Int, private val face: Typeface,
) {
    private var layer: FrameLayout? = null
    private var closer: ((() -> Unit)?) -> Unit = {}
    val isOpen get() = layer != null
    fun dismiss() = closer(null)

    private val flow = SpringInterpolator(0.92f, 14f)

    fun show(anchor: View, anchorIcon: Int, items: List<MenuEntry>) {
        if (layer != null) return
        val rowH = 48.dp; val pad = 6.dp
        val cardW = 236.dp; val cardH = items.size * rowH + pad * 2
        val radius = 28.dp.toFloat()
        val animOn = animationsOn(ctx)
        val night = ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

        val lay = FrameLayout(ctx).apply { isClickable = true }          // also catches taps outside the card
        val card = GlassBar(ctx, src, tint).apply {
            blurAmount = 0.9f                                          // heavy blur: the page edge behind no longer reads as a line
            glassTint = (tint and 0x00FFFFFF) or ((if (night) 0xB4 else 0xF2) shl 24)
            bevelWidth = 10.dp.toFloat(); refractionHeight = 6.dp.toFloat(); dispersionStrength = 0f   // big card: strong lensing would bend the edges behind it
        }
        val light = View(ctx).apply {
            background = GradientDrawable().apply { setColor(hl); cornerRadius = 20.dp.toFloat() }; alpha = 0f
        }
        card.addView(light, FrameLayout.LayoutParams(cardW - pad * 2, rowH).apply { setMargins(pad, pad, pad, 0) })
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        val rows = items.map { m ->
            val c = if (m.danger) danger else ink
            LinearLayout(ctx).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(16.dp, 0, 16.dp, 0)
                addView(TextView(ctx).apply { text = m.label; textSize = 16f; typeface = face; setTextColor(c); maxLines = 1 }, LinearLayout.LayoutParams(0, -2, 1f))
                if (m.icon != 0) addView(ImageView(ctx).apply { setImageResource(m.icon); setColorFilter(c) }, LinearLayout.LayoutParams(20.dp, 20.dp))
            }.also { col.addView(it, LinearLayout.LayoutParams(-1, rowH)) }
        }
        card.addView(col, FrameLayout.LayoutParams(cardW, cardH))      // fixed size: the card reveals it, nothing re-wraps while it grows

        // ---- geometry in root coordinates ----
        val a = IntArray(2); val r0 = IntArray(2)
        anchor.getLocationInWindow(a); root.getLocationInWindow(r0)
        val ax = a[0] - r0[0]; val ay = a[1] - r0[1]; val aw = anchor.width; val ah = anchor.height
        val rw = root.width; val rh = root.height
        val right = ax + aw / 2 > rw / 2
        val cx = (if (right) ax + aw - cardW else ax).coerceIn(8.dp, maxOf(8.dp, rw - cardW - 8.dp))
        val below = ay + cardH < rh - 24.dp
        val cy = (if (below) ay else ay + ah - cardH).coerceIn(0, maxOf(0, rh - cardH))
        val aCx = ax + aw / 2f; val aCy = ay + ah / 2f

        val lp = FrameLayout.LayoutParams(aw, ah)
        var rad = ah / 2f
        card.clipToOutline = true
        card.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, min(rad, min(v.width, v.height) / 2f)) }
        }
        val icon = if (anchorIcon != 0) ImageView(ctx).apply { setImageResource(anchorIcon); setColorFilter(ink) } else null
        if (icon != null) card.addView(icon, FrameLayout.LayoutParams(26.dp, 26.dp))     // positioned per frame: it rides the button's centre
        // button rect -> menu rect (root coordinates); the glass always spans a blend of the two
        val bl = ax.toFloat(); val bt = ay.toFloat(); val br = (ax + aw).toFloat(); val bb = (ay + ah).toFloat()
        val fl = cx.toFloat(); val ft = cy.toFloat(); val fr = (cx + cardW).toFloat(); val fb = (cy + cardH).toFloat()

        var closing = false; var handed = false; var last = 0L; var pending: (() -> Unit)? = null; var frames = 0

        /** One frame of the morph for the springs' raw values (slightly <0 on the close undershoot, slightly >1 on the open overshoot). */
        fun render(rx: Float, ry: Float = rx) {
            val g = ((rx + ry) / 2f).coerceIn(0f, 1f)
            // two springs: width and height travel on different ones, so the blob stretches and wobbles like a drop instead of scaling like a box
            var l = bl + (fl - bl) * rx; var r = br + (fr - br) * rx
            var t = bt + (ft - bt) * ry; var b = bb + (fb - bb) * ry
            val w = (r - l).coerceAtLeast(aw * 0.8f); val h = (b - t).coerceAtLeast(ah * 0.8f)
            val mx = (l + r) / 2f; val my = (t + b) / 2f
            l = mx - w / 2f; t = my - h / 2f
            rad = (ah / 2f + (radius - ah / 2f) * g).coerceIn(0f, min(w, h) / 2f)
            lp.leftMargin = l.toInt(); lp.topMargin = t.toInt(); lp.width = w.toInt(); lp.height = h.toInt()
            card.cornerRadius = rad
            card.layoutParams = lp; card.invalidateOutline()

            // the real button is covered by the blob (same glass, same icon): hide it after the first frame so nothing doubles up
            anchor.scaleX = 1f; anchor.scaleY = 1f
            anchor.alpha = if (!closing && frames < 2) 1f else 0f

            // the button's icon stays on the button's centre while the blob grows around it
            icon?.let {
                it.translationX = aCx - l - 13.dp; it.translationY = aCy - t - 13.dp
                it.alpha = (1f - g * 3f).coerceIn(0f, 1f)
            }
            // rows are laid out for the full card; keep them glued to the edge the card grows away from, and show them only once there is room
            val shift = if (right) w - cardW else 0f
            col.translationX = shift; light.translationX = shift
            rows.forEachIndexed { i, v ->
                val s = ((g - 0.12f - i * 0.04f) / 0.50f).coerceIn(0f, 1f)
                v.blurFx(1f - BlurTextTokens.inEase.getInterpolation(s), BlurDir.UP, 1)
            }
        }

        lay.addView(card, lp)
        root.addView(lay, FrameLayout.LayoutParams(-1, -1))
        card.pulse(2500)
        layer = lay
        val sx = MenuSpring().apply { target = 1f; stiffness = MenuSpring.OPEN_X_K; damping = MenuSpring.OPEN_X_D }
        val sy = MenuSpring().apply { target = 1f; stiffness = MenuSpring.OPEN_Y_K; damping = MenuSpring.OPEN_Y_D }
        fun finishClose() {
            root.removeView(lay); layer = null; closer = {}
            anchor.animate().cancel(); anchor.scaleX = 1f; anchor.scaleY = 1f; anchor.alpha = 1f
            pending?.invoke()
        }
        /** The blob has reached the button: the glass dissolves into it while the button springs the last bit back to size. */
        fun handoff() {
            layer = null; closer = {}
            // the button re-forms a touch small and springs out with a visible bounce: the drop landing back in its socket
            anchor.animate().cancel(); anchor.scaleX = 0.86f; anchor.scaleY = 0.86f; anchor.alpha = 1f
            val land = SpringInterpolator(0.5f, 24f)
            anchor.animate().scaleX(1f).scaleY(1f).setDuration(land.settleMs).setInterpolator(land).start()
            card.pulse(600)
            card.animate().alpha(0f).setDuration(120).setInterpolator(BlurTextTokens.outEase).withEndAction {
                root.removeView(lay); pending?.invoke()
            }.start()
        }
        val frame = object : Choreographer.FrameCallback {
            override fun doFrame(ns: Long) {
                if (layer !== lay) return
                if (last == 0L) last = ns
                val dt = ((ns - last) / 1e9f).coerceIn(0f, 0.034f); last = ns
                frames++
                sx.step(dt); sy.step(dt)
                if (closing && !handed && maxOf(sx.x, sy.x) <= 0.04f) { handed = true; render(0f); handoff(); return }   // the real button takes over
                render(sx.x, sy.x)
                if (closing || !(sx.settled && sy.settled)) Choreographer.getInstance().postFrameCallback(this)
                else { sx.x = sx.target; sx.v = 0f; sy.x = sy.target; sy.v = 0f; render(1f) }
            }
        }
        closer = close@{ then ->
            if (closing) return@close
            closing = true; pending = then
            light.animate().cancel(); light.animate().alpha(0f).setDuration(60).start()
            if (!animOn) { finishClose(); return@close }
            sx.target = 0f; sx.stiffness = MenuSpring.CLOSE_X_K; sx.damping = MenuSpring.CLOSE_X_D; sx.v += MenuSpring.CLOSE_VELOCITY_HINT
            sy.target = 0f; sy.stiffness = MenuSpring.CLOSE_Y_K; sy.damping = MenuSpring.CLOSE_Y_D; sy.v += MenuSpring.CLOSE_VELOCITY_HINT * 1.25f
            last = 0L
            Choreographer.getInstance().postFrameCallback(frame)
        }
        lay.setOnClickListener { dismiss() }

        // ---- sliding highlight ----
        var curRow = -1
        fun point(i: Int) {
            if (i == curRow) return
            val first = curRow < 0; curRow = i
            light.animate().cancel()
            if (i < 0) { light.animate().alpha(0f).setDuration(120).start(); return }
            val y = (i * rowH).toFloat()
            if (first) { light.translationY = y; light.scaleY = 1f; light.animate().alpha(1f).setDuration(90).start() }
            else { light.scaleY = 1.14f; light.animate().translationY(y).scaleY(1f).alpha(1f).setDuration(flow.settleMs).setInterpolator(flow).start() }
        }
        card.setOnTouchListener { _, e ->
            if (closing) return@setOnTouchListener true
            val i = if (e.y < pad) -1 else ((e.y - pad) / rowH).toInt().let { if (it in items.indices) it else -1 }
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> point(i)
                MotionEvent.ACTION_UP -> if (i >= 0) closer(items[i].act) else point(-1)
                MotionEvent.ACTION_CANCEL -> point(-1)
            }
            true
        }

        // ---- open ----
        if (!animOn) { sx.x = 1f; sy.x = 1f; frames = 9; render(1f); anchor.alpha = 0f; return }
        render(0f)
        Choreographer.getInstance().postFrameCallback(frame)
    }
}
