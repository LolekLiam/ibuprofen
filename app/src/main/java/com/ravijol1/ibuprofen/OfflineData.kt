package com.ravijol1.ibuprofen

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import java.text.DateFormat
import java.util.Date

internal val LocalOffline = compositionLocalOf { false }

@Composable
internal fun rememberOffline(): Boolean {
    val context = LocalContext.current
    val manager = remember { context.getSystemService(ConnectivityManager::class.java) }
    fun online() = manager.getNetworkCapabilities(manager.activeNetwork)
        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    var offline by remember { mutableStateOf(!online()) }
    DisposableEffect(manager) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) { offline = true }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                offline = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }
        }
        manager.registerDefaultNetworkCallback(callback)
        onDispose { manager.unregisterNetworkCallback(callback) }
    }
    return offline
}

internal fun savedLabel(saved: Long, offline: Boolean): String {
    val status = if (offline) "Offline" else "Couldn’t refresh"
    if (saved <= 0) return "$status · Showing saved data"
    val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(saved))
    return "$status · Last synced $date"
}
