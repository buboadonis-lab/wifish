package com.wifish.recorder.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.wifi.SoftApConfiguration
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.Executor

/** Live state of the hotspot. */
data class HotspotStatus(
    val running: Boolean = false,
    val starting: Boolean = false,
    val ssid: String = "",
    /** True when the network really is OPEN (no Wi-Fi password). False = ROM forced a password network. */
    val isOpenNetwork: Boolean = false,
    /** The Wi-Fi password when the ROM forced a password network; blank for OPEN. */
    val wifiPassword: String = "",
    /** IPv4 address of this phone on the hotspot interface (portal/DNS answer address). */
    val apIpAddress: String = "",
    val errorMessage: String? = null
)

/**
 * Opens an OPEN Wi-Fi hotspot with the chosen SSID.
 *
 * Primary path: `startLocalOnlyHotspot(SoftApConfiguration, …)` with security
 * OPEN, built reflectively (the builder is a system API). Many ROMs accept it.
 * Fallback: the public standard overload, which always creates a WPA2 network
 * with a system-assigned SSID/password — in that case [HotspotStatus] says so
 * plainly (isOpenNetwork=false, wifiPassword filled) and the captive portal
 * still captures passwords entered after joining.
 */
class HotspotManager(private val appContext: Context) {

    companion object {
        private const val TAG = "HotspotManager"
    }

    private val wifiManager: WifiManager =
        appContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    private val _status = MutableStateFlow(HotspotStatus())
    val status: StateFlow<HotspotStatus> = _status.asStateFlow()

    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var customOpenAttempted = false

    fun start(requestedSsid: String) {
        val current = _status.value
        if (current.running || current.starting) return
        _status.update { it.copy(starting = true, errorMessage = null, ssid = requestedSsid) }
        customOpenAttempted = false

        try {
            multicastLock = wifiManager.createMulticastLock("WiFishRecorderMcast")?.apply {
                setReferenceCounted(false)
                try { acquire() } catch (_: Exception) {}
            }
        } catch (_: Exception) {
        }

        val mainExecutor = Executor { runnable ->
            Handler(Looper.getMainLooper()).post(runnable)
        }

        val callback = object : WifiManager.LocalOnlyHotspotCallback() {
            override fun onStarted(res: WifiManager.LocalOnlyHotspotReservation) {
                reservation = res
                val info = readReservationInfo(res, requestedSsid)
                _status.update {
                    it.copy(
                        running = true,
                        starting = false,
                        ssid = info.ssid,
                        isOpenNetwork = info.isOpen,
                        wifiPassword = info.password,
                        apIpAddress = detectLocalIp(),
                        errorMessage = null
                    )
                }
                Log.i(TAG, "Hotspot started: ssid=${info.ssid} open=${info.isOpen}")
            }

            override fun onStopped() {
                reservation = null
                _status.value = HotspotStatus(ssid = requestedSsid)
            }

            override fun onFailed(reason: Int) {
                if (customOpenAttempted) {
                    // ROM refused the custom OPEN config; fall back once to standard.
                    Log.i(TAG, "Custom OPEN config failed ($reason), falling back to standard hotspot")
                    customOpenAttempted = false
                    try {
                        startStandard(this)
                    } catch (e: Exception) {
                        fail(e)
                    }
                } else {
                    fail(RuntimeException(failureMessage(reason)))
                }
            }
        }

        try {
            if (tryStartCustomOpen(requestedSsid, mainExecutor, callback)) {
                customOpenAttempted = true
            } else {
                startStandard(callback)
            }
        } catch (e: Exception) {
            fail(e)
        }
    }

    fun stop() {
        try { reservation?.close() } catch (_: Exception) {}
        reservation = null
        try {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        } catch (_: Exception) {}
        multicastLock = null
        _status.value = HotspotStatus()
    }

    private fun fail(e: Exception) {
        Log.w(TAG, "Hotspot start failed", e)
        _status.update {
            it.copy(
                starting = false,
                running = false,
                errorMessage = e.message ?: "Failed to start hotspot"
            )
        }
    }

    private fun failureMessage(reason: Int): String = when (reason) {
        WifiManager.LocalOnlyHotspotCallback.ERROR_NO_CHANNEL ->
            "No Wi-Fi channel available. Turn off the system hotspot and try again."
        WifiManager.LocalOnlyHotspotCallback.ERROR_INCOMPATIBLE_MODE ->
            "Incompatible mode: turn off system Wi-Fi tethering/hotspot first, then retry."
        WifiManager.LocalOnlyHotspotCallback.ERROR_TETHERING_DISALLOWED ->
            "Hotspot is disallowed by device policy on this phone."
        else ->
            "Android refused to start the hotspot (code $reason). Make sure Nearby Wi-Fi / Location permission is granted."
    }

    private fun startStandard(callback: WifiManager.LocalOnlyHotspotCallback) {
        wifiManager.startLocalOnlyHotspot(callback, Handler(Looper.getMainLooper()))
    }

    /** Reflective custom-config start with an OPEN network. Returns false if unavailable. */
    private fun tryStartCustomOpen(
        ssid: String,
        executor: Executor,
        callback: WifiManager.LocalOnlyHotspotCallback
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        return try {
            val builderClass = Class.forName("android.net.wifi.SoftApConfiguration\$Builder")
            val builder = builderClass.getDeclaredConstructor().newInstance()
            builderClass.getMethod("setSsid", String::class.java).invoke(builder, ssid)
            builderClass.getMethod("setPassphrase", String::class.java, Int::class.javaPrimitiveType!!)
                .invoke(builder, null, SoftApConfiguration.SECURITY_TYPE_OPEN)
            try {
                builderClass.getMethod("setBand", Int::class.javaPrimitiveType!!).invoke(builder, 0)
            } catch (_: Exception) {
            }
            try {
                builderClass.getMethod("setMaxNumberOfClients", Int::class.javaPrimitiveType!!)
                    .invoke(builder, 32)
            } catch (_: Exception) {
            }
            val built = builderClass.getMethod("build").invoke(builder)
            val startMethod = WifiManager::class.java.getMethod(
                "startLocalOnlyHotspot",
                SoftApConfiguration::class.java,
                Executor::class.java,
                WifiManager.LocalOnlyHotspotCallback::class.java
            )
            startMethod.invoke(wifiManager, built, executor, callback)
            true
        } catch (e: Throwable) {
            Log.i(TAG, "Custom OPEN SoftApConfiguration unavailable: ${e.message}")
            false
        }
    }

    private data class ReservationInfo(val ssid: String, val isOpen: Boolean, val password: String)

    private fun readReservationInfo(
        res: WifiManager.LocalOnlyHotspotReservation,
        requestedSsid: String
    ): ReservationInfo {
        var ssid = requestedSsid
        var isOpen = customOpenAttempted
        var password = ""
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val cfg = res.softApConfiguration
                if (cfg != null) {
                    cfg.ssid?.takeIf { it.isNotBlank() }?.let { ssid = it }
                    isOpen = cfg.securityType == SoftApConfiguration.SECURITY_TYPE_OPEN
                    password = if (isOpen) "" else (cfg.passphrase ?: "")
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Could not read SoftApConfiguration: ${e.message}")
            }
        }
        return ReservationInfo(ssid, isOpen, password)
    }

    /**
     * Best-effort IPv4 address of this phone on the hotspot-facing interface.
     * AP-style interface names (ap*, swlan*, softap*, wlan1…) are preferred over
     * wlan0, which is usually the station/uplink interface.
     */
    fun detectLocalIp(): String {
        // 1) DHCP server address from ConnectivityManager link properties.
        // For the hotspot network this is exactly the gateway address clients
        // were handed - the address DNS answers and the portal URL must use.
        // A pure interface scan can pick the uplink (wlan0) address instead,
        // which makes every redirect point into the void ("nothing loads").
        // Locally assigned IPv4 addresses. A DHCP-server address that is NOT
        // in this set belongs to an upstream router (e.g. the wlan0 network
        // this phone itself joined) - binding a socket to it, or answering
        // DNS with it, can never work ("nothing loads" / trap binds fail).
        val localIps = mutableSetOf<String>()
        try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().forEach { ni ->
                if (!ni.isUp || ni.isLoopback) return@forEach
                ni.inetAddresses?.toList()?.filterIsInstance<Inet4Address>()
                    ?.forEach { addr ->
                        if (!addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                            addr.hostAddress?.let { localIps += it }
                        }
                    }
            }
        } catch (_: Exception) {
        }

        try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            var bestRank = Int.MAX_VALUE
            var bestIp = ""
            cm?.allNetworks?.forEach { network ->
                try {
                    val lp = cm.getLinkProperties(network) ?: return@forEach
                    val dhcp = lp.dhcpServerAddress as? Inet4Address ?: return@forEach
                    val ip = dhcp.hostAddress ?: return@forEach
                    if (ip !in localIps) return@forEach
                    val rank = interfaceRank(lp.interfaceName.orEmpty())
                    if (rank < bestRank) {
                        bestRank = rank
                        bestIp = ip
                    }
                } catch (_: Exception) {
                }
            }
            if (bestIp.isNotBlank()) return bestIp
        } catch (_: Exception) {
        }

        // 2) Interface scan fallback.
        val candidates = mutableListOf<Pair<Int, String>>()
        try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().forEach { ni ->
                if (!ni.isUp || ni.isLoopback) return@forEach
                try {
                    ni.inetAddresses?.toList()
                        ?.filterIsInstance<Inet4Address>()
                        ?.filter { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                        ?.forEach { addr ->
                            addr.hostAddress?.let { ip ->
                                candidates += interfaceRank(ni.name) to ip
                            }
                        }
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
        return candidates.minByOrNull { it.first }?.second.orEmpty()
    }

    private fun interfaceRank(name: String): Int {
        val n = name.lowercase()
        return when {
            n.startsWith("ap") -> 0
            n.startsWith("swlan") -> 1
            n.startsWith("softap") -> 2
            n.startsWith("wlan1") -> 3
            n.startsWith("wlan2") -> 4
            n.startsWith("wlan0") -> 8
            else -> 6
        }
    }
}
