package dev.pillboard.keyboard

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import androidx.core.graphics.ColorUtils
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * How a custom theme borrows from the wallpaper.
 * TINT: a frosted shell tinted by the wallpaper, neutral keys. PALETTE: shell, keys, special keys and accent each take a tone.
 * WINDOW: the wallpaper itself, blurred and dimmed, shows through the shell.
 */
enum class WallShell(val id: String, val label: String) {
    OFF("off", "Off"), TINT("tint", "Tint"), PALETTE("palette", "Palette"), WINDOW("window", "Window");

    /** Window paints a layer behind the keys; the others only recolour. */
    val paintsLayer: Boolean get() = this == WINDOW

    companion object { fun of(id: String?) = values().firstOrNull { it.id == id } ?: OFF }
}

internal object Wallpaper {
    /** Used when the system gives no wallpaper colours (some launchers, live wallpapers, API 26). */
    val FALLBACK = intArrayOf(0xFF5B7DB1.toInt(), 0xFF7C6BA8.toInt(), 0xFF4FA3A5.toInt())

    private var tonesAt = 0L
    private var tonesCache: IntArray? = null

    /** Primary, secondary and tertiary colour of the home-screen wallpaper (asked of the system at most every few seconds: a builder rebuilds the theme on every slider tick). */
    fun tones(c: Context): IntArray {
        val now = SystemClock.uptimeMillis()
        tonesCache?.let { if (now - tonesAt < 3000L) return it }
        return readTones(c).also { tonesCache = it; tonesAt = now }
    }

    private fun readTones(c: Context): IntArray {
        if (Build.VERSION.SDK_INT < 27) return FALLBACK
        return try {
            val wc = WallpaperManager.getInstance(c).getWallpaperColors(WallpaperManager.FLAG_SYSTEM) ?: return FALLBACK
            val p = wc.primaryColor.toArgb(); val s = wc.secondaryColor?.toArgb() ?: p; val t = wc.tertiaryColor?.toArgb() ?: s
            intArrayOf(p or 0xFF000000.toInt(), s or 0xFF000000.toInt(), t or 0xFF000000.toInt())
        } catch (_: Throwable) { FALLBACK }
    }

    private fun hsl(color: Int, sat: Float, light: Float): Int {
        val a = FloatArray(3); ColorUtils.colorToHSL(color, a)
        a[1] = sat.coerceIn(0f, 1f); a[2] = light.coerceIn(0f, 1f)
        return ColorUtils.HSLToColor(a)
    }
    private fun satOf(color: Int): Float { val a = FloatArray(3); ColorUtils.colorToHSL(color, a); return a[1] }
    private fun ink(bg: Int): Int {
        val dark = 0xFF111111.toInt()
        return if (ColorUtils.calculateContrast(dark, bg) >= ColorUtils.calculateContrast(Color.WHITE, bg)) dark else Color.WHITE
    }

    /**
     * The nine colours of a theme with a wallpaper shell: shell, keys, text, special keys, accent and pressed key follow the
     * wallpaper (day or night as the system is); outline, shadow and texture stay as the theme has them. Text is always
     * picked for contrast against the key it sits on.
     */
    fun resolve(c: Context, wall: WallShell, base: IntArray): IntArray {
        if (wall == WallShell.OFF) return base
        val night = KbMode.night(c)
        val (p, s, t) = tones(c).let { Triple(it[0], it[1], it[2]) }
        val layered = wall.paintsLayer
        val white = Color.WHITE
        val bg: Int; val key: Int; val special: Int; val pressed: Int
        if (wall == WallShell.PALETTE) {
            bg = hsl(p, min(max(satOf(p), 0.28f), 0.55f), if (night) 0.12f else 0.90f)
            key = hsl(s, min(max(satOf(s), 0.18f), 0.40f), if (night) 0.22f else 0.97f)
            special = hsl(t, min(max(satOf(t), 0.20f), 0.45f), if (night) 0.30f else 0.84f)
            pressed = hsl(s, min(max(satOf(s), 0.25f), 0.50f), if (night) 0.38f else 0.76f)
        } else {
            bg = hsl(p, min(satOf(p), 0.34f), if (night) (if (layered) 0.08f else 0.14f) else (if (layered) 0.92f else 0.86f))
            key = if (night) ColorUtils.blendARGB(bg, white, 0.10f) else ColorUtils.blendARGB(bg, white, 0.60f)
            special = if (night) ColorUtils.blendARGB(bg, white, 0.18f) else ColorUtils.blendARGB(bg, white, 0.34f)
            pressed = if (night) ColorUtils.blendARGB(key, white, 0.18f) else ColorUtils.blendARGB(key, Color.BLACK, 0.12f)
        }
        val accent = hsl(p, max(satOf(p), 0.50f), if (night) 0.70f else 0.42f)
        val out = base.copyOf()
        out[ColorSlot.BG.ordinal] = bg; out[ColorSlot.KEY.ordinal] = key
        out[ColorSlot.TEXT.ordinal] = ink(key); out[ColorSlot.SPECIAL.ordinal] = special
        out[ColorSlot.ACCENT.ordinal] = accent; out[ColorSlot.PRESSED.ordinal] = pressed
        out[ColorSlot.LINE.ordinal] = ColorUtils.setAlphaComponent(ink(key), 0x22)
        return out
    }

    // ---- the wallpaper itself, for the Window shell: a tiny blurred copy, made once per wallpaper ----
    private var cache: Bitmap? = null
    private var cacheId = Int.MIN_VALUE
    private var failedAt = 0L

    /**
     * A small, soft copy of the wallpaper (null when the system will not hand it to an app, which is the normal case on
     * newer Android without storage access: the caller then paints the colour mesh instead).
     */
    fun soft(c: Context): Bitmap? {
        // a refusal is remembered for a minute, or every rebuild of the theme would hit the exception again
        if (failedAt != 0L && SystemClock.uptimeMillis() - failedAt < 60_000L) return null
        return try {
            val wm = WallpaperManager.getInstance(c)
            val id = try { wm.getWallpaperId(WallpaperManager.FLAG_SYSTEM) } catch (_: Throwable) { -1 }
            cache?.let { if (id == cacheId && !it.isRecycled) return it }
            val d = wm.drawable ?: throw IllegalStateException("no wallpaper")
            val dw = d.intrinsicWidth; val dh = d.intrinsicHeight
            if (dw <= 0 || dh <= 0) throw IllegalStateException("empty wallpaper")
            val w1 = 96; val h1 = max(1, w1 * dh / dw)
            val big = Bitmap.createBitmap(w1, h1, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, w1, h1); d.draw(Canvas(big))
            // down to a quarter and drawn back up with filtering: a cheap, smooth blur
            val small = Bitmap.createScaledBitmap(big, max(8, w1 / 4), max(8, h1 / 4), true)
            big.recycle()
            cache = small; cacheId = id; failedAt = 0L
            small
        } catch (_: Throwable) { failedAt = SystemClock.uptimeMillis(); null }
    }
}

/**
 * What a Window shell paints behind the keys, clipped to the shell by the caller. The shell's own fill is
 * translucent on top of it, so the layer only needs to be a pleasant, low-contrast backdrop; a scrim keeps keys readable.
 */
internal class WallpaperLayer(private val c: Context, private val wall: WallShell, private val base: Int, private val dark: Boolean) {
    private val tones = Wallpaper.tones(c)
    private val bmp: Bitmap? = if (wall == WallShell.WINDOW) Wallpaper.soft(c) else null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val src = Rect()

    fun draw(canvas: Canvas, r: RectF) {
        if (bmp != null) { photo(canvas, r); return }
        mesh(canvas, r)
    }

    private fun photo(canvas: Canvas, r: RectF) {
        val bw = bmp!!.width; val bh = bmp.height
        // fill the shell with the middle of the wallpaper, keeping its proportions
        val ra = r.width() / r.height(); val ba = bw.toFloat() / bh
        if (ba > ra) { val w = (bh * ra).toInt(); src.set((bw - w) / 2, 0, (bw + w) / 2, bh) }
        else { val h = (bw / ra).toInt(); src.set(0, (bh - h) / 2, bw, (bh + h) / 2) }
        paint.shader = null; paint.color = Color.WHITE
        canvas.drawBitmap(bmp, src, r, paint)
        paint.color = if (dark) 0x80000000.toInt() else 0x66FFFFFF     // scrim: text and keys stay legible on a busy wallpaper
        canvas.drawRect(r, paint)
    }

    private fun mesh(canvas: Canvas, r: RectF) {
        paint.shader = null; paint.color = base or 0xFF000000.toInt()
        canvas.drawRect(r, paint)
        val tm = 0f      // still: the mesh only stands in when the system will not share the wallpaper itself
        val w = r.width(); val h = r.height(); val big = max(w, h) * 0.75f
        val glow = if (dark) 0x99 else 0x77
        for (i in 0..2) {
            val a = tm * (0.22f + 0.07f * i) + i * 2.1f
            val cx = r.left + w * (0.5f + 0.42f * cos(a)); val cy = r.top + h * (0.5f + 0.38f * sin(a * 1.3f))
            val col = tones[i]
            paint.shader = RadialGradient(cx, cy, big, ColorUtils.setAlphaComponent(col, glow), ColorUtils.setAlphaComponent(col, 0), Shader.TileMode.CLAMP)
            canvas.drawRect(r, paint)
        }
        paint.shader = null
    }
}
