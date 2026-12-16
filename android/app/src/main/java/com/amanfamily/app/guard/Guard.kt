package com.amanfamily.app.guard

import kotlinx.coroutines.launch
import android.content.Context
import com.amanfamily.app.AmanApp
import com.amanfamily.app.data.Policy
import com.amanfamily.app.engine.Decision
import com.amanfamily.app.engine.EngineInput
import com.amanfamily.app.engine.PolicyEngine
import java.time.LocalDateTime

/** Process-wide entry point that turns the cached device state into decisions. */
class Guard private constructor(context: Context) {
    private val app = AmanApp.get(context)
    val catalog = AppCatalog(app)
    val usage = UsageReader(app, catalog)

    val policy: Policy? get() = app.prefs.state.value?.policy

    fun input(nowMs: Long = System.currentTimeMillis()): EngineInput? {
        val s = app.prefs.state.value ?: return null
        val u = usage.today()
        // Grants are for the server-side "day"; ignore stale ones after midnight.
        val today = java.time.LocalDate.now().toString()
        val grants = if (s.day == today) s.grants else emptyList()
        val elsewhere = if (s.day == today) s.otherMinutes else 0
        return EngineInput(s.policy, LocalDateTime.now(), nowMs, u.totalMinutes + elsewhere, u.perAppMinutes, grants,
            app.prefs.pinUnlockedUntil.value, app.prefs.focusUntil.value, pendingApps(s.policy))
    }

    /** The server's waiting list plus new apps this phone found and has not heard back about yet. */
    fun pendingApps(p: com.amanfamily.app.data.Policy): Set<String> {
        if (!p.approveNewApps) return emptySet()
        val local = app.prefs.localPending.map { it.substringBefore('|') }
        return if (local.isEmpty()) p.pendingApps.toSet() else p.pendingApps.toSet() + local
    }

    /**
     * An app opened that the server has never been told about (installed a moment ago): close it and report
     * it now, so it waits for the parents like any other new app.
     */
    fun noticeUnknown(pkg: String) {
        val s = app.prefs.state.value ?: return
        val p = s.policy
        val known = app.prefs.knownApps
        if (!p.approveNewApps || known.isEmpty() || pkg in known || catalog.isEssential(pkg)) return
        if (pkg in p.alwaysAllowed || p.appRules.any { it.`package` == pkg } || pkg in p.pendingApps) return
        if (app.prefs.localPending.any { it.startsWith("$pkg|") }) return
        catalog.refresh()
        if (catalog.launchableApps().none { it.`package` == pkg && !it.system }) return
        app.prefs.localPending = app.prefs.localPending + "$pkg|${s.policyVersion}"
        app.scope.launch { DeviceSync.get(app).sync(force = true) }
    }

    fun decide(pkg: String): Decision {
        val input = input() ?: return Decision.ALLOW
        catalog.refreshIfStale()
        return PolicyEngine.decide(input, pkg, catalog.category(pkg), catalog.isEssential(pkg), catalog.isCallApp(pkg))
    }

    /** True while the parent's full lock covers the whole phone. */
    fun fullLock(): Boolean {
        val s = app.prefs.state.value ?: return false
        val now = System.currentTimeMillis()
        return PolicyEngine.fullLockActive(EngineInput(s.policy, LocalDateTime.now(), now, 0, emptyMap(), emptyList(),
            app.prefs.pinUnlockedUntil.value))
    }

    /** Remaining minutes today across all apps, or null when unlimited. */
    fun remainingToday(): Int? {
        val input = input() ?: return null
        val limit = PolicyEngine.todayLimit(input.policy, input.now, input.grants) ?: return null
        return (limit - input.totalMinutesToday).coerceAtLeast(0)
    }

    companion object {
        @Volatile private var instance: Guard? = null
        fun get(context: Context): Guard = instance ?: synchronized(this) {
            instance ?: Guard(context.applicationContext).also { instance = it }
        }
    }
}
