package com.amanfamily.app.guard

import android.content.Context
import com.amanfamily.app.AmanApp
import com.amanfamily.app.R
import com.amanfamily.app.data.Role
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * One short note to the parents every evening (from 9 pm): for each child, time on the phone today,
 * the app used most, important alerts and the safe places visited.
 */
object EveningSummary {
    private const val HOUR = 21
    private val lock = kotlinx.coroutines.sync.Mutex()

    /** Called often (background line, periodic worker); sends at most once a day. */
    suspend fun maybeSend(app: AmanApp, force: Boolean = false): Unit = lock.withLock {
        if (app.prefs.role != Role.PARENT || app.prefs.parentToken == null) return@withLock
        if (!force && (!app.prefs.eveningSummary || LocalTime.now().hour < HOUR)) return@withLock
        val today = LocalDate.now().toString()
        if (!force && app.prefs.summarySentDay == today) return@withLock
        val text = runCatching { build(app) }.getOrNull() ?: return@withLock
        app.prefs.summarySentDay = today
        Notifier.show(app, 7321, app.getString(R.string.summary_title), text)
    }

    private suspend fun build(app: AmanApp): String? {
        val fam = app.parentApi.family()
        if (fam.children.isEmpty()) return null
        val start = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
        val events = runCatching { app.parentApi.notifications().events }.getOrDefault(emptyList()).filter { it.created >= start }
        val important = setOf("sos", "tamper_attempt", "protection_off", "risk_alert", "zone_alarm", "off_route", "unknown_call",
            "power_off", "device_offline", "app_installed", "checkin_pickup", "checkin_late")
        return fam.children.map { c ->
            val mine = events.filter { it.childId == c.id }
            val top = runCatching { app.parentApi.usage(c.id, 1).topApps.firstOrNull() }.getOrNull()
            val places = mine.filter { it.kind == "zone_enter" }.mapNotNull { e ->
                (e.data["detail"] as? JsonPrimitive)?.content?.let { com.amanfamily.app.location.FamilyLocation.placeName(app, it) }
            }.distinct()
            val alerts = mine.count { it.kind in important }
            buildList {
                add(app.getString(R.string.summary_time, c.name, minutes(app, c.today.usedMinutes)))
                if (top != null && top.minutes > 0) add(app.getString(R.string.summary_top_app, top.label.ifBlank { top.`package` },
                    minutes(app, top.minutes)))
                add(if (alerts == 0) app.getString(R.string.summary_no_alerts) else app.getString(R.string.summary_alerts, alerts))
                if (places.isNotEmpty()) add(app.getString(R.string.summary_places, places.joinToString("، ")))
            }.joinToString("\n")
        }.joinToString("\n\n")
    }

    private fun minutes(c: Context, m: Int): String {
        val h = m / 60
        val r = m % 60
        return when {
            h == 0 -> c.getString(R.string.fmt_minutes, r)
            r == 0 -> c.getString(R.string.fmt_hours, h)
            else -> c.getString(R.string.fmt_hours_minutes, h, r)
        }
    }
}
