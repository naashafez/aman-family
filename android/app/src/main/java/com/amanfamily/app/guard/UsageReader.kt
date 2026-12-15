package com.amanfamily.app.guard

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import com.amanfamily.app.AmanApp
import com.amanfamily.app.engine.UsageCalculator
import java.time.LocalDate
import java.time.ZoneId

/** Reads today's foreground time from the system (requires the user-granted Usage Access). */
class UsageReader(private val context: Context, private val catalog: AppCatalog) {
    private val usm = context.getSystemService(UsageStatsManager::class.java)
    @Volatile private var cached: UsageCalculator.Result? = null
    @Volatile private var cachedAt = 0L
    @Volatile private var cachedDay: LocalDate? = null

    fun hasAccess(): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= 29)
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        else @Suppress("DEPRECATION") ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /** Today's usage; cached for [maxAgeMs] because the accessibility service asks very often. */
    fun today(maxAgeMs: Long = 15_000): UsageCalculator.Result {
        val now = System.currentTimeMillis()
        val day = LocalDate.now()
        val c = cached
        if (c != null && now - cachedAt < maxAgeMs && cachedDay == day) return c
        val dayStart = day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        // Time spent before protection was switched on is not counted.
        val start = maxOf(dayStart, AmanApp.get(context).prefs.protectedSince.coerceAtMost(now))
        val result = if (!hasAccess()) UsageCalculator.Result(emptyMap(), 0, null) else {
            // Look back a few hours so an app opened before midnight is attributed correctly.
            val events = read(start - 6 * 3_600_000L, now)
            UsageCalculator.compute(events, start, now, catalog.launchers + EXCLUDED + context.packageName)
        }
        cached = result; cachedAt = now; cachedDay = day
        return result
    }

    fun invalidate() { cachedAt = 0 }

    private fun read(from: Long, to: Long): List<UsageCalculator.Ev> {
        val out = ArrayList<UsageCalculator.Ev>(512)
        val events = runCatching { usm.queryEvents(from, to) }.getOrNull() ?: return out
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            val kind = when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> UsageCalculator.Kind.RESUMED
                UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> UsageCalculator.Kind.PAUSED
                UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.KEYGUARD_SHOWN -> UsageCalculator.Kind.SCREEN_OFF
                UsageEvents.Event.DEVICE_SHUTDOWN -> UsageCalculator.Kind.SHUTDOWN
                else -> null
            } ?: continue
            out += UsageCalculator.Ev(e.timeStamp, e.packageName ?: "", kind)
        }
        return out
    }

    companion object {
        val EXCLUDED = setOf("com.android.systemui", "android")
    }
}
