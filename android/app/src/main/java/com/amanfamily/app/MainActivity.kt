package com.amanfamily.app

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.amanfamily.app.data.Role
import com.amanfamily.app.ui.AmanTheme
import com.amanfamily.app.ui.LocaleHelper
import com.amanfamily.app.ui.WelcomeScreen
import com.amanfamily.app.ui.child.ChildHomeScreen
import com.amanfamily.app.ui.child.ParentAccessScreen
import com.amanfamily.app.ui.child.PairScreen
import com.amanfamily.app.ui.child.SetupScreen
import com.amanfamily.app.ui.parent.AuthScreen
import com.amanfamily.app.ui.parent.ChildDetailScreen
import com.amanfamily.app.ui.parent.NotificationsScreen
import com.amanfamily.app.ui.parent.ParentHomeScreen
import com.amanfamily.app.ui.parent.RequestsScreen
import com.amanfamily.app.ui.parent.SettingsScreen

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(LocaleHelper.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AmanTheme { AmanNav() } }
    }

    override fun onResume() {
        super.onResume()
        com.amanfamily.app.call.Calls.ensureConnected(this)
    }
}

object Routes {
    const val WELCOME = "welcome"
    const val AUTH = "parent/auth"
    const val HOME = "parent/home"
    const val CHILD = "parent/child/{id}"
    fun child(id: String) = "parent/child/$id"
    const val REQUESTS = "parent/requests"
    const val NOTIFICATIONS = "parent/notifications"
    const val SETTINGS = "parent/settings"
    const val PAIR = "child/pair"
    const val SETUP = "child/setup"
    const val KID_HOME = "child/home"
    const val PARENT_ACCESS = "child/parent"
}

fun startRoute(app: AmanApp): String = when (app.prefs.role) {
    Role.NONE -> Routes.WELCOME
    Role.PARENT -> if (app.prefs.parentToken != null) Routes.HOME else Routes.AUTH
    Role.CHILD -> when {
        app.prefs.deviceToken == null -> Routes.PAIR
        else -> Routes.KID_HOME
    }
}

fun NavHostController.resetTo(route: String) = navigate(route) { popUpTo(0) { inclusive = true } }

@Composable
private fun AmanNav() {
    val nav = rememberNavController()
    val app = AmanApp.get(androidx.compose.ui.platform.LocalContext.current)
    val expired by app.sessionExpired.collectAsState()
    LaunchedEffect(expired) {
        if (expired) { app.ackSessionExpired(); nav.resetTo(Routes.AUTH) }
    }
    NavHost(nav, startDestination = startRoute(app)) {
        composable(Routes.WELCOME) { WelcomeScreen(nav) }
        composable(Routes.AUTH) { AuthScreen(nav) }
        composable(Routes.HOME) { ParentHomeScreen(nav) }
        composable(Routes.CHILD) { ChildDetailScreen(nav, it.arguments?.getString("id").orEmpty()) }
        composable(Routes.REQUESTS) { RequestsScreen(nav) }
        composable(Routes.NOTIFICATIONS) { NotificationsScreen(nav) }
        composable(Routes.SETTINGS) { SettingsScreen(nav) }
        composable(Routes.PAIR) { PairScreen(nav) }
        composable(Routes.SETUP) { SetupScreen(nav) }
        composable(Routes.KID_HOME) { ChildHomeScreen(nav) }
        composable(Routes.PARENT_ACCESS) { ParentAccessScreen(nav) }
    }
}
