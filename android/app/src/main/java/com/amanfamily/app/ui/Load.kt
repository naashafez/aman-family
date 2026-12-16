package com.amanfamily.app.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.amanfamily.app.R
import com.amanfamily.app.data.ApiException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Remote data for a screen: loaded on start, refreshed on resume and on demand. */
@Stable
class Remote<T>(private val trigger: MutableState<Int>) {
    var data by mutableStateOf<T?>(null)
        internal set
    var error by mutableStateOf<Throwable?>(null)
        internal set
    var loading by mutableStateOf(true)
        internal set

    fun reload() { trigger.value++ }
}

@Composable
fun <T> rememberRemote(vararg keys: Any?, pollMs: Long = 0, load: suspend () -> T): Remote<T> {
    val trigger = remember { mutableIntStateOf(0) }
    val remote = remember(*keys) { Remote<T>(trigger) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(remote, trigger.intValue) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                remote.loading = remote.data == null
                try {
                    remote.data = load()
                    remote.error = null
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    remote.error = e
                }
                remote.loading = false
                if (pollMs <= 0) break
                delay(pollMs)
            }
        }
    }
    return remote
}

/** Runs an action, shows a snackbar with the outcome and refreshes on success. */
class Actions(private val scope: CoroutineScope, private val snack: SnackbarHostState, private val ctx: android.content.Context) {
    var busy by mutableStateOf(false)
        private set

    fun run(successMsg: String? = null, onSuccess: () -> Unit = {}, block: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true
            try {
                block()
                successMsg?.let { snack.showSnackbar(it) }
                onSuccess()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                snack.showSnackbar(message(e))
            } finally {
                busy = false
            }
        }
    }

    private fun message(e: Throwable): String {
        val id = when ((e as? ApiException)?.code) {
            "network" -> R.string.err_network
            "rate_limited" -> R.string.err_rate_limited
            "invalid_input" -> R.string.err_invalid_input
            "invalid_code" -> R.string.err_invalid_code
            "family_not_empty" -> R.string.err_family_not_empty
            "forbidden" -> R.string.err_forbidden
            "too_many_pending" -> R.string.err_too_many_pending
            "already_decided" -> R.string.err_already_decided
            "child_offline" -> R.string.find_offline
            else -> R.string.err_unknown
        }
        return ctx.getString(id)
    }
}

@Composable
fun rememberActions(snack: SnackbarHostState): Actions {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    return remember(snack) { Actions(scope, snack, ctx) }
}
