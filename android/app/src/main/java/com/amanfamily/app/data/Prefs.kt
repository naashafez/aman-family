package com.amanfamily.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.encodeToString

enum class Role { NONE, PARENT, CHILD }

/**
 * Small synchronous store. It is read from the accessibility service on every window change,
 * so values that change often are also mirrored in memory (StateFlows).
 */
class Prefs(context: Context) {
    private val appContext: Context = context.applicationContext
    private val sp: SharedPreferences = context.getSharedPreferences("aman", Context.MODE_PRIVATE)

    var role: Role
        get() = runCatching { Role.valueOf(sp.getString("role", "NONE")!!) }.getOrDefault(Role.NONE)
        set(v) = sp.edit { putString("role", v.name) }

    var language: String?
        get() = sp.getString("language", null)
        set(v) = sp.edit { putString("language", v) }

    var parentToken: String?
        get() = sp.getString("parent_token", null)
        set(v) = sp.edit { putString("parent_token", v) }

    var parentName: String
        get() = sp.getString("parent_name", "") ?: ""
        set(v) = sp.edit { putString("parent_name", v) }

    var deviceToken: String?
        get() = sp.getString("device_token", null)
        set(v) = sp.edit { putString("device_token", v) }

    var lastSeenEvent: Long
        get() = sp.getLong("last_seen_event", 0)
        set(v) = sp.edit { putLong("last_seen_event", v) }

    var appsHash: Int
        get() = sp.getInt("apps_hash", 0)
        set(v) = sp.edit { putInt("apps_hash", v) }

    var lastHealth: String
        get() = sp.getString("last_health", "") ?: ""
        set(v) = sp.edit { putString("last_health", v) }

    var vpnWanted: Boolean
        get() = sp.getBoolean("vpn_wanted", false)
        set(v) = sp.edit { putBoolean("vpn_wanted", v) }

    // ---- live state shared with the guard components
    private val _state = MutableStateFlow(loadState())
    val state: StateFlow<DeviceState?> = _state

    fun saveState(s: DeviceState?) {
        sp.edit { putString("device_state", s?.let { AmanJson.encodeToString(it) }) }
        _state.value = s
    }

    private fun loadState(): DeviceState? =
        sp.getString("device_state", null)?.let { runCatching { AmanJson.decodeFromString<DeviceState>(it) }.getOrNull() }

    private val _pinUnlockedUntil = MutableStateFlow(sp.getLong("pin_until", 0))
    val pinUnlockedUntil: StateFlow<Long> = _pinUnlockedUntil
    fun setPinUnlockedUntil(epochMs: Long) {
        sp.edit { putLong("pin_until", epochMs) }
        _pinUnlockedUntil.value = epochMs
    }

    private val _focusUntil = MutableStateFlow(sp.getLong("focus_until", 0))
    val focusUntil: StateFlow<Long> = _focusUntil
    fun setFocusUntil(epochMs: Long) {
        sp.edit { putLong("focus_until", epochMs) }
        _focusUntil.value = epochMs
    }

    /**
     * When this phone started being protected. Usage before it does not count toward today's limits,
     * so a child who used the phone all morning is not locked the moment protection is switched on.
     * Phones paired before this existed start counting from the first time it is read.
     */
    var protectedSince: Long
        get() = sp.getLong("protected_since", 0).let { v ->
            if (v > 0 || deviceToken == null) v else System.currentTimeMillis().also { now -> sp.edit { putLong("protected_since", now) } }
        }
        set(v) = sp.edit { putLong("protected_since", v) }

    /** While the setup wizard is open, Settings screens are not protected so permissions can be granted. */
    /** Setup steps the phone cannot check (maker settings such as autostart) that the parent marked as done. */
    /** Every app the server has been told about (system ones included). */
    var knownApps: Set<String>
        get() = sp.getStringSet("known_apps", emptySet()) ?: emptySet()
        set(v) = sp.edit { putStringSet("known_apps", v) }

    /** New apps closed on this phone until the server has them on its waiting list: "package|policyVersion". */
    var localPending: Set<String>
        get() = sp.getStringSet("local_pending", emptySet()) ?: emptySet()
        set(v) = sp.edit { putStringSet("local_pending", v) }

    /** The parents' evening note (9 pm), and the day it was last sent. */
    var eveningSummary: Boolean
        get() = sp.getBoolean("evening_summary", true)
        set(v) = sp.edit { putBoolean("evening_summary", v) }
    var summarySentDay: String?
        get() = sp.getString("summary_day", null)
        set(v) = sp.edit { putString("summary_day", v) }

    var manualSteps: Set<String>
        get() = sp.getStringSet("manual_steps", emptySet()) ?: emptySet()
        set(v) = sp.edit { putStringSet("manual_steps", v) }

    /** The protection service ran at least once on this phone (from then on, switching it off covers the phone). */
    var guardEverOn: Boolean
        get() = sp.getBoolean("guard_ever_on", false)
        set(v) = sp.edit { putBoolean("guard_ever_on", v) }

    var setupUntil: Long
        get() = sp.getLong("setup_until", 0)
        set(v) = sp.edit { putLong("setup_until", v) }

    /** Blocked-attempt counter for the current day, reported with usage. */
    fun incrementBlocked(day: String) {
        val key = "blocked_$day"
        sp.edit {
            sp.all.keys.filter { it.startsWith("blocked_") && it != key }.forEach { remove(it) }
            putInt(key, sp.getInt(key, 0) + 1)
        }
    }

    fun blockedCount(day: String) = sp.getInt("blocked_$day", 0)

    fun clearParent() {
        sp.edit { remove("parent_token"); remove("parent_name"); remove("last_seen_event") }
        com.amanfamily.app.call.Calls.disconnect()
        com.amanfamily.app.call.LinkService.stop(appContext)
        com.amanfamily.app.chat.Chat.reset(appContext)
    }

    fun clearChild() {
        sp.edit {
            remove("device_token"); remove("device_state"); remove("pin_until"); remove("focus_until")
            remove("apps_hash"); remove("known_apps"); remove("local_pending"); remove("last_health"); remove("vpn_wanted"); remove("protected_since")
        }
        _state.value = null
        com.amanfamily.app.location.Locator.reset(appContext)
        com.amanfamily.app.call.Calls.disconnect()
        com.amanfamily.app.call.LinkService.stop(appContext)
        com.amanfamily.app.chat.Chat.reset(appContext)
    }
}
