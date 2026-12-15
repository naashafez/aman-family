package com.amanfamily.app.guard

import android.app.role.RoleManager
import android.content.Context
import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import androidx.annotation.RequiresApi
import com.amanfamily.app.AmanApp
import com.amanfamily.app.data.ContactsPolicy
import com.amanfamily.app.data.Role
import kotlinx.coroutines.launch

/**
 * Android only asks this service about calls from numbers that are NOT in the phone's contacts.
 * Such a call is allowed when the number is on the parents' trusted list; otherwise, as the parents chose,
 * it is blocked and/or the parents are told about it.
 */
class CallScreener : CallScreeningService() {
    override fun onScreenCall(details: Call.Details) {
        if (Build.VERSION.SDK_INT < 29) { respondToCall(details, CallResponse.Builder().build()); return }
        screen(details)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun screen(details: Call.Details) {
        val app = AmanApp.get(this)
        val policy = app.prefs.state.value?.policy?.contacts
        val incoming = details.callDirection == Call.Details.DIRECTION_INCOMING
        if (app.prefs.role != Role.CHILD || policy == null || !incoming) {
            respondToCall(details, CallResponse.Builder().build())
            return
        }
        val number = details.handle?.schemeSpecificPart.orEmpty()
        val decision = CallRules.decide(policy, number)
        val r = CallResponse.Builder()
        if (decision.block) r.setDisallowCall(true).setRejectCall(true).setSkipCallLog(false).setSkipNotification(false)
        respondToCall(details, r.build())
        if (decision.report) app.scope.launch {
            DeviceSync.get(app).report("unknown_call", number.ifBlank { "hidden" },
                "${number.ifBlank { "hidden" }}|${if (decision.block) "blocked" else "allowed"}", throttleMs = 60_000)
        }
    }

    companion object {
        fun held(c: Context): Boolean = Build.VERSION.SDK_INT >= 29 &&
            c.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true

        fun available(c: Context): Boolean = Build.VERSION.SDK_INT >= 29 &&
            c.getSystemService(RoleManager::class.java)?.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) == true

        fun requestIntent(c: Context) = if (Build.VERSION.SDK_INT >= 29)
            c.getSystemService(RoleManager::class.java)?.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING) else null

        fun wanted(p: ContactsPolicy?) = p != null && (p.blockUnknownCalls || p.alertUnknownCalls)
    }
}

/** Pure rules, unit-tested. */
object CallRules {
    data class Decision(val block: Boolean, val report: Boolean)

    /** Numbers match on their last 9 digits, so "+90 555 123 45 67" and "0555 123 4567" are the same. */
    fun key(number: String): String = number.filter { it.isDigit() }.takeLast(9)

    fun trusted(p: ContactsPolicy, number: String): Boolean {
        val k = key(number)
        return k.length >= 3 && p.trusted.any { key(it.number) == k }
    }

    fun decide(p: ContactsPolicy, number: String): Decision {
        if (trusted(p, number)) return Decision(block = false, report = false)
        return Decision(block = p.blockUnknownCalls, report = p.alertUnknownCalls || p.blockUnknownCalls)
    }
}
