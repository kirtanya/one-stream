package com.kirtanya.reel.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextAlign
import com.kirtanya.reel.ui.theme.Tokens

@Composable
fun LoadingBox(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = Tokens.Colors.accent)
    }
}

@Composable
fun ErrorBox(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(Tokens.Space.xl), contentAlignment = Alignment.Center) {
        // TV: tighter, quieter text, and focus starts on Try again (nothing else on the page can take it).
        val tv = LocalIsTv.current
        val again = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (tv) Tokens.Space.m else Tokens.Space.l)) {
            Text(message, style = Tokens.Type.body, color = if (tv) Tokens.Colors.textTertiary else Tokens.Colors.textMuted, textAlign = TextAlign.Center)
            ReelButton("Try again", onRetry, androidx.compose.ui.Modifier.focusRequester(again), icon = Icons.Rounded.Refresh)
        }
        if (tv) RequestFocusOnce(again)
    }
}

/** Renders a [Load]: spinner, error with retry, or [content]. */
@Composable
fun <T> LoadView(load: Load<T>, retry: Retry, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    when (load) {
        Load.Loading -> LoadingBox(modifier)
        is Load.Failed -> ErrorBox(load.message, { retry() }, modifier)
        is Load.Ready -> content(load.value)
    }
}

/** True while the device has no validated internet (Home says "You're offline" instead of an error). */
@Composable
fun rememberOffline(): Boolean {
    val context = androidx.compose.ui.platform.LocalContext.current
    val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
    fun online() = cm?.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    var offline by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(!online()) }
    androidx.compose.runtime.DisposableEffect(cm) {
        val callback = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) { offline = !online() }
            override fun onLost(network: android.net.Network) { offline = !online() }
        }
        runCatching { cm?.registerDefaultNetworkCallback(callback) }
        onDispose { runCatching { cm?.unregisterNetworkCallback(callback) } }
    }
    return offline
}

/**
 * A yes / no question. On TV it takes the prototype's dialog look (420 dp wide, larger corners, a lighter surface, the
 * question in the title style); the phone keeps Material's own size.
 */
@Composable
fun ConfirmDialog(
    title: String,
    body: String?,
    onDismiss: () -> Unit,
    confirm: @Composable () -> Unit,
    dismiss: @Composable () -> Unit,
) {
    val tv = LocalIsTv.current
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        modifier = if (tv) Modifier.width(TV_DIALOG_WIDTH) else Modifier,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = !tv),
        shape = if (tv) androidx.compose.foundation.shape.RoundedCornerShape(Tokens.Radius.xl) else androidx.compose.material3.AlertDialogDefaults.shape,
        containerColor = if (tv) Tokens.Colors.surface2 else Tokens.Colors.surface1,
        title = { Text(title, style = if (tv) Tokens.Type.title else Tokens.Type.heading, color = Tokens.Colors.text, maxLines = 4, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
        text = body?.let { b -> { Text(b, style = Tokens.Type.body, color = Tokens.Colors.textSecondary) } },
        confirmButton = confirm,
        dismissButton = dismiss,
    )
}

private val TV_DIALOG_WIDTH = 420.dp
