package com.wifish.recorder.engine

import java.util.Locale

/**
 * Tiny User-Agent -> "device · OS · browser" summarizer for capture records.
 * Pure string logic, unit-tested on the JVM.
 */
object DeviceInfo {

    fun describe(userAgent: String): String {
        val ua = userAgent.lowercase(Locale.US)
        if (ua.isBlank()) return "Unknown client"

        val os = when {
            ua.contains("android") -> "Android"
            ua.contains("iphone") || ua.contains("ipad") || ua.contains("ipod") -> "iOS"
            ua.contains("windows") -> "Windows"
            ua.contains("mac os x") || ua.contains("macintosh") -> "macOS"
            ua.contains("linux") -> "Linux"
            else -> "Unknown OS"
        }

        val form = when {
            ua.contains("ipad") || ua.contains("tablet") -> "tablet"
            ua.contains("mobile") || ua.contains("android") && ua.contains("mobile") -> "phone"
            ua.contains("iphone") || ua.contains("ipod") -> "phone"
            os == "Android" -> "mobile"
            else -> "desktop"
        }

        val browser = when {
            ua.contains("edg/") || ua.contains("edge/") -> "Edge"
            ua.contains("opr/") || ua.contains("opera") -> "Opera"
            ua.contains("firefox") -> "Firefox"
            ua.contains("crios") || ua.contains("chrome") || ua.contains("chromium") -> "Chrome"
            ua.contains("safari") -> "Safari"
            else -> "Browser"
        }

        return listOf(form, os, browser).joinToString(" · ")
    }
}
