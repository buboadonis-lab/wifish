package com.wifish.app

import com.wifish.app.engine.CaptivePortalServer
import com.wifish.app.engine.QrCodeGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptivePortalAndQrTest {

    @Test
    fun parsesHttpRequestsAndFormBody() {
        val raw = "POST /auth HTTP/1.1\r\n" +
            "Host: 192.168.50.1:8080\r\n" +
            "User-Agent: Mozilla/5.0\r\n" +
            "Content-Type: application/x-www-form-urlencoded\r\n" +
            "Content-Length: 33\r\n\r\n" +
            "password=wrong+pass%21123&client_meta=ok"

        val parsed = CaptivePortalServer.parseHttpRequest(raw)
        assertTrue(parsed != null)
        assertEquals("POST", parsed!!.method)
        assertEquals("/auth", parsed.path)
        val form = CaptivePortalServer.parseFormUrlEncoded(parsed.body)
        assertEquals("wrong pass!123", form["password"])
        assertEquals("ok", form["client_meta"])
    }

    @Test
    fun detectsCaptiveProbesAndConstantTimeEquals() {
        assertTrue(CaptivePortalServer.isCaptiveProbePath("/generate_204"))
        assertTrue(CaptivePortalServer.isCaptiveProbePath("/hotspot-detect.html"))
        assertTrue(CaptivePortalServer.isCaptiveProbePath("/ncsi.txt"))
        assertFalse(CaptivePortalServer.isCaptiveProbePath("/auth"))

        assertTrue(CaptivePortalServer.constantTimeEquals("WiFish2026!", "WiFish2026!"))
        assertFalse(CaptivePortalServer.constantTimeEquals("WiFish2026!", "wrongpass"))
    }

    @Test
    fun generatesValidQrMatrixForWifiCredentials() {
        val payload = QrCodeGenerator.buildWifiQrPayload(
            ssid = "WiFish-Hotspot",
            password = "WiFish2026!",
            securityLabel = "WPA2-Personal (PSK)",
            hiddenSsid = false
        )
        assertEquals("WIFI:T:WPA;S:WiFish-Hotspot;P:WiFish2026!;H:false;;", payload)

        val matrix = QrCodeGenerator.generate(payload)
        assertTrue(matrix.size >= 21)
        assertEquals(0, (matrix.size - 17) % 4)
        // Finder pattern top-left corner must be dark
        assertTrue(matrix.get(0, 0))
        assertTrue(matrix.get(6, 6))
        assertFalse(matrix.get(7, 7))
    }
}
