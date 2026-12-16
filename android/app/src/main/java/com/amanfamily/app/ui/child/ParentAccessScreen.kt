package com.amanfamily.app.ui.child

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.amanfamily.app.AmanApp
import com.amanfamily.app.R
import com.amanfamily.app.Routes
import com.amanfamily.app.data.Role
import com.amanfamily.app.engine.Pin
import com.amanfamily.app.guard.DeviceSync
import com.amanfamily.app.guard.DnsVpnService
import com.amanfamily.app.resetTo
import com.amanfamily.app.ui.AmanScaffold
import com.amanfamily.app.ui.ConfirmDialog
import com.amanfamily.app.ui.SectionCard
import com.amanfamily.app.ui.rememberActions
import kotlinx.coroutines.launch

/** Guardian-only area on the child's phone, opened with the family PIN (checked offline). */
@Composable
fun ParentAccessScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val app = AmanApp.get(ctx)
    val state by app.prefs.state.collectAsState()
    val unlockedUntil by app.prefs.pinUnlockedUntil.collectAsState()
    val snack = remember { SnackbarHostState() }
    val act = rememberActions(snack)
    var pin by remember { mutableStateOf("") }
    var failures by remember { mutableIntStateOf(0) }
    var wrong by remember { mutableStateOf(false) }
    var confirmUnlink by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    val unlocked = unlockedUntil > System.currentTimeMillis()
    val hasPin = state?.pinHash != null

    AmanScaffold(stringResource(R.string.parent_access), onBack = { nav.popBackStack() }, snackbar = snack) { mod ->
        Column(mod.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!unlocked) {
                SectionCard {
                    Text(stringResource(if (hasPin) R.string.enter_pin_desc else R.string.no_pin_on_device), style = MaterialTheme.typography.bodyMedium)
                    if (hasPin) {
                        OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(8); wrong = false }, Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.pin_digits)) }, singleLine = true, isError = wrong,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            supportingText = { if (wrong) Text(stringResource(R.string.wrong_pin)) })
                        Button(onClick = {
                            if (Pin.verify(state?.pinHash, pin)) {
                                app.prefs.setPinUnlockedUntil(System.currentTimeMillis() + 15 * 60_000)
                                app.scope.launch { DeviceSync.get(app).report("pin_unlock", throttleMs = 0) }
                                pin = ""
                            } else {
                                wrong = true
                                failures++
                                if (failures >= 3) app.scope.launch { DeviceSync.get(app).report("tamper_attempt", detail = "wrong_pin") }
                            }
                        }, enabled = pin.length >= 4 && failures < 5, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.unlock)) }
                    }
                }
            } else {
                SectionCard(title = stringResource(R.string.unlocked_15)) {
                    Text(stringResource(R.string.unlocked_desc), style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(onClick = { nav.navigate(Routes.SETUP) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.open_setup))
                    }
                    OutlinedButton(onClick = { app.prefs.setPinUnlockedUntil(0) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.lock_again))
                    }
                    OutlinedButton(onClick = { confirmUnlink = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.unlink_this_device), color = MaterialTheme.colorScheme.error)
                    }
                    // Remove AMAN from this phone in one go: leave the family, drop the uninstall guard, ask Android to uninstall.
                    Button(onClick = { confirmRemove = true }, modifier = Modifier.fillMaxWidth().semantics { contentDescription = "remove-app" },
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                        Text(stringResource(R.string.remove_app))
                    }
                }
            }
        }
    }

    if (confirmUnlink) ConfirmDialog(stringResource(R.string.unlink_this_device), stringResource(R.string.unlink_this_device_confirm),
        stringResource(R.string.unlink), {
            act.run(onSuccess = {
                DnsVpnService.stop(app)
                app.prefs.vpnWanted = false
                app.prefs.clearChild()
                app.prefs.role = Role.NONE
                com.amanfamily.app.guard.Protection.releaseAdmin(app)
                nav.resetTo(Routes.WELCOME)
            }) { runCatching { app.deviceApi.deviceUnlink() } }
        }, { confirmUnlink = false }, danger = true)
    if (confirmRemove) ConfirmDialog(stringResource(R.string.remove_app), stringResource(R.string.remove_app_confirm),
        stringResource(R.string.remove_app_go), {
            confirmRemove = false
            act.run(onSuccess = {
                DnsVpnService.stop(app)
                app.prefs.vpnWanted = false
                app.prefs.clearChild()
                app.prefs.role = Role.NONE
                com.amanfamily.app.guard.Protection.releaseAdmin(app)
                com.amanfamily.app.guard.Protection.askUninstall(app)
                nav.resetTo(Routes.WELCOME)
            }) { runCatching { app.deviceApi.deviceUnlink() } }
        }, { confirmRemove = false }, danger = true)
}
