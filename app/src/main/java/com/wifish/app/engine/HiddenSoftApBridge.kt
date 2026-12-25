package com.wifish.app.engine

import android.net.wifi.SoftApConfiguration
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.wifish.app.model.HotspotConfig
import com.wifish.app.model.SecurityMode
import com.wifish.app.model.WifiBand
import java.util.concurrent.Executor

/**
 * Safely attempts to configure custom SSID, password, band, hidden SSID, and max clients
 * via Android's SoftApConfiguration.Builder on devices where hidden/system APIs are accessible
 * (e.g., rooted/Shizuku/unrestricted ROMs), while always providing a 100% public API fallback
 * using WifiManager.startLocalOnlyHotspot().
 */
object HiddenSoftApBridge {

    private const val TAG = "HiddenSoftApBridge"

    // AOSP SoftApConfiguration band constants (hidden @SystemApi in SDK 35)
    private const val AOSP_BAND_2GHZ = 0
    private const val AOSP_BAND_5GHZ = 1
    private const val AOSP_BAND_6GHZ = 2

    data class ActiveReservationInfo(
        val ssid: String,
        val passphrase: String,
        val securityLabel: String,
        val isCustomConfigApplied: Boolean
    )

    fun readReservationInfo(
        reservation: WifiManager.LocalOnlyHotspotReservation,
        requestedConfig: HotspotConfig,
        customApplied: Boolean
    ): ActiveReservationInfo {
        var actualSsid = requestedConfig.ssid
        var actualPassword = requestedConfig.password
        var actualSecurity = requestedConfig.securityMode.label

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val softAp: SoftApConfiguration? = reservation.softApConfiguration
                if (softAp != null) {
                    val retrievedSsid = softAp.ssid
                    val retrievedPass = softAp.passphrase
                    if (!retrievedSsid.isNullOrBlank()) actualSsid = retrievedSsid
                    if (!retrievedPass.isNullOrBlank()) actualPassword = retrievedPass
                    actualSecurity = when (softAp.securityType) {
                        SoftApConfiguration.SECURITY_TYPE_OPEN -> "Open (No 802.11 Auth)"
                        SoftApConfiguration.SECURITY_TYPE_WPA2_PSK -> "WPA2-Personal (PSK)"
                        SoftApConfiguration.SECURITY_TYPE_WPA3_SAE -> "WPA3-Personal (SAE)"
                        SoftApConfiguration.SECURITY_TYPE_WPA3_SAE_TRANSITION -> "WPA2 / WPA3 Mixed"
                        SoftApConfiguration.SECURITY_TYPE_WPA3_OWE -> "Enhanced Open (OWE)"
                        SoftApConfiguration.SECURITY_TYPE_WPA3_OWE_TRANSITION -> "Enhanced Open (OWE)"
                        else -> requestedConfig.securityMode.label
                    }
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Could not read SoftApConfiguration: ${e.message}")
            }
        } else {
            try {
                @Suppress("DEPRECATION")
                val wifiCfg = reservation.wifiConfiguration
                if (wifiCfg != null) {
                    val ssidClean = wifiCfg.SSID?.trim('"')
                    if (!ssidClean.isNullOrBlank()) actualSsid = ssidClean
                    val psk = wifiCfg.preSharedKey?.trim('"')
                    if (!psk.isNullOrBlank()) actualPassword = psk
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not read WifiConfiguration: ${e.message}")
            }
        }

        return ActiveReservationInfo(
            ssid = actualSsid,
            passphrase = actualPassword,
            securityLabel = actualSecurity,
            isCustomConfigApplied = customApplied
        )
    }

    /**
     * Attempts to start LocalOnlyHotspot with full custom SSID/passphrase/band/hidden SSID.
     * Returns true if the hidden configured overload succeeded without throwing, false to fall back.
     */
    fun tryStartCustomLocalOnlyHotspot(
        wifiManager: WifiManager,
        config: HotspotConfig,
        executor: Executor,
        callback: WifiManager.LocalOnlyHotspotCallback
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        return try {
            val builderClass = Class.forName("android.net.wifi.SoftApConfiguration\$Builder")
            val builder = builderClass.getDeclaredConstructor().newInstance()

            // Set SSID
            tryInvoke(builderClass, builder, "setSsid", arrayOf(String::class.java), arrayOf(config.ssid))
            // Set passphrase & security type
            val secInt = mapSecurityType(config.securityMode)
            if (config.securityMode.requiresPassword && config.password.length >= 8) {
                tryInvoke(
                    builderClass,
                    builder,
                    "setPassphrase",
                    arrayOf(String::class.java, Int::class.javaPrimitiveType!!),
                    arrayOf(config.password, secInt)
                )
            } else if (!config.securityMode.requiresPassword && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                tryInvoke(
                    builderClass,
                    builder,
                    "setPassphrase",
                    arrayOf(String::class.java, Int::class.javaPrimitiveType!!),
                    arrayOf(null, SoftApConfiguration.SECURITY_TYPE_OPEN)
                )
            }
            // Set band
            val bandInt = mapBand(config.band)
            tryInvoke(builderClass, builder, "setBand", arrayOf(Int::class.javaPrimitiveType!!), arrayOf(bandInt))
            // Set hidden SSID
            tryInvoke(builderClass, builder, "setHiddenSsid", arrayOf(Boolean::class.javaPrimitiveType!!), arrayOf(config.hiddenSsid))
            // Set max clients
            tryInvoke(builderClass, builder, "setMaxNumberOfClients", arrayOf(Int::class.javaPrimitiveType!!), arrayOf(config.maxClients))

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
            Log.i(TAG, "Custom SoftApConfiguration unavailable on this ROM, using standard API fallback: ${e.message}")
            false
        }
    }

    fun startStandardLocalOnlyHotspot(
        wifiManager: WifiManager,
        callback: WifiManager.LocalOnlyHotspotCallback
    ) {
        val handler = Handler(Looper.getMainLooper())
        wifiManager.startLocalOnlyHotspot(callback, handler)
    }

    private fun tryInvoke(
        clazz: Class<*>,
        target: Any,
        methodName: String,
        paramTypes: Array<Class<*>>,
        args: Array<Any?>
    ) {
        try {
            val m = clazz.getMethod(methodName, *paramTypes)
            m.invoke(target, *args)
        } catch (_: Throwable) {
            // Ignore individual unsupported setters
        }
    }

    private fun mapSecurityType(mode: SecurityMode): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            when (mode) {
                SecurityMode.OPEN -> SoftApConfiguration.SECURITY_TYPE_OPEN
                SecurityMode.WPA2_PSK, SecurityMode.WPA_WPA2_PSK -> SoftApConfiguration.SECURITY_TYPE_WPA2_PSK
                SecurityMode.WPA3_SAE -> SoftApConfiguration.SECURITY_TYPE_WPA3_SAE
                SecurityMode.WPA2_WPA3_MIXED -> SoftApConfiguration.SECURITY_TYPE_WPA3_SAE_TRANSITION
                SecurityMode.OWE -> SoftApConfiguration.SECURITY_TYPE_WPA3_OWE
            }
        } else {
            1
        }
    }

    private fun mapBand(band: WifiBand): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            when (band) {
                WifiBand.BAND_2GHZ -> AOSP_BAND_2GHZ
                WifiBand.BAND_5GHZ -> AOSP_BAND_5GHZ
                WifiBand.BAND_6GHZ -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) AOSP_BAND_6GHZ else AOSP_BAND_5GHZ
                WifiBand.BAND_DUAL -> AOSP_BAND_2GHZ or AOSP_BAND_5GHZ
                WifiBand.BAND_AUTO -> AOSP_BAND_2GHZ
            }
        } else {
            0
        }
    }
}
