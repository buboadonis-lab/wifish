package com.wifish.app.engine

import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.Executor

interface SoftApClientListener {
    /** Full list of currently-associated station MACs (normalized, uppercase). */
    fun onConnectedStations(macAddresses: List<String>)

    /** Stations reported as disconnected (best effort; ROM-dependent). */
    fun onDisconnectedStations(macAddresses: List<String>)

    /** A station was blocked from connecting (max clients / not authorized). */
    fun onBlockedClientConnecting(macAddress: String, reasonCode: Int)
}

/**
 * Best-effort registration of Android's SoftApCallback, which is the only
 * platform mechanism that reports Soft AP associations (i.e. devices that
 * presented the CORRECT Wi-Fi password and completed association) in near
 * real time, including blocked-client attempts.
 *
 * `WifiManager.registerSoftApCallback` /
 * `registerLocalOnlyHotspotSoftApCallback` and `WifiManager.SoftApCallback`
 * are @SystemApi on most API levels, so everything here is done via
 * reflection against method/method-shape discovery at runtime:
 * - If `SoftApCallback` is an interface on this ROM (newer mainline builds),
 *   a dynamic [Proxy] implements it.
 * - If it is an abstract class, a proxy cannot implement it and registration
 *   reports unavailable (the caller then relies on ARP/DHCP/logcat paths).
 * - Registration requires system permissions on many ROMs and commonly
 *   throws SecurityException for third-party apps; that outcome is captured
 *   in [registrationDetail] and surfaced in Diagnostics instead of failing
 *   silently.
 *
 * Note: this callback can never report a WRONG WPA password — a client with
 * a wrong password fails the 4-way handshake before association, so no
 * WifiClient object ever exists for it. Wrong-password MAC/reason detail on
 * non-root stock Android is only present in system logs (root/Shizuku), or
 * in hostapd logs in root mode.
 */
class SoftApClientMonitor(
    private val wifiManager: WifiManager,
    private val listener: SoftApClientListener
) {
    companion object {
        private const val TAG = "SoftApClientMonitor"
    }

    @Volatile
    var isRegistered: Boolean = false
        private set

    @Volatile
    var registrationDetail: String = "Not attempted"
        private set

    private var callbackProxy: Any? = null
    private var registeredViaLocalOnly: Boolean = false

    fun registerLocalOnly(): Boolean {
        return registerInternal(
            methodNames = listOf("registerLocalOnlyHotspotSoftApCallback", "registerSoftApCallback"),
            preferLocalOnly = true
        )
    }

    fun registerTethered(): Boolean {
        return registerInternal(
            methodNames = listOf("registerSoftApCallback", "registerLocalOnlyHotspotSoftApCallback"),
            preferLocalOnly = false
        )
    }

    fun unregister() {
        val proxy = callbackProxy ?: return
        val names = if (registeredViaLocalOnly) {
            listOf("unregisterLocalOnlyHotspotSoftApCallback", "unregisterSoftApCallback")
        } else {
            listOf("unregisterSoftApCallback", "unregisterLocalOnlyHotspotSoftApCallback")
        }
        for (name in names) {
            for (method in findMethodsNamed(name)) {
                if (method.parameterTypes.size == 1 && method.parameterTypes[0].isInstance(proxy)) {
                    try {
                        method.invoke(wifiManager, proxy)
                    } catch (_: Throwable) {
                        // Best effort only.
                    }
                }
            }
        }
        callbackProxy = null
        isRegistered = false
        registrationDetail = "Unregistered"
    }

    private fun registerInternal(methodNames: List<String>, preferLocalOnly: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            registrationDetail = "SoftApCallback requires API 30+ (this device is API ${Build.VERSION.SDK_INT})"
            return false
        }
        if (isRegistered) return true

        val callbackClass = try {
            Class.forName("android.net.wifi.WifiManager\$SoftApCallback")
        } catch (e: Throwable) {
            registrationDetail = "SoftApCallback class not present on this ROM (${e.javaClass.simpleName})"
            Log.w(TAG, registrationDetail)
            return false
        }

        if (!callbackClass.isInterface) {
            registrationDetail = "SoftApCallback is an abstract class on API ${Build.VERSION.SDK_INT}; " +
                "dynamic callback unavailable — relying on ARP sweep, DHCP leases and logcat monitoring"
            Log.i(TAG, registrationDetail)
            return false
        }

        val handler = InvocationHandler { proxy, method, args ->
            dispatchCallback(proxy, method, args)
        }
        val proxyInstance = Proxy.newProxyInstance(
            callbackClass.classLoader,
            arrayOf(callbackClass),
            handler
        )
        callbackProxy = proxyInstance

        val mainExecutor = Executor { runnable ->
            Handler(Looper.getMainLooper()).post(runnable)
        }
        val mainHandler = Handler(Looper.getMainLooper())
        val failures = mutableListOf<String>()

        for (name in methodNames) {
            for (method in findMethodsNamed(name)) {
                val params = method.parameterTypes
                val shapes: List<Array<Any?>> = when (params.size) {
                    2 -> listOf(
                        // (Executor, Callback)
                        arrayOf(mainExecutor, proxyInstance),
                        // (Callback, Handler)
                        arrayOf(proxyInstance, mainHandler),
                        // (Callback, Executor)
                        arrayOf(proxyInstance, mainExecutor)
                    )
                    1 -> listOf(arrayOf(proxyInstance))
                    else -> emptyList()
                }
                if (shapes.isEmpty()) continue
                // Only try shapes whose parameter types actually match.
                val viableShape = shapes.firstOrNull { shape ->
                    shape.indices.all { idx ->
                        val paramType = params[idx]
                        val arg = shape[idx]
                        arg == null || paramType.isInstance(arg) || isPrimitiveWrapperMatch(paramType, arg)
                    }
                } ?: continue

                try {
                    method.isAccessible = true
                    method.invoke(wifiManager, *viableShape)
                    isRegistered = true
                    registeredViaLocalOnly = name.contains("LocalOnly", ignoreCase = true) && preferLocalOnly
                    registrationDetail = "Registered via $name on API ${Build.VERSION.SDK_INT}"
                    Log.i(TAG, registrationDetail)
                    return true
                } catch (e: InvocationTargetException) {
                    val cause = e.targetException ?: e
                    failures += "$name: ${cause.javaClass.simpleName}: ${cause.message}"
                } catch (e: Throwable) {
                    failures += "$name: ${e.javaClass.simpleName}: ${e.message}"
                }
            }
        }

        isRegistered = false
        callbackProxy = null
        registrationDetail = "SoftApCallback registration denied by system — " +
            (failures.firstOrNull() ?: "no compatible register method found") +
            ". Connected-client detection will rely on ARP sweep, DHCP leases and logcat."
        Log.w(TAG, registrationDetail)
        return false
    }

    private fun isPrimitiveWrapperMatch(paramType: Class<*>, arg: Any?): Boolean {
        if (arg == null) return !paramType.isPrimitive
        return when (paramType) {
            java.lang.Boolean.TYPE -> arg is Boolean
            java.lang.Integer.TYPE -> arg is Int
            java.lang.Long.TYPE -> arg is Long
            else -> paramType.isInstance(arg)
        }
    }

    private fun dispatchCallback(proxy: Any, method: Method, args: Array<out Any?>?): Any? {
        val arguments = args ?: emptyArray()
        when (method.name) {
            "onConnectedClientsChanged" -> {
                val listArg = arguments.firstOrNull { it is List<*> } as? List<*> ?: emptyList<Any>()
                val macs = listArg.mapNotNull { extractMac(it) }
                listener.onConnectedStations(macs)
            }
            "onClientsDisconnected" -> {
                val listArg = arguments.firstOrNull { it is List<*> } as? List<*> ?: emptyList<Any>()
                val macs = listArg.mapNotNull { extractMac(it) }
                if (macs.isNotEmpty()) listener.onDisconnectedStations(macs)
            }
            "onBlockedClientConnecting" -> {
                val clientArg = arguments.firstOrNull()
                val reasonArg = arguments.getOrNull(1) as? Int ?: 0
                val mac = extractMac(clientArg)
                if (!mac.isNullOrBlank()) {
                    listener.onBlockedClientConnecting(mac, reasonArg)
                }
            }
            "equals" -> return proxy === arguments.getOrNull(0)
            "hashCode" -> return System.identityHashCode(proxy)
            "toString" -> return "WiFishSoftApCallbackProxy"
            else -> {
                // onStateChanged / onInfoChanged / onCapabilityChanged / onNumClientsChanged: ignored.
            }
        }
        return defaultReturnValue(method.returnType)
    }

    private fun defaultReturnValue(type: Class<*>): Any? {
        return when (type) {
            java.lang.Boolean.TYPE -> false
            java.lang.Integer.TYPE -> 0
            java.lang.Long.TYPE -> 0L
            java.lang.Float.TYPE -> 0f
            java.lang.Double.TYPE -> 0.0
            else -> null
        }
    }

    private fun extractMac(clientObj: Any?): String? {
        if (clientObj == null) return null
        // WifiClient.getMacAddress() -> android.net.MacAddress (toString = "aa:bb:..")
        try {
            val getter = clientObj.javaClass.methods.firstOrNull { it.name == "getMacAddress" }
            val macObj = getter?.invoke(clientObj)
            val text = macObj?.toString().orEmpty()
            if (text.isNotBlank()) {
                val normalized = IpNetworkUtils.normalizeMac(text)
                if (IpNetworkUtils.isValidMac(normalized) && !IpNetworkUtils.isBroadcastOrZeroMac(normalized)) {
                    return normalized
                }
            }
        } catch (_: Throwable) {
            // Fall through to string parsing.
        }
        // Fallback: WifiClient toString embeds the MAC in most ROMs.
        val match = Regex("([0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2}){5})").find(clientObj.toString())
        if (match != null) {
            val normalized = IpNetworkUtils.normalizeMac(match.groupValues[1])
            if (IpNetworkUtils.isValidMac(normalized) && !IpNetworkUtils.isBroadcastOrZeroMac(normalized)) {
                return normalized
            }
        }
        return null
    }

    private fun findMethodsNamed(name: String): List<Method> {
        val results = mutableListOf<Method>()
        var clazz: Class<*>? = wifiManager.javaClass
        while (clazz != null) {
            results += clazz.declaredMethods.filter { it.name == name }
            results += clazz.methods.filter { it.name == name }
            clazz = clazz.superclass
        }
        return results.distinctBy { it.toGenericString() }
    }
}
