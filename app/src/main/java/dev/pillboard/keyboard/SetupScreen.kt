package dev.pillboard.keyboard

import android.animation.ArgbEvaluator
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.transition.AutoTransition
import android.transition.ChangeBounds
import android.transition.TransitionManager
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.button.MaterialButton
import kotlin.math.max
import kotlin.math.min

/**
 * First-run setup, a full-screen layer over the settings Home: Welcome, Username, Turn the keyboard on, All set.
 * A flat backdrop of hairline rings glides to a new layout on every step (no glows), each page's pieces spring in one after another, the username
 * becomes keycaps that pop in as you type, and the last step ends in a Glimkey card with your @name on it.
 * See [Profile] for what the username does.
 */
internal class SetupScreen(
    private val act: Activity,
    private val ui: SettingsUi,
    startStep: Int,
    private val draft: String,
    private val onDone: () -> Unit,
) : FrameLayout(act) {

    private enum class Step { WELCOME, NAME, KEYBOARD, DONE }
    private class Built(val root: View, val kids: List<View>)

    private val steps = Step.values()
    private var step = steps[startStep.coerceIn(0, steps.size - 1)]
    private var started = false
    private var lockUntil = 0L
    private var inTop = 0
    private var inBottom = 0

    // gentle springs: a reveal should feel like liquid settling, not snapping
    private val soft = SpringInterpolator(0.80f, 13f)
    private val bouncy = SpringInterpolator(0.55f, 24f)
    private val bold = ResourcesCompat.getFont(act, R.font.gsr_bold)

    private val backdrop = SetupBackdrop(act, ui.primary, ui.tertiary, ui.secondaryContainer, ui.pageBg, ui.night)
    private val stage = FrameLayout(act)
    private val dots = LinearLayout(act)
    private val dotViews = ArrayList<View>()
    private val bar = LinearLayout(act)
    private val backBtn: MaterialButton = ui.button("Back", false) { goBack() }
    private val next: MaterialButton = ui.button("Get started", true) { goNext() }
    private var page: View? = null

    // username page
    private var input: EditText? = null
    private var caps: LinearLayout? = null
    private var ghost: View? = null
    private var nameStatus: BlurTextView? = null
    private var nameCount: TextView? = null
    private var fieldView: View? = null
    private var fieldBg: GradientDrawable? = null
    private var strokeAnim: ValueAnimator? = null
    private var curStroke = ui.hairline
    private var targetStroke = ui.hairline
    private var focused = false
    private var lastValid = false

    // keyboard page
    private var setEnabledRow: ((Boolean) -> Unit)? = null
    private var setActiveRow: ((Boolean) -> Unit)? = null
    private var switchRow: View? = null
    private var kbActive = false

    // done page
    private var cardView: GlimkeyCardView? = null

    init {
        isClickable = true                      // the layer swallows touches meant for the settings under it
        setBackgroundColor(ui.pageBg)
        addView(backdrop, LayoutParams(-1, -1))
        addView(stage, LayoutParams(-1, -1))

        dots.orientation = LinearLayout.HORIZONTAL; dots.gravity = Gravity.CENTER_VERTICAL
        for (i in steps.indices) {
            val d = View(act).apply { background = GradientDrawable().apply { cornerRadius = 10.dp.toFloat(); setColor(ui.primary) } }
            dotViews += d
            dots.addView(d, LinearLayout.LayoutParams(if (i == step.ordinal) 24.dp else 8.dp, 8.dp).apply { marginStart = if (i == 0) 0 else 6.dp })
            d.alpha = if (i == step.ordinal) 1f else if (i < step.ordinal) 0.55f else 0.25f
        }
        dots.alpha = 0f
        addView(dots, LayoutParams(-2, 8.dp, Gravity.TOP or Gravity.CENTER_HORIZONTAL))

        bar.orientation = LinearLayout.HORIZONTAL
        bar.addView(backBtn, LinearLayout.LayoutParams(-2, 56.dp).apply { marginEnd = 10.dp })
        bar.addView(next, LinearLayout.LayoutParams(0, 56.dp, 1f))
        backBtn.visibility = if (step == Step.NAME || step == Step.KEYBOARD) View.VISIBLE else View.GONE
        bar.alpha = 0f
        addView(bar, LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(20.dp, 0, 20.dp, 0) })

        backdrop.moveTo(step.ordinal)
    }

    // ---------- public surface used by SettingsActivity ----------

    fun setInsets(top: Int, bottom: Int) {
        inTop = top; inBottom = bottom
        (dots.layoutParams as LayoutParams).topMargin = top + 22.dp
        (bar.layoutParams as LayoutParams).bottomMargin = bottom + 16.dp
        stage.setPadding(0, top + 50.dp, 0, bottom + 16.dp + 56.dp + 8.dp)
        dots.requestLayout(); bar.requestLayout()
    }

    /** Begin: the first page springs in. Safe to call more than once. */
    fun start(delay: Long = 0L) {
        if (started) return
        started = true
        show(step, 1, delay)
        if (animationsOn(act)) {
            dots.animate().alpha(1f).setStartDelay(delay + 120).setDuration(400).start()
            bar.translationY = 40.dp.toFloat()
            bar.animate().alpha(1f).translationY(0f).setStartDelay(delay + 260).setDuration(soft.settleMs).setInterpolator(soft).start()
        } else { dots.alpha = 1f; bar.alpha = 1f }
    }

    fun stepIndex() = step.ordinal
    fun draftName(): String = input?.text?.toString() ?: draft

    /** System Back: one step back; false means "not mine" (first page, leave the app). */
    fun back(): Boolean = when (step) {
        Step.WELCOME -> false
        Step.DONE -> true
        else -> { goBack(); true }
    }

    /** Back from Android's keyboard settings: re-read what is enabled. */
    fun refresh() { if (step == Step.KEYBOARD) refreshKeyboard() }

    // The keyboard picker is a system dialog: the activity never pauses, so onResume never fires after a pick.
    // Watch the system setting itself, re-check when the window regains focus, and poll for a few seconds as a fallback.
    private val imeObserver = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { refresh() }
    }
    private var polls = 0
    private val poll = object : Runnable {
        override fun run() {
            refresh()
            if (step == Step.KEYBOARD && !kbActive && polls++ < 40) postDelayed(this, 400)
        }
    }

    private fun watchPick() { polls = 0; removeCallbacks(poll); postDelayed(poll, 400) }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        act.contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.DEFAULT_INPUT_METHOD), false, imeObserver)
        act.contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ENABLED_INPUT_METHODS), false, imeObserver)
    }

    override fun onDetachedFromWindow() {
        act.contentResolver.unregisterContentObserver(imeObserver)
        removeCallbacks(poll)
        super.onDetachedFromWindow()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) refresh()
    }

    // ---------- navigation ----------

    private fun locked(): Boolean {
        val now = SystemClock.uptimeMillis()
        if (now < lockUntil) return true
        lockUntil = now + 340
        return false
    }

    private fun goNext() {
        if (locked()) return
        when (step) {
            Step.WELCOME -> show(Step.NAME, 1)
            Step.NAME -> {
                val n = input?.text?.toString().orEmpty()
                if (Profile.check(n) != Profile.Check.OK) { fieldView?.let { shake(it) }; lockUntil = 0L; return }
                Profile.setName(act, n)
                show(Step.KEYBOARD, 1)
            }
            Step.KEYBOARD -> show(Step.DONE, 1)
            Step.DONE -> onDone()
        }
    }

    private fun goBack() {
        if (locked()) return
        val prev = steps[max(step.ordinal - 1, 0)]
        if (prev != step) show(prev, -1)
    }

    /** Swap to [to]: the old page drifts away, the new one's pieces spring in one by one, the backdrop glides. */
    private fun show(to: Step, dir: Int, baseDelay: Long = 0L) {
        val was = step
        if (was == Step.NAME && to != Step.NAME) hideIme()
        step = to
        val old = page
        if (old != null) {
            old.animate().cancel()
            if (animationsOn(act)) {
                old.animate().alpha(0f).translationX(-28.dp.toFloat() * dir).scaleX(0.97f).scaleY(0.97f)
                    .setDuration(220).setInterpolator(BlurTextTokens.outEase).withEndAction { stage.removeView(old) }.start()
            } else stage.removeView(old)
        }
        val built = when (to) {
            Step.WELCOME -> welcomeBuilt()
            Step.NAME -> nameBuilt()
            Step.KEYBOARD -> keyboardBuilt()
            Step.DONE -> doneBuilt()
        }
        stage.addView(built.root, FrameLayout.LayoutParams(-1, -1))
        page = built.root
        built.kids.forEachIndexed { i, v -> v.pop(baseDelay + 140L + i * 85L) }
        updateDots(animate = was != to)
        updateBar(was)
        backdrop.moveTo(to.ordinal)
        when (to) {
            Step.NAME -> postDelayed({
                if (step == Step.NAME) {
                    input?.requestFocus()
                    (act.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(input, 0)
                }
            }, baseDelay + 480L)
            Step.KEYBOARD -> refreshKeyboard()
            Step.DONE -> {
                Profile.markDone(act)
                val c = cardView
                postDelayed({
                    c?.play()
                    performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS)
                }, baseDelay + 420L)
            }
            else -> {}
        }
    }

    private fun hideIme() {
        (act.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(windowToken, 0)
        input?.clearFocus()
    }

    private fun updateDots(animate: Boolean) {
        dotViews.forEachIndexed { i, d ->
            val to = if (i == step.ordinal) 24.dp else 8.dp
            val a = if (i == step.ordinal) 1f else if (i < step.ordinal) 0.55f else 0.25f
            val lp = d.layoutParams as LinearLayout.LayoutParams
            if (!animate || !animationsOn(act)) { lp.width = to; d.layoutParams = lp; d.alpha = a; return@forEachIndexed }
            ValueAnimator.ofInt(lp.width, to).apply {
                duration = soft.settleMs; interpolator = soft
                addUpdateListener { lp.width = max(1, it.animatedValue as Int); d.layoutParams = lp }
                start()
            }
            d.animate().alpha(a).setDuration(260).start()
        }
    }

    private fun updateBar(was: Step) {
        val showBack = step == Step.NAME || step == Step.KEYBOARD
        if (was != step && animationsOn(act) && started) {
            TransitionManager.beginDelayedTransition(bar, AutoTransition().apply { duration = 280; interpolator = soft })
        }
        backBtn.visibility = if (showBack) View.VISIBLE else View.GONE
        when (step) {
            Step.WELCOME -> setNextText("Get started")
            Step.NAME -> setNextText("Continue")
            Step.KEYBOARD -> setNextText(if (kbActive) "Continue" else "Skip for now")
            Step.DONE -> setNextText("Start typing")
        }
        if (step != Step.NAME) { next.isEnabled = true; next.animate().cancel(); next.alpha = 1f }
    }

    private fun setNextText(t: String) {
        if (next.text.toString() == t) return
        if (!animationsOn(act) || !started) { next.text = t; return }
        next.animate().cancel()
        next.animate().alpha(0f).setDuration(110).withEndAction {
            next.text = t
            next.animate().alpha(if (next.isEnabled) 1f else 0.4f).setDuration(180).start()
        }.start()
    }

    // ---------- little builders ----------

    private fun txt(s: String, size: Float, color: Int, heavy: Boolean = false) = TextView(act).apply {
        text = s; textSize = size; setTextColor(color); gravity = Gravity.CENTER
        if (heavy) bold?.let { typeface = it }
    }

    private fun column() = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        setPadding(28.dp, 8.dp, 28.dp, 8.dp)
        clipChildren = false
    }

    private fun scrolling(col: LinearLayout): ScrollView = ScrollView(act).apply {
        isFillViewport = true; isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER
        clipChildren = false; clipToPadding = false
        addView(col, FrameLayout.LayoutParams(-1, -2))
    }

    private fun lp(w: Int, h: Int, top: Int = 0) = LinearLayout.LayoutParams(w, h).apply { topMargin = top }

    private fun View.pop(delay: Long) {
        if (!animationsOn(act)) return
        animate().cancel()
        alpha = 0f; translationY = 26.dp.toFloat(); scaleX = 0.96f; scaleY = 0.96f
        animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
            .setStartDelay(delay).setDuration(soft.settleMs).setInterpolator(soft).start()
    }

    private fun breathe(v: View) {
        if (!animationsOn(act)) return
        val a = ValueAnimator.ofFloat(1f, 1.06f).apply {
            duration = 2200; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            addUpdateListener { val s = it.animatedValue as Float; v.scaleX = s; v.scaleY = s }
        }
        v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(x: View) {}
            override fun onViewDetachedFromWindow(x: View) { a.cancel() }
        })
        a.start()
    }

    private fun shake(v: View) {
        if (!animationsOn(act)) return
        ObjectAnimator.ofFloat(v, "translationX", 0f, -10.dp.toFloat(), 9.dp.toFloat(), -6.dp.toFloat(), 4.dp.toFloat(), 0f).apply { duration = 320; start() }
    }

    // ---------- 1. welcome ----------

    private fun welcomeBuilt(): Built {
        val col = column()
        val hero = FrameLayout(act).apply { clipChildren = false }
        hero.addView(OrbitView(act, ui.primary, ui.tertiary, ui.hairline), FrameLayout.LayoutParams(-1, -1))
        val logo = ImageView(act).apply { setImageResource(R.drawable.ic_brand); scaleType = ImageView.ScaleType.FIT_CENTER }
        hero.addView(logo, FrameLayout.LayoutParams(84.dp, 88.dp, Gravity.CENTER))
        breathe(logo)
        val title = txt("Welcome to\nGlimkey", 34f, ui.onSurface, true).apply { setLineSpacing(0f, 1.05f) }
        val sub = txt("A keyboard that feels like liquid glass. Let's set it up in under a minute.", 16f, ui.onSurfaceVar).apply { setLineSpacing(0f, 1.12f) }
        fun chip(s: String) = ui.badge().apply { text = s; textSize = 13f }
        val chips = LinearLayout(act).apply {
            gravity = Gravity.CENTER
            addView(chip("Liquid glass"), lp(-2, -2).apply { marginEnd = 6.dp })
            addView(chip("On-device"), lp(-2, -2).apply { marginStart = 6.dp })
        }
        col.addView(hero, lp(230.dp, 230.dp))
        col.addView(title, lp(-1, -2, 12.dp))
        col.addView(sub, lp(-1, -2, 12.dp))
        col.addView(chips, lp(-2, -2, 20.dp))
        return Built(scrolling(col), listOf(hero, title, sub, chips))
    }

    // ---------- 2. username ----------

    private fun nameBuilt(): Built {
        val col = column()
        val title = txt("What should we\ncall you?", 30f, ui.onSurface, true).apply { setLineSpacing(0f, 1.05f) }
        val sub = txt("Pick a username. Glimkey greets you with it, and ;usn types it anywhere you write.", 15f, ui.onSurfaceVar).apply { setLineSpacing(0f, 1.12f) }

        // the name as keycaps, one pops in per letter
        val capsHost = FrameLayout(act).apply { clipChildren = false }
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; clipChildren = false }
        capsHost.addView(row, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        val gh = txt("yourname", 24f, ui.onSurfaceVar).apply { alpha = 0.5f }
        capsHost.addView(gh, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        caps = row; ghost = gh

        // the field
        val bg = GradientDrawable().apply { cornerRadius = 28.dp.toFloat(); setColor(ui.surface); setStroke(2.dp, ui.hairline) }
        fieldBg = bg; curStroke = ui.hairline; targetStroke = ui.hairline
        val field = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(20.dp, 0, 18.dp, 0); background = bg }
        fieldView = field
        val count = txt("0/${Profile.MAX}", 13f, ui.onSurfaceVar)
        nameCount = count
        val filter = InputFilter { src, start, end, dest, dstart, dend ->
            val sb = StringBuilder()
            for (i in start until end) if (Profile.allowed(src[i])) sb.append(src[i])
            var out = sb.toString()
            val room = Profile.MAX - (dest.length - (dend - dstart))
            if (out.length > room) out = out.substring(0, max(room, 0))
            if (out.length == end - start) null else { fieldView?.let { shake(it) }; out }
        }
        val edit = EditText(act).apply {
            background = null; setPadding(6.dp, 0, 8.dp, 0); textSize = 20f
            setTextColor(ui.onSurface); setHintTextColor(ui.onSurfaceVar); hint = "username"
            setSingleLine(); filters = arrayOf(filter)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_DONE
            bold?.let { typeface = it }
            setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_DONE) { goNext(); true } else false }
            setOnFocusChangeListener { _, f -> focused = f; renderName(text.toString(), true) }
        }
        input = edit
        field.addView(txt("@", 22f, ui.primary, true))
        field.addView(edit, LinearLayout.LayoutParams(0, -1, 1f))
        field.addView(count)

        val status = BlurTextView(act).apply { textSize = 13.5f; gravity = Gravity.CENTER; setTextColor(ui.onSurfaceVar) }
        nameStatus = status

        col.addView(title, lp(-1, -2))
        col.addView(sub, lp(-1, -2, 10.dp))
        col.addView(capsHost, lp(-1, 84.dp, 18.dp))
        col.addView(field, lp(-1, 60.dp, 8.dp))
        col.addView(status, lp(-1, -2, 12.dp))

        lastValid = false
        edit.setText(draft)
        edit.setSelection(edit.text.length)
        renderName(edit.text.toString(), false)
        edit.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { renderName(s?.toString().orEmpty(), true) }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        return Built(scrolling(col), listOf(title, sub, capsHost, field, status))
    }

    private fun renderName(name: String, animate: Boolean) {
        val c = Profile.check(name)
        val ok = c == Profile.Check.OK
        nameCount?.text = "${name.length}/${Profile.MAX}"
        val msg: String
        val tone: Int
        when (c) {
            Profile.Check.EMPTY -> { msg = "3 to 16 characters: letters, numbers, _ and ."; tone = ui.onSurfaceVar }
            Profile.Check.BAD_START -> { msg = "Start with a letter"; tone = ui.error }
            Profile.Check.SHORT -> { msg = "A little longer, at least ${Profile.MIN} characters"; tone = ui.onSurfaceVar }
            Profile.Check.OK -> { msg = "Looks good"; tone = ui.primary }
        }
        nameStatus?.setTextColor(tone)
        if (animate) nameStatus?.setTextBlur(msg, minGapMs = 120L) else nameStatus?.text = msg

        targetStroke = when {
            c == Profile.Check.BAD_START -> ui.error
            ok -> ui.primary
            focused -> ColorUtils.setAlphaComponent(ui.primary, 0x90)
            else -> ui.hairline
        }
        animateStroke(animate)
        syncCaps(name, animate)
        setNextEnabled(ok, animate)
        if (ok && !lastValid && animate) wave()
        lastValid = ok
    }

    private fun animateStroke(animate: Boolean) {
        val bg = fieldBg ?: return
        strokeAnim?.cancel()
        if (!animate || !animationsOn(act)) { curStroke = targetStroke; bg.setStroke(2.dp, curStroke); return }
        strokeAnim = ValueAnimator.ofObject(ArgbEvaluator(), curStroke, targetStroke).apply {
            duration = 220
            addUpdateListener { curStroke = it.animatedValue as Int; bg.setStroke(2.dp, curStroke) }
            start()
        }
    }

    private fun setNextEnabled(on: Boolean, animate: Boolean) {
        if (step != Step.NAME) return
        next.isEnabled = on
        next.animate().cancel()
        val a = if (on) 1f else 0.4f
        if (animate && animationsOn(act)) {
            if (on) { next.scaleX = 0.94f; next.scaleY = 0.94f }
            next.animate().alpha(a).scaleX(1f).scaleY(1f).setDuration(bouncy.settleMs).setInterpolator(bouncy).start()
        } else { next.alpha = a; next.scaleX = 1f; next.scaleY = 1f }
    }

    private fun capText(w: Int) = (w / resources.displayMetrics.density * 0.52f).coerceIn(11f, 24f)

    private fun cap(ch: Char, w: Int, h: Int) = TextView(act).apply {
        text = ch.toString(); gravity = Gravity.CENTER; setTextColor(ui.onSurface); textSize = capText(w)
        bold?.let { typeface = it }
        background = GradientDrawable().apply { cornerRadius = 11.dp.toFloat(); setColor(ui.surface); setStroke(1.dp, ui.hairline) }
        elevation = 3.dp.toFloat()
        layoutParams = LinearLayout.LayoutParams(w, h).apply { marginStart = 2.dp; marginEnd = 2.dp }
    }

    /** The row of keycaps follows the text: a new letter pops in, deleted ones leave, the others glide to re-centre. */
    private fun syncCaps(name: String, animate: Boolean) {
        val row = caps ?: return
        val n = name.length
        val avail = resources.displayMetrics.widthPixels - 56.dp
        val w = min(42.dp, (avail - n * 4.dp) / max(n, 1)).coerceAtLeast(16.dp)
        val h = (w * 1.2f).toInt()
        var keep = min(row.childCount, n)
        for (i in 0 until keep) if ((row.getChildAt(i) as TextView).text[0] != name[i]) { keep = i; break }
        val go = animate && animationsOn(act)
        if (go) TransitionManager.beginDelayedTransition(row, ChangeBounds().apply { duration = 240; interpolator = soft })
        while (row.childCount > keep) row.removeViewAt(row.childCount - 1)
        for (i in keep until n) {
            val c = cap(name[i], w, h)
            row.addView(c)
            if (go) popCap(c, (i - keep) * 30L)
        }
        for (i in 0 until row.childCount) {
            val c = row.getChildAt(i) as TextView
            val l = c.layoutParams as LinearLayout.LayoutParams
            if (l.width != w) { l.width = w; l.height = h; c.layoutParams = l; c.textSize = capText(w) }
        }
        ghost?.animate()?.alpha(if (n == 0) 0.5f else 0f)?.setDuration(180)?.start()
    }

    private fun popCap(c: View, delay: Long) {
        c.alpha = 0f; c.scaleX = 0.3f; c.scaleY = 0.3f; c.translationY = -14.dp.toFloat(); c.rotation = -10f
        c.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).rotation(0f)
            .setStartDelay(delay).setDuration(bouncy.settleMs).setInterpolator(bouncy).start()
        c.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    /** The name just became valid: the keycaps hop, left to right. */
    private fun wave() {
        val row = caps ?: return
        if (!animationsOn(act)) return
        for (i in 0 until row.childCount) {
            val v = row.getChildAt(i)
            v.animate().translationY(-10.dp.toFloat()).setStartDelay(i * 40L).setDuration(130).setInterpolator(BlurTextTokens.outEase).withEndAction {
                v.animate().translationY(0f).setStartDelay(0).setDuration(bouncy.settleMs).setInterpolator(bouncy).start()
            }.start()
        }
    }

    // ---------- 3. turn the keyboard on ----------

    private fun stepRow(n: Int, title: String, sub: String, label: String, onClick: () -> Unit): Pair<View, (Boolean) -> Unit> {
        val tint = ColorUtils.setAlphaComponent(ui.primary, 0x2A)
        val badge = TextView(act).apply {
            text = "$n"; gravity = Gravity.CENTER; textSize = 14f; setTextColor(ui.primary)
            bold?.let { typeface = it }
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(tint) }
        }
        val texts = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(txt(title, 16f, ui.onSurface, true).apply { gravity = Gravity.START })
            addView(txt(sub, 13f, ui.onSurfaceVar).apply { gravity = Gravity.START }, lp(-2, -2, 2.dp))
        }
        val btn = ui.button(label, true, compact = true) { onClick() }
        val row = LinearLayout(act).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(16.dp, 14.dp, 14.dp, 14.dp)
            addView(badge, LinearLayout.LayoutParams(32.dp, 32.dp).apply { marginEnd = 12.dp })
            addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = 8.dp })
            addView(btn, LinearLayout.LayoutParams(-2, 40.dp))
        }
        var done = false
        val set: (Boolean) -> Unit = { d ->
            if (d != done) {
                done = d
                (badge.background as GradientDrawable).setColor(if (d) ui.primary else tint)
                badge.setTextColor(if (d) ui.onPrimary else ui.primary)
                badge.text = if (d) "✓" else "$n"
                btn.text = if (d) "Done" else label
                btn.isEnabled = !d; btn.alpha = if (d) 0.5f else 1f
                if (d && animationsOn(act)) {
                    badge.scaleX = 0.4f; badge.scaleY = 0.4f
                    badge.animate().scaleX(1f).scaleY(1f).setDuration(bouncy.settleMs).setInterpolator(bouncy).start()
                }
            }
        }
        return row to set
    }

    private fun keyboardBuilt(): Built {
        val col = column()
        val keys = MiniKeys(act, ui.primary, ui.surface, ui.hairline, ui.night)
        val title = txt("Turn Glimkey on", 30f, ui.onSurface, true)
        val sub = txt("Two quick taps in Android settings. You can also do this later from Home.", 15f, ui.onSurfaceVar).apply { setLineSpacing(0f, 1.12f) }
        val (r1, s1) = stepRow(1, "Enable Glimkey", "Switch it on in the keyboard list", "Open") {
            act.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            watchPick()
        }
        val (r2, s2) = stepRow(2, "Switch to Glimkey", "Pick it as your keyboard", "Pick") {
            (act.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
            watchPick()
        }
        setEnabledRow = s1; setActiveRow = s2; switchRow = r2
        val card = ui.box(listOf(r1, r2), inset = 60.dp)
        col.addView(keys, lp(-1, 150.dp))
        col.addView(title, lp(-1, -2, 22.dp))
        col.addView(sub, lp(-1, -2, 10.dp))
        col.addView(card, lp(-1, -2, 22.dp))
        return Built(scrolling(col), listOf(keys, title, sub, card))
    }

    private fun refreshKeyboard() {
        val imm = act.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val enabled = imm.enabledInputMethodList.any { it.packageName == act.packageName }
        val active = Settings.Secure.getString(act.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.substringBefore('/') == act.packageName
        setEnabledRow?.invoke(enabled || active)
        setActiveRow?.invoke(active)
        switchRow?.animate()?.alpha(if (enabled || active) 1f else 0.55f)?.setDuration(200)?.start()
        kbActive = active
        if (step == Step.KEYBOARD) setNextText(if (active) "Continue" else "Skip for now")
    }

    // ---------- 4. all set ----------

    private fun doneBuilt(): Built {
        val col = column()
        val w = min(resources.displayMetrics.widthPixels - 56.dp, 320.dp)
        val card = GlimkeyCardView(act, Profile.name(act), ui.primary, ui.tertiary, ui.surface, ui.hairline, ui.onSurface, ui.onSurfaceVar, ui.night, bold)
        cardView = card
        val hi = txt("You're all set", 28f, ui.onSurface, true)
        val sub = txt("Type ;usn and a space to drop your name into any text, once Snippets is on under Extras.", 15f, ui.onSurfaceVar).apply { setLineSpacing(0f, 1.12f) }
        col.addView(card, lp(w, (w / 1.586f).toInt()))
        col.addView(hi, lp(-1, -2, 28.dp))
        col.addView(sub, lp(-1, -2, 10.dp))
        return Built(scrolling(col), listOf(card, hi, sub))
    }
}
