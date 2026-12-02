package dev.pillboard.keyboard

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

/**
 * The few, soft sounds of Typing Wrapped (assets/wrapped, built by tools/gen_wrapped_sounds.py). All of them are in D major
 * pentatonic, so they never fight each other: a breath when the card rises, a turn, grains of foil, a glass glide for the
 * scan, a bell for "verified", then one pluck per slide that climbs the scale, and a short arpeggio on the last one.
 * Everything else that moves has a small one too, and a quiet pad runs under the whole story. The drifting rings themselves make no sound.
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
        // the pad under the whole story: loops, fades in on the first slide and out on the last
        AMBIENT("ambient", 0.11f),
        // the fill glide has a voice for each chart slide, every one starting a step higher up the scale
        FILL1("fill1", 0.20f), FILL2("fill2", 0.20f), FILL3("fill3", 0.20f), FILL4("fill4", 0.20f),
    }

    private val SMALL = setOf(Cue.RISE, Cue.TICK, Cue.SCRATCH1, Cue.SCRATCH2, Cue.SWISH, Cue.HOLD, Cue.BAR)
    private var pool: SoundPool? = null
    private val ids = ConcurrentHashMap<Cue, Int>()
    private val ready = ConcurrentHashMap.newKeySet<Int>()
    private val streams = ConcurrentHashMap<Cue, Int>()
    private val main = Handler(Looper.getMainLooper())
    // the ambient pad: one looping stream whose volume is ramped by hand (SoundPool has no fades)
    private var amb = 0
    private var ambLevel = 0f; private var ambFrom = 0f; private var ambTo = 0f
    private var ambAt = 0L; private var ambMs = 1L
    private var wantAmb = false
    private val ambStep = object : Runnable {
        override fun run() {
            val sp = pool ?: return
            val t = ((SystemClock.uptimeMillis() - ambAt).toFloat() / ambMs).coerceIn(0f, 1f)
            ambLevel = ambFrom + (ambTo - ambFrom) * t
            val v = (Cue.AMBIENT.vol * ambLevel).coerceIn(0f, 1f)
            if (amb != 0) sp.setVolume(amb, v, v)
            if (t < 1f) main.postDelayed(this, 40L)
            else if (ambTo == 0f && amb != 0) { sp.stop(amb); amb = 0 }
        }
    }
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
            .setMaxStreams(10)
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
            if (ids[Cue.AMBIENT] == id) main.post { lateAmbient(p) }      // the pad was asked for before its file had loaded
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

    private fun ramp(to: Float, ms: Long) {
        ambFrom = ambLevel; ambTo = to; ambAt = SystemClock.uptimeMillis(); ambMs = ms.coerceAtLeast(1L)
        main.removeCallbacks(ambStep); main.post(ambStep)
    }

    private fun lateAmbient(p: SoundPool) {
        if (!open || pool !== p || !wantAmb || amb != 0) return
        val id = ids[Cue.AMBIENT] ?: return
        amb = p.play(id, 0f, 0f, 3, -1, 1f)      // priority 3: other sounds never push it out
        if (amb != 0) ramp(ambTo, 1200L)
    }

    /** The pad under the story: [level] 0..1, reached over [ms]. Call on the main thread. Level 0 fades it out and stops it. */
    fun ambient(c: Context, level: Float, ms: Long) {
        if (level <= 0f) { wantAmb = false; if (amb != 0) ramp(0f, ms); return }
        if (!open || !Prefs.bool(c, PREF, true)) return
        val sp = ensure(c)
        wantAmb = true
        val id = ids[Cue.AMBIENT] ?: return
        if (amb == 0 && id in ready) amb = sp.play(id, 0f, 0f, 3, -1, 1f)
        ramp(level.coerceAtMost(1f), ms)
    }

    fun stop(cue: Cue) { streams.remove(cue)?.let { pool?.stop(it) } }

    @Synchronized
    fun release() {
        open = false; wanted = null; wantAmb = false; main.removeCallbacks(ambStep); amb = 0; ambLevel = 0f
        pool?.release(); pool = null; ids.clear(); ready.clear(); streams.clear()
    }

    // D major pentatonic, in semitones above D: the slide pluck climbs it, one step per slide
    private val STEPS = intArrayOf(0, 2, 4, 7, 9, 12, 14, 16, 19, 21)

    /** The pluck is recorded at D5; this bends it to the slide's step, starting an octave below. */
    fun slideRate(i: Int): Float = 0.5f * Math.pow(2.0, STEPS[i.coerceIn(0, STEPS.lastIndex)] / 12.0).toFloat()

    /** The fill glide of the n-th chart slide (0 is the original voice). */
    fun fillCue(n: Int): Cue = when (n) { 1 -> Cue.FILL1; 2 -> Cue.FILL2; 3 -> Cue.FILL3; 4 -> Cue.FILL4; else -> Cue.FILL }

    /** The bar sound for the i-th bar of a chart: the same scale, so the bars climb it like the slides do. */
    fun barRate(i: Int): Float = 0.75f * Math.pow(2.0, STEPS[i.coerceIn(0, STEPS.lastIndex)] / 12.0).toFloat()
}
