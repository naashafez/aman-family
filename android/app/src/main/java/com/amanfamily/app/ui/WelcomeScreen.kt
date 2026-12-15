package com.amanfamily.app.ui

import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Lock
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import android.app.Activity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.FamilyRestroom
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.amanfamily.app.AmanApp
import com.amanfamily.app.R
import com.amanfamily.app.Routes
import com.amanfamily.app.data.Role

@Composable
fun WelcomeScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val app = AmanApp.get(ctx)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        // Brand header painted with the gradient, running under the status bar.
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 36.dp, bottomEnd = 36.dp)).background(BrandGradient)) {
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(24.dp, 32.dp, 24.dp, 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(88.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Shield, null, Modifier.size(52.dp), tint = Color.White)
                }
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall, color = Color.White)
                Text(stringResource(R.string.welcome_tagline), textAlign = TextAlign.Center, color = Color.White.copy(alpha = 0.9f),
                    style = MaterialTheme.typography.bodyLarge)
            }
        }
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            LanguagePicker()
            Text(stringResource(R.string.welcome_question), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            RoleCard(Icons.Default.FamilyRestroom, stringResource(R.string.role_parent), stringResource(R.string.role_parent_desc), BrandGradient) {
                app.prefs.role = Role.PARENT
                nav.navigate(Routes.AUTH) { popUpTo(Routes.WELCOME) { inclusive = true } }
            }
            RoleCard(Icons.Default.ChildCare, stringResource(R.string.role_child), stringResource(R.string.role_child_desc), WarmGradient) {
                app.prefs.role = Role.CHILD
                nav.navigate(Routes.PAIR) { popUpTo(Routes.WELCOME) { inclusive = true } }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Lock, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.welcome_privacy), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun LanguagePicker() {
    val ctx = LocalContext.current
    val app = AmanApp.get(ctx)
    val current = LocaleHelper.current(ctx)
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        LocaleHelper.NAMES.forEach { (code, label) ->
            FilterChip(selected = current == code, onClick = {
                if (code != current) {
                    app.prefs.language = code
                    (ctx as? Activity)?.recreate()
                }
            }, label = { Text(label) })
        }
    }
}

@Composable
private fun RoleCard(icon: ImageVector, title: String, desc: String, brush: androidx.compose.ui.graphics.Brush, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.size(56.dp).clip(CircleShape).background(brush), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(30.dp), tint = Color.White)
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(desc, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = MaterialTheme.colorScheme.outline)
        }
    }
}
