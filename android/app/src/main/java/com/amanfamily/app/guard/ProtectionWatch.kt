package com.amanfamily.app.guard

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.amanfamily.app.AmanApp
import com.amanfamily.app.MainActivity
import com.amanfamily.app.R
import com.amanfamily.app.data.Role
import com.amanfamily.app.ui.AmanTheme
import com.amanfamily.app.ui.LocaleHelper
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * If the protection service is switched off on the child's phone (from a place the guard could not
 * watch, or while the phone had it stopped), the phone is covered until it is switched back on.
 * Calls to the parents and emergency calls stay available, and a parent's PIN opens the app.
 */
object ProtectionWatch {
    private const val TAG = "AmanWatch"
    private const val NOTE_ID = 7340
    /** Time the child gets in Settings to switch protection back on. */
    const val FIX_GRACE_MS = 90_000L

    @Volatile var fixUntil = 0L

    /** True when the phone must be covered right now. */
    fun needed(c: Context): Boolean = !Protection.accessibilityOn(c) && guarding(c)

    @Volatile private var lastRepair = 0L

    /** With auto-repair the phone switches its protection back on (or restarts a stalled one) by itself. */
    private fun repaired(c: Context): Boolean {
        if (!Protection.canRepair(c)) return false
        val off = !Protection.accessibilityOn(c)
        if (!off && !Protection.accessibilityStalled(c)) return false
        if (!guarding(c)) return false
        val now = System.currentTimeMillis()
        if (now - lastRepair < 20_000) return true
        lastRepair = now
        Log.w(TAG, if (off) "protection was switched off: switching it back on" else "protection stalled: restarting it")
        Protection.repairAccessibility(c, restart = !off)
        if (off) AmanApp.get(c).scope.launch {
            DeviceSync.get(c).report("tamper_attempt", detail = "accessibility_off_repaired", throttleMs = 10 * 60_000)
        }
        return true
    }

    /** The phone is a guarded child phone and no grace (setup, PIN, fixing, updating) applies right now. */
    private fun guarding(c: Context): Boolean {
        val app = AmanApp.get(c)
        if (app.prefs.role != Role.CHILD || !app.prefs.guardEverOn) return false
        val s = app.prefs.state.value ?: return false
        if (!s.policy.uninstallProtection || s.policy.paused) return false
        val now = System.currentTimeMillis()
        val grace = when {
            app.prefs.setupUntil > now -> "setup"
            app.prefs.pinUnlockedUntil.value > now -> "pin"
            fixUntil > now -> "fixing"
            com.amanfamily.app.update.Updater.installing(c) -> "updating"
            else -> null
        }
        if (grace != null) { Log.i(TAG, "protection off, allowed for now: $grace"); return false }
        return true
    }

    fun check(c: Context) {
        if (repaired(c)) { NotificationManagerCompat.from(c).cancel(NOTE_ID); return }
        if (!needed(c)) { NotificationManagerCompat.from(c).cancel(NOTE_ID); return }
        if (ProtectionOffActivity.visible) return
        if (AmanApp.resumedScreens > 0) { Log.i(TAG, "protection off, AMAN is open"); return }  // e.g. a parent entering the PIN
        Log.w(TAG, "protection is off: covering the phone")
        val open = Intent(c, ProtectionOffActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        // With "display over other apps" Android lets us open the screen from the background at once;
        // otherwise a full-screen alert opens it (and stays in the shade as a reminder).
        if (Settings.canDrawOverlays(c)) runCatching { c.startActivity(open) }
        val pi = PendingIntent.getActivity(c, 40, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(c, AmanApp.CH_ALARM)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(c.getString(R.string.watch_off_title))
            .setContentText(c.getString(R.string.watch_off_short))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOngoing(true).setSilent(true)
            .setFullScreenIntent(pi, true)
            .setContentIntent(pi)
            .build()
        if (android.os.Build.VERSION.SDK_INT < 33 || androidx.core.content.ContextCompat.checkSelfPermission(c,
                android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED)
            runCatching { NotificationManagerCompat.from(c).notify(NOTE_ID, n) }
    }
}

class ProtectionOffActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(LocaleHelper.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) { override fun handleOnBackPressed() {} })
        setContent { AmanTheme { Content() } }
    }

    override fun onResume() { super.onResume(); visible = true }
    override fun onPause() { visible = false; super.onPause() }

    @androidx.compose.runtime.Composable
    private fun Content() {
        LaunchedEffect(Unit) {
            while (true) {  // leave as soon as protection is back or a parent opened the phone
                if (!ProtectionWatch.needed(this@ProtectionOffActivity)) { finish(); break }
                delay(1_000)
            }
        }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Default.GppBad, null, Modifier.size(88.dp), tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(20.dp))
                Text(stringResource(R.string.watch_off_title), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.watch_off_body), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(28.dp))
                Button(onClick = {
                    ProtectionWatch.fixUntil = System.currentTimeMillis() + ProtectionWatch.FIX_GRACE_MS
                    if (!Oem.open(this@ProtectionOffActivity, Oem.accessibilityIntents(this@ProtectionOffActivity)))
                        runCatching { startActivity(Protection.accessibilityIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }, modifier = Modifier.fillMaxWidth().testTag("watch-fix")) { Text(stringResource(R.string.watch_off_fix)) }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = {
                    com.amanfamily.app.call.CallActivity.start(this@ProtectionOffActivity, "parents", getString(R.string.call_my_parents), false)
                }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Call, null); Spacer(Modifier.size(8.dp)); Text(stringResource(R.string.call_my_parents))
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = {
                    runCatching { startActivity(Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.block_call)) }
                Spacer(Modifier.height(8.dp))
                // A parent can open the app and enter the PIN (parent area) to pause protection.
                OutlinedButton(onClick = {
                    startActivity(Intent(this@ProtectionOffActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.block_open_aman)) }
            }
        }
    }

    companion object { @Volatile var visible = false }
}
