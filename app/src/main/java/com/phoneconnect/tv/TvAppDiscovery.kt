package com.phoneconnect.tv

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateListOf

/** Finds TVs running Phone Connect (direct link) on the local network via mDNS. */
object TvAppDiscovery {
    const val SERVICE_TYPE = "_pctv._tcp."

    data class AppTv(val name: String, val host: String, val port: Int)

    val devices = mutableStateListOf<AppTv>()

    private var nsd: NsdManager? = null
    private var listener: NsdManager.DiscoveryListener? = null
    private val main = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    fun start(ctx: Context) {
        if (listener != null) return
        val m = ctx.applicationContext.getSystemService(NsdManager::class.java) ?: return
        nsd = m
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { main.post { listener = null } }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) { main.post { queue.addLast(info); next() } }
            override fun onServiceLost(info: NsdServiceInfo) {
                main.post { devices.removeAll { it.name == info.serviceName } }
            }
        }
        listener = l
        try {
            m.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l)
        } catch (e: Exception) {
            listener = null
        }
    }

    fun stop() {
        val l = listener ?: return
        try { nsd?.stopServiceDiscovery(l) } catch (_: Exception) { }
        listener = null
        queue.clear()
        resolving = false
    }

    fun restart(ctx: Context) {
        stop(); devices.clear(); start(ctx)
    }

    private fun next() {
        if (resolving) return
        val info = queue.removeFirstOrNull() ?: return
        val m = nsd ?: return
        resolving = true
        try {
            @Suppress("DEPRECATION")
            m.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    main.post { resolving = false; next() }
                }
                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    @Suppress("DEPRECATION")
                    val host = serviceInfo.host?.hostAddress
                    main.post {
                        resolving = false
                        if (host != null) {
                            devices.removeAll { it.name == serviceInfo.serviceName }
                            devices.add(AppTv(serviceInfo.serviceName, host, serviceInfo.port))
                        }
                        next()
                    }
                }
            })
        } catch (e: Exception) {
            resolving = false
        }
    }
}
