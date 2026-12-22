package com.wap.apnlock.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.SystemClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.URL

/** 强制走移动数据访问检测地址，即使开着 Wi-Fi */
object NetTest {
    suspend fun run(c: Context): String = withContext(Dispatchers.IO) {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        val found = CompletableDeferred<Network>()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { found.complete(network) }
        }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        val result = runCatching {
            cm.requestNetwork(request, callback)
            try {
                val network = withTimeoutOrNull(10_000) { found.await() } ?: return@runCatching "移动数据未连接"
                for (url in listOf("https://connect.rom.miui.com/generate_204", "http://connect.rom.miui.com/generate_204")) {
                    val start = SystemClock.elapsedRealtime()
                    val code = runCatching {
                        val conn = network.openConnection(URL(url)) as HttpURLConnection
                        conn.connectTimeout = 6000
                        conn.readTimeout = 6000
                        conn.instanceFollowRedirects = false
                        try { conn.responseCode } finally { conn.disconnect() }
                    }.getOrNull()
                    if (code == 204) return@runCatching "移动网络可用，延迟 ${SystemClock.elapsedRealtime() - start} ms"
                }
                "已连接移动数据，但访问不了外网"
            } finally {
                cm.unregisterNetworkCallback(callback)
            }
        }.getOrElse { "测试失败：${it.message}" }
        DiagLog.add("网络测试：$result")
        result
    }
}
