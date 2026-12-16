package com.amanfamily.app.ui.child

import androidx.compose.material.icons.filled.Layers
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
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.amanfamily.app.guard.Oem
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
 * Guided setup on the child's phone, one step at a time, with what to tap on this make of phone. Every
 * permission is explained and granted by the person holding the phone (normally the parent during setup);
 * nothing is enabled silently. Where it can, the app comes back by itself once a switch is turned on.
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
    val overlayOk = remember(tick) { Settings.canDrawOverlays(ctx) }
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
    val brand = Oem.brand
    var manual by remember { mutableStateOf(app.prefs.manualSteps) }
    var skipped by rememberSaveable { mutableStateOf(setOf<String>()) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    fun markManual(id: String) { manual = manual + id; app.prefs.manualSteps = manual; tick++ }

    // Every step: what it is, how to do it on this phone, whether it is done, and what "Open" does.
    val steps = buildList {
        if (Build.VERSION.SDK_INT >= 33) add(WizStep("notif", Icons.Default.Notifications, R.string.perm_notifications,
            R.string.perm_notifications_desc, R.string.how_notifications, notif, false) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) })
        add(WizStep("usage", Icons.Default.QueryStats, R.string.perm_usage, R.string.perm_usage_desc, R.string.how_usage, usage, true) {
            Oem.returnWhen(ctx) { Protection.usageAccessOn(ctx) }
            open(Protection.usageAccessIntent(ctx), Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) })
        add(WizStep("a11y", Icons.Default.Visibility, R.string.perm_accessibility, R.string.perm_accessibility_desc,
            if (Build.VERSION.SDK_INT >= 33) R.string.how_accessibility_restricted else R.string.how_accessibility, a11y, true,
            extra = if (Build.VERSION.SDK_INT >= 33) ({ FilledTonalButton(onClick = { open(Protection.appDetailsIntent(ctx)) },
                modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.open_app_info)) } }) else null) {
            Oem.returnWhen(ctx) { Protection.accessibilityOn(ctx) }
            if (!Oem.open(ctx, Oem.accessibilityIntents(ctx))) open(Protection.accessibilityIntent()) })
        // Lets the app cover the phone at once if protection is ever switched off.
        add(WizStep("overlay", Icons.Default.Layers, R.string.perm_overlay, R.string.perm_overlay_desc, R.string.how_overlay, overlayOk, false) {
            Oem.returnWhen(ctx) { Settings.canDrawOverlays(ctx) }
            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + ctx.packageName)),
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) })
        add(WizStep("battery", Icons.Default.BatterySaver, R.string.perm_battery, R.string.perm_battery_desc,
            when (brand) { Oem.Brand.XIAOMI -> R.string.how_battery_xiaomi; Oem.Brand.SAMSUNG -> R.string.how_battery_samsung
                else -> R.string.how_battery }, battery, false) {
            Oem.returnWhen(ctx) { Protection.batteryExempt(ctx) }
            open(Protection.batteryIntent(ctx), Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) })
        // Maker settings the phone cannot report: the parent confirms them with "I did it".
        if (brand == Oem.Brand.XIAOMI) {
            add(WizStep("miui_battery", Icons.Default.BatterySaver, R.string.oem_nolimits_title, R.string.oem_nolimits_desc,
                R.string.how_nolimits_xiaomi, "miui_battery" in manual, false, manual = true) { Oem.open(ctx, listOf(Oem.appDetails(ctx))) })
            add(WizStep("miui_popups", Icons.Default.OpenInNew, R.string.oem_popups_title, R.string.oem_popups_desc,
                R.string.how_popups_xiaomi, "miui_popups" in manual, false, manual = true) { Oem.open(ctx, Oem.miuiPermissions(ctx)) })
        }
        if (brand != Oem.Brand.OTHER && brand != Oem.Brand.SAMSUNG) add(WizStep("autostart", Icons.Default.PlayCircle,
            R.string.oem_autostart_title, R.string.oem_autostart_desc, R.string.how_autostart, "autostart" in manual, false, manual = true) {
            Oem.open(ctx, Oem.autostartIntents(ctx)) })
        add(WizStep("location", Icons.Default.LocationOn, R.string.perm_location,
            if (locFg && !locAll) R.string.perm_location_always_desc else R.string.perm_location_desc,
            if (locFg) R.string.how_location_always else R.string.how_location, locAll, false) {
            if (!locFg) locLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            else if (Build.VERSION.SDK_INT >= 29) bgLocLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) })
        add(WizStep("vpn", Icons.Default.Language, R.string.perm_vpn, R.string.perm_vpn_desc, R.string.how_vpn, vpn, false) {
            val prep = VpnService.prepare(ctx)
            if (prep != null) vpnLauncher.launch(prep) else { app.prefs.vpnWanted = true; DnsVpnService.start(ctx); tick++ } })
        add(WizStep("admin", Icons.Default.AdminPanelSettings, R.string.perm_admin, R.string.perm_admin_desc, R.string.how_admin, admin, false) {
            open(Protection.adminIntent(ctx, adminExplanation)) })
        if (callsWanted) add(WizStep("calls", Icons.Default.Call, R.string.perm_calls, R.string.perm_calls_desc, R.string.how_calls, calls, false) {
            com.amanfamily.app.guard.CallScreener.requestIntent(ctx)?.let { runCatching { roleLauncher.launch(it) } } })
        if (brand != Oem.Brand.OTHER) add(WizStep("recents", Icons.Default.Lock, R.string.oem_recents_title, R.string.oem_recents_desc,
            R.string.how_recents, "recents" in manual, false, manual = true) { markManual("recents") })
    }
    val doneCount = steps.count { it.done }
    val current = steps.firstOrNull { !it.done && it.id !in skipped }

    AmanScaffold(stringResource(R.string.setup_title)) { mod ->
        Column(mod.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.wizard_progress, doneCount, steps.size), style = MaterialTheme.typography.titleMedium)
            LinearProgressIndicator(progress = { doneCount / steps.size.toFloat() }, modifier = Modifier.fillMaxWidth().height(8.dp))
            if (current != null && !showAll) {
                // One step at a time, big and clear.
                SectionCard(container = MaterialTheme.colorScheme.primaryContainer) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(current.icon, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(current.title) + if (current.required) " *" else "", style = MaterialTheme.typography.titleLarge)
                    }
                    Text(stringResource(current.desc), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(current.how), style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.semantics { contentDescription = "wizard-how" })
                    if (current.id != "recents") Button(onClick = current.open, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                        Text(stringResource(if (current.manual) R.string.wizard_open_settings else R.string.wizard_do_it))
                    }
                    current.extra?.invoke()
                    if (current.manual) FilledTonalButton(onClick = { markManual(current.id) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.wizard_i_did_it))
                    }
                    if (!current.manual) Text(stringResource(R.string.wizard_comes_back), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!current.required) TextButton(onClick = { skipped = skipped + current.id }, modifier = Modifier.align(Alignment.End)) {
                        Text(stringResource(R.string.wizard_skip))
                    }
                }
            } else if (current == null) {
                SectionCard(container = MaterialTheme.colorScheme.primaryContainer) {
                    Text(stringResource(R.string.wizard_all_done), style = MaterialTheme.typography.titleLarge)
                }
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
            TextButton(onClick = { showAll = !showAll }) {
                Text(stringResource(if (showAll) R.string.wizard_one_by_one else R.string.wizard_show_all))
            }
            if (showAll) steps.forEach { st ->
                Step(st.icon, st.title, st.desc, st.done, st.required) { st.open() }
            }
        }
    }
}

private class WizStep(
    val id: String, val icon: ImageVector, val title: Int, val desc: Int, val how: Int, val done: Boolean, val required: Boolean,
    val manual: Boolean = false, val extra: (@Composable () -> Unit)? = null, val open: () -> Unit,
)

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
