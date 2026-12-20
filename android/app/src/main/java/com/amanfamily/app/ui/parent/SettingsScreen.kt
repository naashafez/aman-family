package com.amanfamily.app.ui.parent

import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Row
import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.navigation.NavHostController
import com.amanfamily.app.AmanApp
import com.amanfamily.app.BuildConfig
import com.amanfamily.app.R
import com.amanfamily.app.Routes
import com.amanfamily.app.data.CodeResponse
import com.amanfamily.app.data.Role
import com.amanfamily.app.resetTo
import com.amanfamily.app.ui.AmanScaffold
import com.amanfamily.app.ui.ConfirmDialog
import com.amanfamily.app.ui.LanguagePicker
import com.amanfamily.app.ui.LocaleHelper
import com.amanfamily.app.ui.SectionCard
import com.amanfamily.app.ui.TextInputDialog
import com.amanfamily.app.ui.rememberActions
import com.amanfamily.app.ui.rememberRemote
import java.io.File

@Composable
fun SettingsScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val app = AmanApp.get(ctx)
    val me = rememberRemote { app.parentApi.me() }
    val family = rememberRemote { app.parentApi.family() }
    val snack = remember { SnackbarHostState() }
    val act = rememberActions(snack)
    var pinDialog by remember { mutableStateOf(false) }
    var joinDialog by remember { mutableStateOf(false) }
    var invite by remember { mutableStateOf<CodeResponse?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmLogout by remember { mutableStateOf(false) }
    val owner = me.data?.account?.role == "owner"

    fun signOut() {
        app.prefs.clearParent()
        app.prefs.role = Role.NONE
        nav.resetTo(Routes.WELCOME)
    }

    AmanScaffold(stringResource(R.string.settings), onBack = { nav.popBackStack() }, snackbar = snack) { mod ->
        Column(mod.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            me.data?.let { m ->
                SectionCard(title = stringResource(R.string.account)) {
                    Text(m.account.name, style = MaterialTheme.typography.titleMedium)
                    Text(m.account.email, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(if (owner) R.string.role_owner else R.string.role_guardian), style = MaterialTheme.typography.bodySmall)
                }
            }
            SectionCard(title = stringResource(R.string.language)) {
                LanguagePicker()
                // keep the server in sync so emails/notifications use the same language
                val lang = LocaleHelper.current(ctx)
                val serverLocale = me.data?.account?.locale
                androidx.compose.runtime.LaunchedEffect(serverLocale, lang) {
                    if (serverLocale != null && serverLocale != lang) runCatching { app.parentApi.setLocale(lang) }
                }
            }
            SectionCard(title = stringResource(R.string.summary_setting)) {
                var on by remember { mutableStateOf(app.prefs.eveningSummary) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.summary_setting), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.summary_setting_desc), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    androidx.compose.material3.Switch(on, { on = it; app.prefs.eveningSummary = it })
                }
                androidx.compose.material3.TextButton(onClick = {
                    app.scope.launch { com.amanfamily.app.guard.EveningSummary.maybeSend(app, force = true) }
                }) { Text(stringResource(R.string.summary_now)) }
            }
            SectionCard(title = stringResource(R.string.self_repair_title)) {
                // Easier than maximum protection: one command, no accounts to remove. The app then switches its
                // protection back on by itself and restarts it when the phone stops it.
                // second line: Android's own battery list, which Xiaomi's "no restrictions" does not cover
                val pkg = com.amanfamily.app.BuildConfig.APPLICATION_ID
                val fix = "adb shell pm grant $pkg android.permission.WRITE_SECURE_SETTINGS\n" +
                    "adb shell dumpsys deviceidle whitelist +$pkg"
                val clip = androidx.compose.ui.platform.LocalClipboardManager.current
                Text(stringResource(R.string.self_repair_desc), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.self_repair_steps), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(fix, style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth())
                }
                androidx.compose.material3.TextButton(onClick = { clip.setText(androidx.compose.ui.text.AnnotatedString(fix)) }) {
                    Text(stringResource(R.string.copy))
                }
            }
            SectionCard(title = stringResource(R.string.owner_mode_title)) {
                // The strongest protection Android offers: one command from a computer, once, on the child's phone.
                val cmd = "adb shell dpm set-device-owner ${com.amanfamily.app.BuildConfig.APPLICATION_ID}/com.amanfamily.app.guard.AdminReceiver"
                val clip = androidx.compose.ui.platform.LocalClipboardManager.current
                Text(stringResource(R.string.owner_mode_desc), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.owner_mode_steps), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(cmd, style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth())
                }
                androidx.compose.material3.TextButton(onClick = { clip.setText(androidx.compose.ui.text.AnnotatedString(cmd)) }) {
                    Text(stringResource(R.string.copy))
                }
            }
            SectionCard(title = stringResource(R.string.parent_pin)) {
                Text(stringResource(R.string.parent_pin_desc), style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { pinDialog = true }) {
                    Text(stringResource(if (me.data?.family?.hasPin == true) R.string.change_pin else R.string.set_pin))
                }
            }
            SectionCard(title = stringResource(R.string.guardians)) {
                family.data?.guardians?.forEach { g ->
                    Text("${g.name} · ${g.email}", style = MaterialTheme.typography.bodyMedium)
                }
                if (owner) Button(onClick = { act.run { invite = app.parentApi.invite() } }) { Text(stringResource(R.string.invite_guardian)) }
                if (family.data?.children?.isEmpty() == true) TextButton(onClick = { joinDialog = true }) { Text(stringResource(R.string.join_family)) }
            }
            SectionCard(title = stringResource(R.string.web_dashboard)) {
                Text(stringResource(R.string.web_dashboard_desc), style = MaterialTheme.typography.bodyMedium)
                for ((label, path) in listOf(R.string.open_dashboard to "", R.string.support to "support", R.string.subscription to "billing")) {
                    OutlinedButton(onClick = {
                        runCatching {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW, (BuildConfig.API_URL.trimEnd('/') + "/app/#/" + path).toUri()))
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(label)) }
                }
            }
            SectionCard(title = stringResource(R.string.privacy)) {
                Text(stringResource(R.string.privacy_desc), style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = {
                    act.run {
                        val json = app.parentApi.exportData()
                        val dir = File(ctx.cacheDir, "export").apply { mkdirs() }
                        val file = File(dir, "aman-family-data.json").apply { writeText(json) }
                        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
                        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/json")
                            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.export_data)) }
                OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.delete_account), color = MaterialTheme.colorScheme.error)
                }
            }
            Button(onClick = { confirmLogout = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.sign_out)) }
        }
    }

    if (pinDialog) TextInputDialog(stringResource(R.string.set_pin), stringResource(R.string.pin_digits), confirm = stringResource(R.string.save),
        numeric = true, onConfirm = { pin ->
            if (pin.length in 4..8 && pin.all(Char::isDigit)) {
                pinDialog = false
                act.run(app.getString(R.string.pin_saved), me::reload) { app.parentApi.setPin(pin) }
            }
        }, onDismiss = { pinDialog = false })
    if (joinDialog) TextInputDialog(stringResource(R.string.join_family), stringResource(R.string.invite_code), confirm = stringResource(R.string.join),
        numeric = true, onConfirm = { code ->
            joinDialog = false
            act.run(onSuccess = { nav.resetTo(Routes.HOME) }) { app.parentApi.join(code.filter(Char::isDigit)) }
        }, onDismiss = { joinDialog = false })
    invite?.let { c ->
        val shareText = stringResource(R.string.invite_share_text, c.code)
        ConfirmDialog(stringResource(R.string.invite_guardian), stringResource(R.string.invite_code_msg, "\u2066" + c.code.chunked(4).joinToString(" ") + "\u2069"),
            stringResource(R.string.share), {
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, shareText), null))
            }, { invite = null })
    }
    if (confirmDelete) ConfirmDialog(stringResource(R.string.delete_account), stringResource(R.string.delete_account_confirm),
        stringResource(R.string.delete), { act.run(onSuccess = ::signOut) { app.parentApi.deleteAccount() } }, { confirmDelete = false }, danger = true)
    if (confirmLogout) ConfirmDialog(stringResource(R.string.sign_out), stringResource(R.string.sign_out_confirm), stringResource(R.string.sign_out),
        { act.run(onSuccess = ::signOut) { runCatching { app.parentApi.logout() } } }, { confirmLogout = false })
}
