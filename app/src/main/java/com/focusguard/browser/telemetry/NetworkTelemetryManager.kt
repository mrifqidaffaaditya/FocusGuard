package com.focusguard.browser.telemetry

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.Uri
import android.os.Process
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class TelemetryState(
    val connectionType: String = "WiFi",
    val pingMs: Long? = 24L,
    val bandwidthSpeed: String = "0 KB/s",
    val linkBandwidth: String = "100 Mbps",
    val hostIp: String? = null,
    val isSecure: Boolean = true,
    val securityProtocol: String = "TLS 1.3",
    val memoryUsageMb: Int = 38,
)

@Singleton
class NetworkTelemetryManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private var lastRxBytes = TrafficStats.getUidRxBytes(Process.myUid())
    private var lastTimestamp = System.currentTimeMillis()

    fun getConnectionType(): String {
        val cm = connectivityManager ?: return "Online"
        val activeNetwork = cm.activeNetwork ?: return "Offline"
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return "Offline"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WiFi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> {
                if (caps.linkDownstreamBandwidthKbps > 40000) "5G/LTE" else "4G"
            }
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "LAN"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "Online"
        }
    }

    fun measureBandwidthSpeed(): String {
        val currentRx = TrafficStats.getUidRxBytes(Process.myUid())
        val now = System.currentTimeMillis()
        val elapsedMs = (now - lastTimestamp).coerceAtLeast(1L)

        val deltaBytes = if (currentRx >= lastRxBytes && lastRxBytes >= 0) {
            currentRx - lastRxBytes
        } else {
            0L
        }

        lastRxBytes = currentRx
        lastTimestamp = now

        val speedBytesPerSec = (deltaBytes * 1000L) / elapsedMs
        return formatSpeed(speedBytesPerSec)
    }

    private fun formatSpeed(bytesPerSec: Long): String = when {
        bytesPerSec >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB/s", bytesPerSec / (1024.0 * 1024.0))
        bytesPerSec >= 1024 -> "${bytesPerSec / 1024} KB/s"
        bytesPerSec > 0 -> "$bytesPerSec B/s"
        else -> "0 KB/s"
    }

    fun getLinkBandwidth(): String {
        val cm = connectivityManager ?: return "100 Mbps"
        val activeNetwork = cm.activeNetwork ?: return "--"
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return "--"
        val kbps = caps.linkDownstreamBandwidthKbps
        return when {
            kbps >= 1000 -> "${kbps / 1000} Mbps"
            kbps > 0 -> "$kbps Kbps"
            else -> "Fast"
        }
    }

    suspend fun measurePing(targetUrl: String?): Long? = withContext(Dispatchers.IO) {
        val host = runCatching {
            if (!targetUrl.isNullOrBlank()) Uri.parse(targetUrl).host else null
        }.getOrNull()?.ifBlank { null } ?: "1.1.1.1"

        runCatching {
            val start = System.currentTimeMillis()
            val socket = Socket()
            val address = InetSocketAddress(host, 443)
            socket.connect(address, 1200)
            val elapsed = System.currentTimeMillis() - start
            socket.close()
            elapsed.coerceAtLeast(1L)
        }.getOrNull() ?: runCatching {
            val start = System.currentTimeMillis()
            InetAddress.getByName(host)
            (System.currentTimeMillis() - start).coerceAtLeast(1L)
        }.getOrNull()
    }

    suspend fun resolveHostIp(targetUrl: String?): String? = withContext(Dispatchers.IO) {
        val host = runCatching {
            if (!targetUrl.isNullOrBlank()) Uri.parse(targetUrl).host else null
        }.getOrNull()?.ifBlank { null } ?: return@withContext null
        runCatching {
            InetAddress.getByName(host).hostAddress
        }.getOrNull()
    }

    fun getMemoryMb(): Int {
        val runtime = Runtime.getRuntime()
        return ((runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)).toInt()
    }
}
