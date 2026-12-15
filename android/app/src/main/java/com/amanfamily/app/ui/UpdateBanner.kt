package com.amanfamily.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.amanfamily.app.R
import com.amanfamily.app.update.UpdatePhase
import com.amanfamily.app.update.Updater
import kotlinx.coroutines.launch

/** Shown at the top of the home screens when a newer app is available. */
@Composable
fun UpdateBanner() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by Updater.state.collectAsState()
    if (!st.newer) return
    val r = st.release ?: return
    SectionCard(Modifier.semantics { contentDescription = "update-banner" }, container = MaterialTheme.colorScheme.primaryContainer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.SystemUpdate, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.update_available, r.versionName), style = MaterialTheme.typography.titleMedium)
        }
        when (st.phase) {
            UpdatePhase.DOWNLOADING -> {
                Text(stringResource(R.string.update_downloading, (st.progress * 100).toInt()), style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = { st.progress }, modifier = Modifier.fillMaxWidth())
            }
            UpdatePhase.INSTALLING -> Text(stringResource(R.string.update_installing), style = MaterialTheme.typography.bodySmall)
            else -> {
                Text(stringResource(if (st.phase == UpdatePhase.FAILED) R.string.update_failed else R.string.update_keeps_settings),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (st.phase == UpdatePhase.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                if (!Updater.canInstall(ctx)) Text(stringResource(R.string.update_permission_hint), style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = {
                        if (!Updater.canInstall(ctx)) ctx.startActivity(Updater.permissionIntent(ctx))
                        else scope.launch { Updater.install(ctx) }
                    }) { Text(stringResource(R.string.update_now)) }
                }
            }
        }
    }
}
