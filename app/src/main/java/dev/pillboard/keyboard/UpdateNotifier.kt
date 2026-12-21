package dev.pillboard.keyboard

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * "Tell me about updates" (Settings > Update, off by default). When the keyboard opens and the last check is more than a
 * day old, one small background check reads the newest release from GitHub (the same read as the Update page) and, if it
 * is a build you do not have yet, shows one quiet notification, once per build. No service, no alarm, no boot receiver:
 * it only ever runs because you opened the keyboard. Nothing about you is sent.
 */
internal object UpdateNotifier {
    const val ON = "update_notify"
    const val EXTRA_OPEN = "open_page"                 // the notification opens Settings straight on this page
    private const val LAST_HOUR = "update_notify_last"  // hours since 1970 of the last check
    private const val SEEN = "update_notify_seen"       // the newest build already announced
    private const val CHANNEL = "updates"
    private const val ID = 4401
    private const val EVERY_H = 24
    private const val RETRY_AFTER_H = 4                 // after a failed check (offline), try again in about this long

    @Volatile private var running = false

    /** Cheap: one pref read unless a check is due. Call from the keyboard when it opens. */
    fun maybeCheck(c: Context) {
        if (running || !Prefs.bool(c, ON, false)) return
        val now = (System.currentTimeMillis() / 3_600_000L).toInt()
        val since = now - Prefs.int(c, LAST_HOUR, 0)
        if (since in 0 until EVERY_H) return           // a clock set backwards (negative) just checks again
        running = true
        Prefs.setInt(c, LAST_HOUR, now)
        val app = c.applicationContext
        Thread {
            try {
                val info = UpdateCheck.latest()
                val mine = buildCode(app)
                if (info.build > mine) {
                    if (info.build > Prefs.int(app, SEEN, 0)) { Prefs.setInt(app, SEEN, info.build); show(app, info.build) }
                } else cancel(app)                      // already updated: the old notification has no point left
            } catch (_: Exception) {
                Prefs.setInt(app, LAST_HOUR, now - EVERY_H + RETRY_AFTER_H)
            } finally { running = false }
        }.start()
    }

    /** True when Android would let us show it (Android 13+ asks once; below that only the system switch can block it). */
    fun allowed(c: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(c).areNotificationsEnabled()

    private fun show(c: Context, build: Int) {
        if (!allowed(c)) return
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_LOW).apply {
                description = "A new Glimkey build is available"; setShowBadge(false)
            })
        val open = PendingIntent.getActivity(
            c, 0,
            Intent(c, SettingsActivity::class.java).putExtra(EXTRA_OPEN, "update")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_set_update)
            .setContentTitle("Glimkey build $build is ready")
            .setContentText("Tap to read what's new and update")
            .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        try { nm.notify(ID, n) } catch (_: SecurityException) {}
    }

    /** The notification goes away once the Update page is open or the build is installed. */
    fun cancel(c: Context) {
        try { (c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(ID) } catch (_: Exception) {}
    }

    /** Turning it on: check at the next keyboard opening instead of waiting out a day. */
    fun checkSoon(c: Context) = Prefs.setInt(c, LAST_HOUR, 0)

    private fun buildCode(c: Context): Int = try {
        val pi = c.packageManager.getPackageInfo(c.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else pi.versionCode
    } catch (e: Exception) { 0 }
}
