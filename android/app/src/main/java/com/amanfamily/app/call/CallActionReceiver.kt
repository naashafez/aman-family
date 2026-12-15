package com.amanfamily.app.call

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** "Decline" on the incoming-call notification. */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == DECLINE) Calls.decline()
    }

    companion object { const val DECLINE = "com.amanfamily.app.call.DECLINE" }
}
