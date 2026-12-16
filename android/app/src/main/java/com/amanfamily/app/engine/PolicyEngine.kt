package com.amanfamily.app.engine

import com.amanfamily.app.data.Grant
import com.amanfamily.app.data.Policy
import com.amanfamily.app.data.Schedule
import java.time.LocalDateTime
import java.time.LocalTime

enum class BlockReason { FULL_LOCK, LOCKED, SCHEDULE, APP_PENDING, APP_BLOCKED, CATEGORY_BLOCKED, APP_LIMIT, DAILY_LIMIT, FOCUS, PROTECTED_SETTINGS }

data class Decision(
    val allowed: Boolean,
    val reason: BlockReason? = null,
    val schedule: Schedule? = null,
    /** Minutes left for this app (or the whole day) when a limit applies; null = unlimited. */
    val remainingMinutes: Int? = null,
) {
    companion object { val ALLOW = Decision(true) }
}

/** Snapshot of everything the engine needs. All usage values are minutes for the current local day. */
data class EngineInput(
    val policy: Policy,
    val now: LocalDateTime,
    val nowEpochMs: Long,
    val totalMinutesToday: Int,
    val appMinutesToday: Map<String, Int>,
    val grants: List<Grant>,
    val pinUnlockedUntilMs: Long = 0,
    val focusUntilMs: Long = 0,
    /** New apps a parent has not answered yet (the server's list and the ones this phone just found). */
    val pendingApps: Set<String> = emptySet(),
)

object PolicyEngine {
    /** Categories blocked during a focus session started by the child. */
    val FOCUS_CATEGORIES = setOf("game", "social", "video")

    fun isUnlocked(input: EngineInput) = input.pinUnlockedUntilMs > input.nowEpochMs || input.policy.paused

    fun fullLockActive(input: EngineInput): Boolean {
        val until = input.policy.lockUntil ?: return false
        return input.policy.lockFull && until * 1000 > input.nowEpochMs && !isUnlocked(input)
    }

    /**
     * Decide whether [pkg] may be in the foreground.
     * [essential] packages (phone, SMS, launcher, this app, keyboard…) are never blocked.
     */
    fun decide(input: EngineInput, pkg: String, category: String, essential: Boolean, callApp: Boolean = false): Decision {
        val p = input.policy
        // Full lock covers everything, the home screen included; only calls stay reachable.
        if (fullLockActive(input)) return if (callApp) Decision.ALLOW else Decision(false, BlockReason.FULL_LOCK)
        if (essential) return Decision.ALLOW
        if (isUnlocked(input)) return Decision.ALLOW
        if (pkg in p.alwaysAllowed) return Decision.ALLOW
        if (pkg in input.pendingApps) return Decision(false, BlockReason.APP_PENDING)

        val lockUntil = p.lockUntil
        if (lockUntil != null && lockUntil * 1000 > input.nowEpochMs) return Decision(false, BlockReason.LOCKED)

        activeSchedule(p.schedules, input.now)?.let { s ->
            if (pkg !in s.allowedPackages) return Decision(false, BlockReason.SCHEDULE, schedule = s)
        }

        if (input.focusUntilMs > input.nowEpochMs && category in FOCUS_CATEGORIES)
            return Decision(false, BlockReason.FOCUS)

        val rule = p.appRules.firstOrNull { it.`package` == pkg }
        val used = input.appMinutesToday[pkg] ?: 0
        val appGrant = input.grants.filter { it.`package` == pkg }.sumOf { it.minutes }
        if (rule?.mode == "allow") return dailyLimit(input)
        if (rule?.mode == "block") {
            return if (appGrant > used) Decision(true, remainingMinutes = appGrant - used)
            else Decision(false, BlockReason.APP_BLOCKED)
        }
        if (category in p.blockedCategories) {
            return if (appGrant > used) Decision(true, remainingMinutes = appGrant - used)
            else Decision(false, BlockReason.CATEGORY_BLOCKED)
        }
        if (rule?.mode == "limit" && rule.limitMinutes != null) {
            val left = rule.limitMinutes + appGrant - used
            if (left <= 0) return Decision(false, BlockReason.APP_LIMIT, remainingMinutes = 0)
            val daily = dailyLimit(input)
            if (!daily.allowed) return daily
            return Decision(true, remainingMinutes = minOf(left, daily.remainingMinutes ?: left))
        }
        return dailyLimit(input)
    }

    /** Today's limit in minutes including bonus grants; null when there is no daily limit. */
    fun todayLimit(p: Policy, now: LocalDateTime, grants: List<Grant>): Int? {
        val iso = now.dayOfWeek.value
        val base = baseLimit(p, iso)
        return base?.let { it + grants.filter { g -> g.`package` == null }.sumOf { g -> g.minutes } }
    }

    /** The limit set for an ISO weekday before extra time: per-day limits first, then weekend, then daily. */
    fun baseLimit(p: Policy, iso: Int): Int? {
        p.dayLimits?.takeIf { it.size == 7 }?.let { return it[iso - 1] }
        return if (iso in p.weekendDays && p.weekendLimitMinutes != null) p.weekendLimitMinutes else p.dailyLimitMinutes
    }

    private fun dailyLimit(input: EngineInput): Decision {
        val limit = todayLimit(input.policy, input.now, input.grants) ?: return Decision.ALLOW
        val left = limit - input.totalMinutesToday
        return if (left <= 0) Decision(false, BlockReason.DAILY_LIMIT, remainingMinutes = 0)
        else Decision(true, remainingMinutes = left)
    }

    /** The enabled schedule covering [now], handling windows that cross midnight (e.g. 21:30–07:00). */
    fun activeSchedule(schedules: List<Schedule>, now: LocalDateTime): Schedule? {
        val priority = listOf("exam", "bedtime", "study", "custom")
        return schedules.filter { it.enabled && isActive(it, now) }.minByOrNull { priority.indexOf(it.kind).let { i -> if (i < 0) 9 else i } }
    }

    fun isActive(s: Schedule, now: LocalDateTime): Boolean {
        val start = parse(s.start) ?: return false
        val end = parse(s.end) ?: return false
        val t = now.toLocalTime()
        val today = now.dayOfWeek.value
        val yesterday = now.dayOfWeek.minus(1).value
        return if (start < end) {
            today in s.days && t >= start && t < end
        } else {
            // Overnight: the window belongs to the day it starts on.
            (today in s.days && t >= start) || (yesterday in s.days && t < end)
        }
    }

    /** Minutes until the active schedule ends, for display. */
    fun minutesUntilEnd(s: Schedule, now: LocalDateTime): Int {
        val end = parse(s.end) ?: return 0
        var endAt = now.toLocalDate().atTime(end)
        if (!endAt.isAfter(now)) endAt = endAt.plusDays(1)
        return java.time.Duration.between(now, endAt).toMinutes().toInt()
    }

    private fun parse(v: String): LocalTime? = runCatching { LocalTime.parse(v) }.getOrNull()
}
