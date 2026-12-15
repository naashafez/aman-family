package com.amanfamily.app.ui.child

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.QueryStats
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavHostController
import com.amanfamily.app.AmanApp
import com.amanfamily.app.R
import com.amanfamily.app.Routes
import com.amanfamily.app.guard.DeviceSync
import com.amanfamily.app.guard.DnsVpnService
import com.amanfamily.app.guard.Protection
import com.amanfamily.app.resetTo
import com.amanfamily.app.ui.AmanScaffold
import com.amanfamily.app.ui.SectionCard
import com.amanfamily.app.location.Locator
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Guided setup on the child's phone. Every permission is explained and granted by the person
 * holding the phone (normally the parent during setup); nothing is enabled silently.
 */
@Composable
fun SetupScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val activity = ctx as Activity
    val app = AmanApp.get(ctx)
    var tick by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                app.prefs.setupUntil = System.currentTimeMillis() + 10 * 60_000
                tick++
                delay(1500)
            }
        }
    }
    val vpnLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (Protection.vpnPrepared(ctx)) { app.prefs.vpnWanted = true; DnsVpnService.start(ctx) }
        tick++
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val locLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    val bgLocLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        tick++
        if (!it) runCatching { activity.startActivity(Protection.appDetailsIntent(ctx)) }  // some phones only offer "Allow all the time" in app settings
    }

    fun open(intent: Intent, fallback: Intent? = null) {
        try { activity.startActivity(intent) } catch (_: ActivityNotFoundException) {
            fallback?.let { runCatching { activity.startActivity(it) } }
        }
    }

    // Re-read the system state on every tick: the user grants permissions in other screens.
    val usage = remember(tick) { Protection.usageAccessOn(ctx) }
    val a11y = remember(tick) { Protection.accessibilityOn(ctx) }
    val vpn = remember(tick) { Protection.vpnPrepared(ctx) && (DnsVpnService.running || app.prefs.vpnWanted) }
    val admin = remember(tick) { Protection.adminOn(ctx) }
    val notif = remember(tick) { Protection.notificationsOn(ctx) }
    val battery = remember(tick) { Protection.batteryExempt(ctx) }
    val locFg = remember(tick) { Locator.permitted(ctx) }
    val locAll = remember(tick) { locFg && Locator.background(ctx) }
    val strictDns = remember(tick) { Protection.privateDnsStrict(ctx) }
    val calls = remember(tick) { com.amanfamily.app.guard.CallScreener.held(ctx) }
    val setupState by app.prefs.state.collectAsState()
    val callsWanted = com.amanfamily.app.guard.CallScreener.available(ctx) &&
        com.amanfamily.app.guard.CallScreener.wanted(setupState?.policy?.contacts)
    val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { tick++ }
    val required = usage && a11y

    val adminExplanation = stringResource(R.string.admin_explanation)
    AmanScaffold(stringResource(R.string.setup_title)) { mod ->
        Column(mod.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.setup_intro), style = MaterialTheme.typography.bodyMedium)
            Step(Icons.Default.QueryStats, R.string.perm_usage, R.string.perm_usage_desc, usage, true) {
                open(Protection.usageAccessIntent(ctx), Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
            Step(Icons.Default.Visibility, R.string.perm_accessibility, R.string.perm_accessibility_desc, a11y, true) {
                open(Protection.accessibilityIntent())
            }
            if (Build.VERSION.SDK_INT >= 33 && !required) SectionCard(container = MaterialTheme.colorScheme.secondaryContainer) {
                Text(stringResource(R.string.restricted_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.restricted_desc), style = MaterialTheme.typography.bodySmall)
                FilledTonalButton(onClick = { open(Protection.appDetailsIntent(ctx)) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.open_app_info))
                }
            }
            Step(Icons.Default.Language, R.string.perm_vpn, R.string.perm_vpn_desc, vpn, false) {
                val prep = VpnService.prepare(ctx)
                if (prep != null) vpnLauncher.launch(prep) else { app.prefs.vpnWanted = true; DnsVpnService.start(ctx); tick++ }
            }
            Step(Icons.Default.AdminPanelSettings, R.string.perm_admin, R.string.perm_admin_desc, admin, false) {
                open(Protection.adminIntent(ctx, adminExplanation))
            }
            if (Build.VERSION.SDK_INT >= 33) Step(Icons.Default.Notifications, R.string.perm_notifications, R.string.perm_notifications_desc, notif, false) {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            Step(Icons.Default.LocationOn, R.string.perm_location,
                if (locFg && !locAll) R.string.perm_location_always_desc else R.string.perm_location_desc, locAll, false) {
                if (!locFg) locLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                else if (Build.VERSION.SDK_INT >= 29) bgLocLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            }
            if (callsWanted) Step(Icons.Default.Call, R.string.perm_calls, R.string.perm_calls_desc, calls, false) {
                com.amanfamily.app.guard.CallScreener.requestIntent(ctx)?.let { runCatching { roleLauncher.launch(it) } }
            }
            Step(Icons.Default.BatterySaver, R.string.perm_battery, R.string.perm_battery_desc, battery, false) {
                open(Protection.batteryIntent(ctx), Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
            if (strictDns) SectionCard(container = MaterialTheme.colorScheme.errorContainer) {
                Text(stringResource(R.string.private_dns_warning))
            }
            Button(
                onClick = {
                    app.prefs.setupUntil = 0
                    app.scope.launch { DeviceSync.get(app).sync(force = true) }
                    nav.resetTo(Routes.KID_HOME)
                },
                enabled = required, modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(if (required) R.string.setup_finish else R.string.setup_required_missing)) }
        }
    }
}

@Composable
private fun Step(icon: ImageVector, title: Int, desc: Int, done: Boolean, required: Boolean, onClick: () -> Unit) {
    SectionCard(container = if (done) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(title) + if (required) " *" else "", style = MaterialTheme.typography.titleMedium)
                Text(stringResource(desc), style = MaterialTheme.typography.bodySmall)
            }
            Icon(if (done) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, null,
                tint = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
        }
        if (!done) FilledTonalButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.enable)) }
    }
}
