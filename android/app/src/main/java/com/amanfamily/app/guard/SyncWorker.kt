package com.amanfamily.app.guard

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.sync.withLock
import androidx.work.WorkerParameters
import com.amanfamily.app.AmanApp
import com.amanfamily.app.MainActivity
import com.amanfamily.app.R
import com.amanfamily.app.data.Role
import java.util.concurrent.TimeUnit

/**
 * Background safety net every 15 minutes:
 *  - child device: sync policy/usage and restart the DNS filter if it was stopped;
 *  - parent phone: turn new family alerts into notifications (works without Firebase).
 */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = AmanApp.get(applicationContext)
        when (app.prefs.role) {
            Role.CHILD -> {
                DeviceSync.get(app).sync()
                if (app.prefs.vpnWanted && !DnsVpnService.running && Protection.vpnPrepared(app)) DnsVpnService.start(app)
                runCatching { com.amanfamily.app.update.Updater.auto(app) }
            }
            Role.PARENT -> { pollParentAlerts(app); runCatching { EveningSummary.maybeSend(app) } }
            Role.NONE -> Unit
        }
        return Result.success()
    }

    companion object {
        fun schedule(c: Context) {
            val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(c).enqueueUniquePeriodicWork("aman-sync", ExistingPeriodicWorkPolicy.UPDATE, req)
        }

        private val alertLock = kotlinx.coroutines.sync.Mutex()

        /** Turns new family alerts into notifications; used by the worker and by incoming pushes. */
        suspend fun pollParentAlerts(app: AmanApp) = alertLock.withLock { pollAlerts(app) }

        private suspend fun pollAlerts(app: AmanApp) {
            if (app.prefs.parentToken == null) return
            val events = runCatching { app.parentApi.notifications(alertsOnly = true).events }.getOrNull() ?: return
            val last = app.prefs.lastSeenEvent
            val fresh = events.filter { !it.read && it.created > last }.sortedBy { it.created }
            fresh.takeLast(5).forEach { e ->
                val id = e.id.hashCode()
                val pkg = (e.data["package"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                val waiting = e.kind == "app_installed" && (e.data["pending"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true"
                // A new app waits for the parents: answer it straight from the notification.
                val actions = if (waiting && pkg != null && e.childId != null) listOf(
                    app.getString(R.string.app_allow) to AppDecisionReceiver.intent(app, id, e.childId, pkg, true),
                    app.getString(R.string.app_block) to AppDecisionReceiver.intent(app, id, e.childId, pkg, false),
                ) else emptyList()
                Notifier.show(app, id, e.childName.ifBlank { app.getString(R.string.app_name) },
                    Notifier.describe(app, e.kind, e.data), alarm = e.kind in Notifier.ALARMS, actions = actions)
            }
            events.maxOfOrNull { it.created }?.let { if (it > last) app.prefs.lastSeenEvent = it }
        }
    }
}

object Notifier {
    /** Kinds that ring like an alarm on the parents' phones. */
    val ALARMS = setOf("zone_alarm", "off_route", "sos", "checkin_pickup")

    fun show(c: Context, id: Int, title: String, text: String, alarm: Boolean = false,
             actions: List<Pair<String, PendingIntent>> = emptyList()) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(c, if (alarm) AmanApp.CH_ALARM else AmanApp.CH_ALERTS)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(if (alarm) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_MESSAGE)
            .apply { actions.forEach { (label, pi) -> addAction(0, label, pi) } }
            .build()
        if (alarm) n.flags = n.flags or android.app.Notification.FLAG_INSISTENT  // keeps ringing until opened
        NotificationManagerCompat.from(c).notify(id, n)
    }

    fun describe(c: Context, kind: String, data: Map<String, kotlinx.serialization.json.JsonElement>): String {
        fun s(k: String) = (data[k] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
        return when (kind) {
            "time_request" -> if (s("kind") == "unlock_code") c.getString(R.string.ev_unlock_request)
                else c.getString(R.string.ev_time_request, s("minutes"), s("reason"))
            "unlocked_by_code" -> c.getString(R.string.ev_unlocked_by_code)
            "call_missed" -> c.getString(R.string.ev_call_missed, s("from"))
            "call_answered" -> c.getString(R.string.ev_call_answered, s("from"))
            "call_declined" -> c.getString(R.string.ev_call_declined, s("from"))
            "task_submitted" -> c.getString(R.string.ev_task_submitted, s("title"))
            "protection_off" -> c.getString(R.string.ev_protection_off)
            "tamper_attempt" -> c.getString(R.string.ev_tamper)
            "limit_reached" -> c.getString(R.string.ev_limit_reached)
            "device_paired" -> c.getString(R.string.ev_device_paired, s("name"))
            "device_unlinked" -> c.getString(R.string.ev_device_unlinked, s("name"))
            "guardian_joined" -> c.getString(R.string.ev_guardian_joined, s("name"))
            "sos" -> c.getString(R.string.ev_sos)
            "risk_alert" -> c.getString(when (s("detail")) {
                "grooming" -> R.string.ev_risk_grooming
                "bullying" -> R.string.ev_risk_bullying
                else -> R.string.ev_risk_self_harm
            }, s("label").ifBlank { com.amanfamily.app.engine.RiskScanner.appName(s("package")) })
            "unknown_call" -> s("detail").split("|").let { p ->
                c.getString(if (p.getOrNull(1) == "blocked") R.string.ev_unknown_call_blocked else R.string.ev_unknown_call,
                    p[0].let { if (it == "hidden") c.getString(R.string.hidden_number) else it })
            }
            "app_installed" -> c.getString(when {
                s("pending") == "true" -> R.string.ev_app_waiting
                s("risky") == "true" -> R.string.ev_app_installed_risky
                else -> R.string.ev_app_installed
            }, s("label").ifBlank { s("package") })
            "app_allowed" -> c.getString(R.string.ev_app_allowed, s("label").ifBlank { s("package") })
            "app_blocked" -> c.getString(R.string.ev_app_blocked_by_parent, s("label").ifBlank { s("package") })
            "checkin_ok" -> c.getString(R.string.ev_checkin_ok)
            "checkin_pickup" -> c.getString(R.string.ev_checkin_pickup)
            "checkin_late" -> c.getString(R.string.ev_checkin_late)
            "phone_found" -> c.getString(R.string.ev_phone_found)
            "weekly_report" -> c.getString(R.string.ev_weekly_report)
            "battery_low" -> c.getString(R.string.ev_battery_low, s("battery"))
            "power_off" -> c.getString(R.string.ev_power_off, s("battery").ifBlank { "?" })
            "device_offline" -> c.getString(R.string.ev_device_offline, ((s("minutes").toIntOrNull() ?: 0) / 60).coerceAtLeast(1), s("battery").ifBlank { "?" })
            "zone_enter" -> com.amanfamily.app.location.FamilyLocation.placeName(c, s("detail"))
                ?.let { c.getString(R.string.ev_zone_enter_named, it) } ?: c.getString(R.string.ev_zone_enter)
            "zone_alarm" -> com.amanfamily.app.location.FamilyLocation.placeName(c, s("detail"))
                ?.let { c.getString(R.string.ev_zone_alarm_named, it) } ?: c.getString(R.string.ev_zone_alarm)
            "off_route" -> com.amanfamily.app.location.FamilyLocation.placeName(c, s("detail"))
                ?.let { c.getString(R.string.ev_off_route_named, it) } ?: c.getString(R.string.ev_off_route)
            "zone_leave" -> com.amanfamily.app.location.FamilyLocation.placeName(c, s("detail"))
                ?.let { c.getString(R.string.ev_zone_leave_named, it) } ?: c.getString(R.string.ev_zone_leave)
            "request_approved" -> if (s("kind") == "unlock_code") c.getString(R.string.ev_unlock_code_given)
                else c.getString(R.string.ev_request_approved, s("minutes"))
            "request_denied" -> c.getString(R.string.ev_request_denied)
            "policy_updated" -> c.getString(R.string.ev_policy_updated)
            "locked" -> c.getString(R.string.ev_locked, s("minutes"))
            "unlocked" -> c.getString(R.string.ev_unlocked)
            "bonus_granted" -> c.getString(R.string.ev_bonus, s("minutes"))
            "task_created" -> c.getString(R.string.ev_task_created, s("title"))
            "task_approved" -> c.getString(R.string.ev_task_approved, s("title"))
            "child_added" -> c.getString(R.string.ev_child_added, s("name"))
            "pin_changed" -> c.getString(R.string.ev_pin_changed)
            "ticket_reply" -> c.getString(R.string.ev_ticket_reply, s("title"))
            "blocked_app" -> c.getString(R.string.ev_blocked_app, s("package"))
            "pin_unlock" -> c.getString(R.string.ev_pin_unlock)
            else -> kind
        }
    }
}
