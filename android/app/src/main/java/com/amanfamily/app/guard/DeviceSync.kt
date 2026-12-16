package com.amanfamily.app.guard

import android.content.Context
import android.util.Log
import com.amanfamily.app.AmanApp
import com.amanfamily.app.R
import com.amanfamily.app.data.ApiException
import com.amanfamily.app.data.AppUsage
import com.amanfamily.app.data.AmanJson
import com.amanfamily.app.data.DeviceState
import com.amanfamily.app.data.UsageUpload
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import java.time.LocalDate

/** Child-device synchronisation with the server. Safe to call from several components. */
class DeviceSync(context: Context) {
    private val LOW_BATTERY = 15

    private val app = AmanApp.get(context)
    private val guard = Guard.get(app)
    private val api = app.deviceApi
    private val prefs = app.prefs
    private val mutex = Mutex()
    private var lastUsageUpload = 0L
    private var lastHealthUpload = 0L
    private val lastReported = HashMap<String, Long>()

    /** Full sync: state, then usage/apps/health uploads when due. Returns false when offline. */
    suspend fun sync(force: Boolean = false): Boolean = mutex.withLock {
        if (prefs.deviceToken == null) return false
        try {
            val old = prefs.state.value
            val fresh = api.deviceState()
            prefs.saveState(fresh)
            settlePending(fresh)
            runCatching { TimeLeft.refresh(app) }
            if (old?.policyVersion != fresh.policyVersion) {
                Log.i("AmanSync", "policy v${fresh.policyVersion}")
                runCatching { OwnerMode.apply(app) }
            }
            notifyDecisions(old, fresh)
            app.scope.launch {
                runCatching { com.amanfamily.app.chat.Chat.ensureKey() }  // so parents can seal safe places for this phone
                com.amanfamily.app.location.Locator.syncZones(app, fresh.zonesVersion)
                com.amanfamily.app.location.Locator.maybeShare(app)
                com.amanfamily.app.location.Locator.maybeWatch(app)
            }
            val now = System.currentTimeMillis()
            if (force || now - lastUsageUpload > 4 * 60_000) { uploadUsage(); lastUsageUpload = now }
            uploadAppsIfChanged()
            uploadHealthIfChanged(force || now - lastHealthUpload > 30 * 60_000)
            true
        } catch (e: ApiException) {
            if (e.status == 401) unlinkedRemotely()
            false
        } catch (e: Exception) {
            false
        }
    }

    private suspend fun uploadUsage() {
        val u = guard.usage.today(0)
        val apps = u.perAppMinutes.map { (pkg, min) ->
            AppUsage(pkg, guard.catalog.label(pkg).take(120), min.coerceAtMost(1440), guard.catalog.category(pkg))
        }
        val day = LocalDate.now().toString()
        api.uploadUsage(UsageUpload(day, u.totalMinutes.coerceAtMost(1440), apps, prefs.blockedCount(day)))
    }

    /** Forget an app found on this phone once the server has answered for it (waiting list or decision). */
    private fun settlePending(fresh: com.amanfamily.app.data.DeviceState) {
        val local = prefs.localPending
        if (local.isEmpty()) return
        val p = fresh.policy
        val keep = local.filter { e ->
            val pkg = e.substringBefore('|')
            val ver = e.substringAfter('|').toIntOrNull() ?: 0
            p.approveNewApps && pkg !in p.pendingApps && pkg !in p.alwaysAllowed &&
                p.appRules.none { it.`package` == pkg } && fresh.policyVersion <= ver
        }.toSet()
        if (keep != local) prefs.localPending = keep
    }

    private suspend fun uploadAppsIfChanged() {
        guard.catalog.refresh()
        val apps = guard.catalog.launchableApps()
        val hash = apps.map { it.`package` }.hashCode()
        if (hash != prefs.appsHash) {
            val known = prefs.knownApps
            val p = prefs.state.value?.policy
            // New apps stay closed from this moment; the server puts them on the parents' waiting list.
            if (known.isNotEmpty() && p != null && p.approveNewApps) {
                val version = prefs.state.value?.policyVersion ?: 0
                val fresh = apps.filter { !it.system && it.`package` !in known && it.`package` !in p.alwaysAllowed &&
                    p.appRules.none { r -> r.`package` == it.`package` } && !guard.catalog.isEssential(it.`package`) }
                val already = prefs.localPending.map { it.substringBefore('|') }.toSet()
                val add = fresh.filter { it.`package` !in already }.map { "${it.`package`}|$version" }
                if (add.isNotEmpty()) prefs.localPending = prefs.localPending + add
            }
            api.uploadApps(apps)
            prefs.appsHash = hash
            prefs.knownApps = apps.map { it.`package` }.toSet()
        }
    }

    private suspend fun uploadHealthIfChanged(force: Boolean) {
        val h = Protection.health(app)
        // A battery dropping to the low mark (and charging on/off) is worth telling at once; other changes wait.
        val low = (h.battery ?: 100) <= LOW_BATTERY && h.charging != true
        val key = AmanJson.encodeToString(h.copy(battery = if (low) -1 else null))
        if (force || key != prefs.lastHealth) {
            val wasLow = prefs.lastHealth?.contains("\"battery\":-1") == true
            api.uploadHealth(h)
            prefs.lastHealth = key
            lastHealthUpload = System.currentTimeMillis()
            // Leave a fresh position behind in case the phone dies soon after.
            if (low && !wasLow) app.scope.launch { com.amanfamily.app.location.Locator.share(app, "battery") }
        }
    }

    /** Fire-and-forget event, throttled per kind+package to avoid flooding the parent. */
    suspend fun report(kind: String, pkg: String? = null, detail: String = "", throttleMs: Long = 10 * 60_000,
                       throttleKey: String = "$kind:$pkg") {
        val key = throttleKey
        val now = System.currentTimeMillis()
        if (now - (lastReported[key] ?: 0) < throttleMs) return
        lastReported[key] = now
        runCatching { api.deviceEvent(kind, pkg, detail.take(300)) }
    }

    private fun notifyDecisions(old: DeviceState?, fresh: DeviceState) {
        val before = old?.requests?.associate { it.id to it.status } ?: return
        fresh.requests.filter { before[it.id] == "pending" && it.status != "pending" }.forEach { r ->
            val text = if (r.status == "approved") app.getString(R.string.child_request_approved, r.grantedMinutes)
            else app.getString(R.string.child_request_denied)
            Notifier.show(app, r.id.hashCode(), app.getString(R.string.app_name), text)
        }
        val oldTasks = old.tasks.map { it.id }.toSet()
        fresh.tasks.filter { it.id !in oldTasks && it.status == "open" }.forEach { t ->
            Notifier.show(app, t.id.hashCode(), app.getString(R.string.child_new_task), t.title)
        }
    }

    private fun unlinkedRemotely() {
        prefs.clearChild()
        DnsVpnService.stop(app)
        TimeLeft.clear(app)
        Protection.releaseAdmin(app) // the parent removed this phone: nothing may stand in the way of uninstalling
    }

    companion object {
        @Volatile private var instance: DeviceSync? = null
        fun get(context: Context): DeviceSync = instance ?: synchronized(this) {
            instance ?: DeviceSync(context.applicationContext).also { instance = it }
        }
    }
}
