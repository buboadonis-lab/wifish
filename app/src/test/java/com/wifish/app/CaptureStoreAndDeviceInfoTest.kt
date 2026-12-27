package com.wifish.app

import com.wifish.recorder.engine.CaptureEntry
import com.wifish.recorder.engine.CaptureStore
import com.wifish.recorder.engine.DeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CaptureStoreAndDeviceInfoTest {

    private val androidChromeUa =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"

    @Test
    fun nastyPasswordsSurviveRoundTrip() {
        val tmpDir = Files.createTempDirectory("wifish-store-test").toFile()
        val file = File(tmpDir, "captures.txt")
        val store = CaptureStore(file)
        val nasty = "a|b\nc=d&e+f g!é\t\"quote\""
        store.add(nasty, "192.168.43.5", androidChromeUa)
        store.add("second-entry", "192.168.43.6", androidChromeUa)

        // Reload from disk like a fresh app start.
        val reloaded = CaptureStore(file)
        val entries = reloaded.entries.value
        assertEquals(2, entries.size)
        assertEquals("second-entry", entries[0].password)
        assertEquals(nasty, entries[1].password)
        assertEquals("192.168.43.5", entries[1].ipAddress)
        assertTrue(entries[1].deviceInfo.contains("Android"))
    }

    @Test
    fun serializeParseAreInverse() {
        val entries = listOf(
            CaptureEntry(2L, 2000L, "päss|word", "10.0.0.2", "ua-two", "phone · Android · Chrome"),
            CaptureEntry(1L, 1000L, "", "10.0.0.3", "", "Unknown client")
        )
        val parsed = CaptureStore.parse(CaptureStore.serialize(entries))
        assertEquals(entries, parsed)
    }

    @Test
    fun deviceInfoClassifiesUserAgents() {
        assertEquals("phone · Android · Chrome", DeviceInfo.describe(androidChromeUa))

        val iPhoneUa =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
        assertEquals("phone · iOS · Safari", DeviceInfo.describe(iPhoneUa))

        val windowsUa =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
        assertEquals("desktop · Windows · Chrome", DeviceInfo.describe(windowsUa))

        assertEquals("Unknown client", DeviceInfo.describe(""))
        assertEquals("Unknown client", DeviceInfo.describe("   "))
    }
}
