package dev.pillboard.keyboard

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

/**
 * The few, soft sounds of Typing Wrapped (assets/wrapped, built by tools/gen_wrapped_sounds.py). All of them are in D major
 * pentatonic, so they never fight each other: a breath when the card rises, a turn, grains of foil, a glass glide for the
 * scan, a bell for "verified", then one pluck per slide that climbs the scale, and a short arpeggio on the last one.
 * Everything else that moves has a small one too, except the drifting background rings, which stay silent.
 * They play as system sounds, so the phone's silent mode mutes them; [PREF] turns them off.
 */
internal object WrappedSound {
    const val PREF = "wrapped_sound"

    enum class Cue(val file: String, val vol: Float) {
        INTRO("intro", 0.32f), FLIP("flip", 0.38f), SCRATCH1("scratch1", 0.30f), SCRATCH2("scratch2", 0.30f),
        SCAN("scan", 0.20f), OK("ok", 0.55f), NO("no", 0.48f), SLIDE("slide", 0.42f), END("end", 0.55f),
        // the small ones: things settling, numbers counting, bars filling, the slide changing, the foil letting go
        RISE("rise", 0.17f), TICK("tick", 0.13f), FILL("fill", 0.20f), SWISH("swish", 0.20f), FOIL("foil", 0.30f),
        // the last ones: the card's check drawing itself, a finger holding the story, a chart bar rising
        CHECK("check", 0.24f), HOLD("hold", 0.20f), BAR("bar", 0.15f),
    }

    private val SMALL = setOf(Cue.RISE, Cue.TICK, Cue.SCRATCH1, Cue.SCRATCH2, Cue.SWISH, Cue.HOLD, Cue.BAR)
    private var pool: SoundPool? = null
    private val ids = ConcurrentHashMap<Cue, Int>()
    private val ready = ConcurrentHashMap.newKeySet<Int>()
    private val streams = ConcurrentHashMap<Cue, Int>()
    @Volatile private var wanted: Cue? = null          // the intro can be asked for before its file has finished loading
    @Volatile private var wantedAt = 0L
    /** False once the recap has closed: sounds still queued behind a delay must not play (or reload the pool) after that. */
    @Volatile private var open = true

    /** Load everything ahead of the first sound (call off the main thread, or just before it is needed). */
    fun warm(c: Context) { ensure(c) }

    @Synchronized
    private fun ensure(c: Context): SoundPool {
        pool?.let { return it }
        val app = c.applicationContext
        val sp = SoundPool.Builder()
            .setMaxStreams(8)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .build()
        sp.setOnLoadCompleteListener { p, id, status ->
            if (status != 0) return@setOnLoadCompleteListener
            ready.add(id)
            val w = wanted
            if (w != null && ids[w] == id && SystemClock.uptimeMillis() - wantedAt < 900L) { wanted = null; start(p, w, 1f, 1f) }
        }
        pool = sp
        for (cue in Cue.values()) {
            val id = try { app.assets.openFd("wrapped/${cue.file}.wav").use { sp.load(it, 1) } } catch (_: Exception) { 0 }
            if (id != 0) ids[cue] = id
        }
        return sp
    }

    private fun start(sp: SoundPool, cue: Cue, rate: Float, gain: Float) {
        val id = ids[cue] ?: return
        val v = (cue.vol * gain).coerceIn(0f, 1f)
        val s = sp.play(id, v, v, if (cue in SMALL) 1 else 2, 0, rate.coerceIn(0.5f, 2f))      // when streams run out, a tick goes before a glide
        if (s != 0) streams[cue] = s
    }

    /** The recap opens: sounds may play again. */
    fun begin() { open = true }

    /** One sound from Settings, to hear what the switch does. */
    fun preview(c: Context) { open = true; play(c, Cue.OK) }

    fun play(c: Context, cue: Cue, rate: Float = 1f, gain: Float = 1f) {
        if (!open || !Prefs.bool(c, PREF, true)) return
        val sp = ensure(c)
        val id = ids[cue] ?: return
        if (id !in ready) {
            if (cue == Cue.INTRO) { wantedAt = SystemClock.uptimeMillis(); wanted = cue }      // plays the moment it is loaded, if that is soon
            return
        }
        start(sp, cue, rate, gain)
    }

    fun stop(cue: Cue) { streams.remove(cue)?.let { pool?.stop(it) } }

    @Synchronized
    fun release() { open = false; wanted = null; pool?.release(); pool = null; ids.clear(); ready.clear(); streams.clear() }

    // D major pentatonic, in semitones above D: the slide pluck climbs it, one step per slide
    private val STEPS = intArrayOf(0, 2, 4, 7, 9, 12, 14, 16, 19, 21)

    /** The pluck is recorded at D5; this bends it to the slide's step, starting an octave below. */
    fun slideRate(i: Int): Float = 0.5f * Math.pow(2.0, STEPS[i.coerceIn(0, STEPS.lastIndex)] / 12.0).toFloat()

    /** The bar sound for the i-th bar of a chart: the same scale, so the bars climb it like the slides do. */
    fun barRate(i: Int): Float = 0.75f * Math.pow(2.0, STEPS[i.coerceIn(0, STEPS.lastIndex)] / 12.0).toFloat()
}
