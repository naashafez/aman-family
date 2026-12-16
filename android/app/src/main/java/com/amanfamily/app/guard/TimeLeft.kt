package com.amanfamily.app.guard

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.amanfamily.app.AmanApp
import com.amanfamily.app.MainActivity
import com.amanfamily.app.R
import com.amanfamily.app.data.Role

/**
 * Shows the child how much screen time is left today in a quiet notification that stays in the
 * status bar, and warns once a few minutes before the time runs out so nothing ends by surprise.
 */
object TimeLeft {
    private const val ID = 7330
    private const val WARN_ID = 7331
    const val WARN_AT = 5

    @Volatile private var shown: String? = null
    @Volatile private var warnedDay: String? = null

    fun refresh(c: Context) {
        val app = AmanApp.get(c)
        if (app.prefs.role != Role.CHILD) return
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = NotificationManagerCompat.from(c)
        val policy = app.prefs.state.value?.policy
        val left = if (policy == null || policy.paused) null else runCatching { Guard.get(c).remainingToday() }.getOrNull()
        if (left == null) {
            if (shown != null) { nm.cancel(ID); shown = null }
            return
        }
        val total = runCatching { Guard.get(c).input()?.totalMinutesToday }.getOrNull() ?: 0
        val text = if (left <= 0) c.getString(R.string.time_left_none) else c.getString(R.string.time_left_now, minutes(c, left))
        val key = "$left/$total"
        if (key != shown) {
            val limit = (left + total).coerceAtLeast(1)
            val n = NotificationCompat.Builder(c, AmanApp.CH_STATUS)
                .setSmallIcon(R.drawable.ic_shield)
                .setContentTitle(text)
                .setProgress(limit, total.coerceAtMost(limit), false)
                .setOngoing(true).setSilent(true).setShowWhen(false).setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(open(c))
                .build()
            runCatching { nm.notify(ID, n) }
            shown = key
        }
        val today = java.time.LocalDate.now().toString()
        if (left in 1..WARN_AT && warnedDay != today) {
            warnedDay = today
            val n = NotificationCompat.Builder(c, AmanApp.CH_ALERTS)
                .setSmallIcon(R.drawable.ic_shield)
                .setContentTitle(c.getString(R.string.time_warn_title))
                .setContentText(c.getString(R.string.time_warn_body, minutes(c, left)))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(open(c))
                .build()
            runCatching { nm.notify(WARN_ID, n) }
        }
    }

    fun clear(c: Context) {
        NotificationManagerCompat.from(c).apply { cancel(ID); cancel(WARN_ID) }
        shown = null
    }

    fun minutes(c: Context, m: Int): String = when {
        m < 60 -> c.getString(R.string.fmt_minutes, m)
        m % 60 == 0 -> c.getString(R.string.fmt_hours, m / 60)
        else -> c.getString(R.string.fmt_hours_minutes, m / 60, m % 60)
    }

    private fun open(c: Context) = PendingIntent.getActivity(c, 3, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}
