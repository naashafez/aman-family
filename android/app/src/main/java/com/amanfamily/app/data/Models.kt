package com.amanfamily.app.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val AmanJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

// ------------------------------------------------------------------ policy --
@Serializable
data class Schedule(
    val id: String,
    val kind: String, // bedtime | study | exam | custom
    val name: String = "",
    val days: List<Int> = listOf(1, 2, 3, 4, 5, 6, 7),
    val start: String,
    val end: String,
    val enabled: Boolean = true,
    @SerialName("allowed_packages") val allowedPackages: List<String> = emptyList(),
)

@Serializable
data class AppRule(
    val `package`: String,
    val mode: String, // allow | block | limit
    @SerialName("limit_minutes") val limitMinutes: Int? = null,
)

@Serializable
data class WebPolicy(
    val enabled: Boolean = true,
    @SerialName("safe_dns") val safeDns: Boolean = true,
    @SerialName("blocked_categories") val blockedCategories: List<String> = listOf("adult", "gambling"),
    @SerialName("blocked_domains") val blockedDomains: List<String> = emptyList(),
    @SerialName("allowed_domains") val allowedDomains: List<String> = emptyList(),
)

@Serializable
data class LocationPolicy(
    val enabled: Boolean = true,
    @SerialName("interval_minutes") val intervalMinutes: Int = 15,
)

@Serializable
data class TrustedContact(val name: String, val number: String)

@Serializable
data class ContactsPolicy(
    @SerialName("block_unknown_calls") val blockUnknownCalls: Boolean = false,
    @SerialName("alert_unknown_calls") val alertUnknownCalls: Boolean = true,
    val trusted: List<TrustedContact> = emptyList(),
)

@Serializable
data class RewardsPolicy(
    val enabled: Boolean = true,
    @SerialName("cost_15") val cost15: Int = 20,
    @SerialName("daily_max_minutes") val dailyMaxMinutes: Int = 60,
) {
    /** Points needed for this many minutes (rounded up, like the server). */
    fun cost(minutes: Int) = (minutes * cost15 + 14) / 15
}

@Serializable
data class Policy(
    @SerialName("daily_limit_minutes") val dailyLimitMinutes: Int? = null,
    @SerialName("weekend_limit_minutes") val weekendLimitMinutes: Int? = null,
    @SerialName("weekend_days") val weekendDays: List<Int> = listOf(5, 6),
    /** A limit for each weekday, Monday first; replaces the daily and weekend limits when set (null day = no limit). */
    @SerialName("day_limits") val dayLimits: List<Int?>? = null,
    @SerialName("blocked_categories") val blockedCategories: List<String> = emptyList(),
    @SerialName("app_rules") val appRules: List<AppRule> = emptyList(),
    @SerialName("always_allowed") val alwaysAllowed: List<String> = emptyList(),
    val schedules: List<Schedule> = emptyList(),
    val web: WebPolicy = WebPolicy(),
    @SerialName("lock_until") val lockUntil: Long? = null,
    @SerialName("lock_full") val lockFull: Boolean = false,
    val paused: Boolean = false,
    @SerialName("shared_limit") val sharedLimit: Boolean = true,
    val location: LocationPolicy = LocationPolicy(),
    @SerialName("uninstall_protection") val uninstallProtection: Boolean = true,
    val rewards: RewardsPolicy = RewardsPolicy(),
    val contacts: ContactsPolicy = ContactsPolicy(),
    @SerialName("risk_alerts") val riskAlerts: Boolean = true,
    /** A newly installed app stays closed until a parent allows it. */
    @SerialName("approve_new_apps") val approveNewApps: Boolean = true,
    /** Apps waiting for a parent's answer (kept by the server). */
    @SerialName("pending_apps") val pendingApps: List<String> = emptyList(),
)

// ------------------------------------------------------------------ family --
@Serializable
data class Account(val id: String, val email: String, val name: String, val locale: String, val role: String)

@Serializable
data class AuthResponse(val token: String, val account: Account)

@Serializable
data class FamilyInfo(val id: String, val name: String, @SerialName("has_pin") val hasPin: Boolean)

@Serializable
data class MeResponse(val account: Account, val family: FamilyInfo)

@Serializable
data class DeviceHealth(
    val accessibility: Boolean = false,
    @SerialName("usage_access") val usageAccess: Boolean = false,
    val vpn: Boolean = false,
    @SerialName("device_admin") val deviceAdmin: Boolean = false,
    val notifications: Boolean = true,
    @SerialName("battery_optimization_ignored") val batteryOptimizationIgnored: Boolean = false,
    val battery: Int? = null,
    val charging: Boolean? = null,
    @SerialName("app_version") val appVersion: String = "",
    val timezone: String = "UTC",
    val location: Boolean? = null,
    @SerialName("call_screening") val callScreening: Boolean? = null,
    @SerialName("accessibility_stalled") val accessibilityStalled: Boolean = false,
    @SerialName("last_error") val lastError: String? = null,
    /** Maximum protection: this app is the phone's device owner. */
    @SerialName("device_owner") val deviceOwner: Boolean = false,
    @SerialName("self_repair") val selfRepair: Boolean = false,
)

@Serializable
data class DeviceInfo(
    val id: String,
    val name: String,
    val model: String = "",
    @SerialName("os_version") val osVersion: String = "",
    @SerialName("app_version") val appVersion: String = "",
    val timezone: String = "UTC",
    @SerialName("last_seen") val lastSeen: Long = 0,
    val health: DeviceHealth? = null,
    @SerialName("lock_until") val lockUntil: Long? = null,
    @SerialName("lock_full") val lockFull: Boolean = false,
)

@Serializable
data class Today(
    val day: String,
    @SerialName("used_minutes") val usedMinutes: Int = 0,
    @SerialName("bonus_minutes") val bonusMinutes: Int = 0,
    @SerialName("limit_minutes") val limitMinutes: Int? = null,
)

@Serializable
data class InstalledApp(
    val `package`: String,
    val label: String,
    val category: String = "other",
    val system: Boolean = false,
)

@Serializable
data class ChildSummary(
    val id: String,
    val name: String,
    @SerialName("birth_year") val birthYear: Int? = null,
    @SerialName("pending_apps") val pendingApps: List<String> = emptyList(),
    val avatar: String = "star",
    val photo: Int = 0,
    val points: Int = 0,
    @SerialName("policy_version") val policyVersion: Int = 1,
    val today: Today,
    val locked: Boolean = false,
    @SerialName("locked_all") val lockedAll: Boolean = false,
    @SerialName("pending_requests") val pendingRequests: Int = 0,
    val devices: List<DeviceInfo> = emptyList(),
    val policy: Policy? = null,
    val apps: List<InstalledApp> = emptyList(),
)

@Serializable
data class Family(
    val id: String,
    val name: String,
    @SerialName("has_pin") val hasPin: Boolean,
    val guardians: List<Account>,
    val children: List<ChildSummary>,
    @SerialName("unread_alerts") val unreadAlerts: Int = 0,
)

@Serializable
data class PolicyResponse(val version: Int, val policy: Policy)

@Serializable
data class CodeResponse(val code: String, val expires: Long)

@Serializable
data class AppUsage(
    val `package`: String,
    val label: String = "",
    val minutes: Int,
    val category: String = "other",
)

@Serializable
data class UsageDayReport(
    val day: String,
    @SerialName("total_minutes") val totalMinutes: Int,
    @SerialName("blocked_attempts") val blockedAttempts: Int = 0,
    val apps: List<AppUsage> = emptyList(),
)

@Serializable
data class UsageReport(
    val days: List<UsageDayReport>,
    @SerialName("top_apps") val topApps: List<AppUsage>,
    @SerialName("average_minutes") val averageMinutes: Int,
)

@Serializable
data class ReportDay(val day: String, @SerialName("total_minutes") val totalMinutes: Int = 0)

@Serializable
data class ChildReport(
    val id: String,
    val name: String,
    val avatar: String = "star",
    val photo: Int = 0,
    val from: String = "",
    val to: String = "",
    val days: List<ReportDay> = emptyList(),
    @SerialName("total_minutes") val totalMinutes: Int = 0,
    @SerialName("average_minutes") val averageMinutes: Int = 0,
    @SerialName("previous_total_minutes") val previousTotalMinutes: Int = 0,
    @SerialName("change_percent") val changePercent: Int? = null,
    @SerialName("top_apps") val topApps: List<AppUsage> = emptyList(),
    @SerialName("blocked_attempts") val blockedAttempts: Int = 0,
    @SerialName("tasks_done") val tasksDone: Int = 0,
    @SerialName("points_earned") val pointsEarned: Int = 0,
    @SerialName("extra_minutes") val extraMinutes: Int = 0,
    val alerts: Map<String, Int> = emptyMap(),
)

@Serializable
data class WeeklyReport(val children: List<ChildReport> = emptyList())

@Serializable
data class TimeRequest(
    val id: String,
    @SerialName("child_id") val childId: String,
    @SerialName("child_name") val childName: String = "",
    val kind: String,
    val minutes: Int,
    val `package`: String? = null,
    val reason: String = "",
    val status: String,
    @SerialName("granted_minutes") val grantedMinutes: Int = 0,
    val day: String = "",
    val created: Long = 0,
)

@Serializable
data class DecideResult(
    val status: String = "",
    @SerialName("unlock_code") val unlockCode: String? = null,
    val expires: Long = 0,
)

@Serializable
data class RequestsResponse(val requests: List<TimeRequest>)

@Serializable
data class TaskItem(
    val id: String,
    @SerialName("child_id") val childId: String,
    val title: String,
    @SerialName("reward_minutes") val rewardMinutes: Int = 0,
    @SerialName("reward_points") val rewardPoints: Int = 0,
    val status: String,
    val note: String = "",
    val due: Long? = null,
    val created: Long = 0,
)

@Serializable
data class TasksResponse(val tasks: List<TaskItem>, val points: Int = 0)

@Serializable
data class FamilyEvent(
    val id: String,
    val kind: String,
    @SerialName("child_id") val childId: String? = null,
    @SerialName("child_name") val childName: String = "",
    val data: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap(),
    val alert: Boolean = false,
    val read: Boolean = false,
    val created: Long = 0,
)

@Serializable
data class EventsResponse(val events: List<FamilyEvent>)

// ------------------------------------------------------------------ device --
@Serializable
data class Grant(val minutes: Int, val `package`: String? = null, val source: String = "")

@Serializable
data class ChildRef(val id: String, val name: String, val avatar: String = "star", val photo: Int = 0, val points: Int = 0)

@Serializable
data class DeviceState(
    val child: ChildRef,
    @SerialName("policy_version") val policyVersion: Int,
    val policy: Policy,
    @SerialName("pin_hash") val pinHash: String? = null,
    val day: String,
    val grants: List<Grant> = emptyList(),
    val tasks: List<TaskItem> = emptyList(),
    val requests: List<TimeRequest> = emptyList(),
    @SerialName("server_time") val serverTime: Long = 0,
    /** Minutes used today on the child's other phones and computers: the daily limit is shared. */
    @SerialName("other_minutes") val otherMinutes: Int = 0,
    /** Changes when a parent edits the safe places, so the phone fetches them again. */
    @SerialName("zones_version") val zonesVersion: Int = 0,
)

@Serializable
data class PairResponse(
    val token: String,
    @SerialName("device_id") val deviceId: String,
    val child: ChildRef,
    @SerialName("policy_version") val policyVersion: Int,
    val policy: Policy,
    @SerialName("pin_hash") val pinHash: String? = null,
    val day: String,
    val grants: List<Grant> = emptyList(),
    val tasks: List<TaskItem> = emptyList(),
    val requests: List<TimeRequest> = emptyList(),
    @SerialName("server_time") val serverTime: Long = 0,
) {
    fun state() = DeviceState(child, policyVersion, policy, pinHash, day, grants, tasks, requests, serverTime)
}

@Serializable
data class FindOut(val devices: Int = 0)
