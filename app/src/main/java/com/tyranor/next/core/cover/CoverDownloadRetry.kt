package com.tyranor.next.core.cover

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.shareIn

internal object CoverDownloadRetry {
    const val INITIAL_DELAY_MILLIS = 1_000L
    private const val MAX_DELAY_MILLIS = 15_000L

    fun nextDelayMillis(previous: Long): Long = (previous * 2).coerceAtMost(MAX_DELAY_MILLIS)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var recoveries: Flow<Unit>? = null

    /** 一批等待重试的图片只注册一个默认网络回调。 */
    @Synchronized
    fun networkRecoveries(context: Context): Flow<Unit> {
        return recoveries ?: observeNetworkRecovery(context.applicationContext)
            .shareIn(scope, SharingStarted.WhileSubscribed()).also { recoveries = it }
    }

    private fun observeNetworkRecovery(context: Context): Flow<Unit> = callbackFlow {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        if (connectivity == null) {
            close()
            return@callbackFlow
        }
        val callback = try {
            var current = connectivity.activeNetwork
            var validated = current?.let(connectivity::getNetworkCapabilities)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    val nowValidated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    if (network != current || (nowValidated && !validated)) trySend(Unit)
                    current = network
                    validated = nowValidated
                }

                override fun onLost(network: Network) {
                    if (network == current) {
                        current = null
                        validated = false
                    }
                }
            }.also(connectivity::registerDefaultNetworkCallback)
        } catch (e: RuntimeException) {
            if (e is CancellationException) throw e
            close()
            return@callbackFlow
        }
        awaitClose { connectivity.unregisterNetworkCallback(callback) }
    }
}
