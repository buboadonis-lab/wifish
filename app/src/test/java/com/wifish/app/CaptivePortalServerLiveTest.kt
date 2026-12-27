package com.wifish.app

import com.wifish.recorder.engine.CaptivePortalServer
import com.wifish.recorder.model.PortalPageConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Socket
import java.util.Collections

/**
 * Live-socket test of the captive-portal trap:
 * probe redirect -> fake page served -> password submitted -> captured verbatim.
 */
class CaptivePortalServerLiveTest {

    private fun http(port: Int, rawRequest: String): String =
        Socket("127.0.0.1", port).use { sock ->
            sock.soTimeout = 5000
            sock.getOutputStream().write(rawRequest.toByteArray(Charsets.UTF_8))
            sock.getOutputStream().flush()
            BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8)).readText()
        }

    private fun postLogin(port: Int, encodedPassword: String): String {
        val body = "password=$encodedPassword"
        return http(
            port,
            "POST /login HTTP/1.1\r\n" +
                "Host: 127.0.0.1\r\n" +
                "Content-Type: application/x-www-form-urlencoded\r\n" +
                "Content-Length: ${body.toByteArray(Charsets.UTF_8).size}\r\n" +
                "Connection: close\r\n\r\n$body"
        )
    }

    private fun newServer(
        cfg: PortalPageConfig,
        captured: MutableList<String>
    ): CaptivePortalServer = CaptivePortalServer(
        pageConfigProvider = { cfg },
        ssidProvider = { "WiFish-Guest" },
        answerIpProvider = { "127.0.0.1" },
        onPasswordCaptured = { password, _, _ -> captured += password }
    )

    @Test
    fun probeRedirectsThenPageCapturesEveryEntry() {
        val captured = Collections.synchronizedList(mutableListOf<String>())
        val cfg = PortalPageConfig(heading = "Cafe WiFi Sign In")
        val server = newServer(cfg, captured)
        try {
            val port = server.start(18080, enableDns = false)
            assertEquals(18080, port)

            // OS connectivity probe is bounced to the portal (our origin+port).
            val probe = http(
                port,
                "GET /generate_204 HTTP/1.1\r\nHost: connectivitycheck.gstatic.com\r\nConnection: close\r\n\r\n"
            )
            assertTrue(probe, probe.contains("302"))
            assertTrue(probe, probe.contains("Location: http://connectivitycheck.gstatic.com:18080/"))

            // Any other URL serves the fake page with the password form.
            val page = http(port, "GET /anything HTTP/1.1\r\nHost: example.com\r\nConnection: close\r\n\r\n")
            assertTrue(page, page.contains("200"))
            assertTrue(page, page.contains("Cafe WiFi Sign In"))
            assertTrue(page, page.contains("name=\"password\""))

            // Submitting a password captures it verbatim and shows success (accept-all mode).
            val resp = postLogin(port, "guess123%21")
            assertTrue(resp, resp.contains("You&#39;re connected"))
            assertEquals(listOf("guess123!"), captured.toList())
        } finally {
            server.stop()
        }
    }

    @Test
    fun optionalAccessPasswordStillRecordsWrongEntries() {
        val captured = Collections.synchronizedList(mutableListOf<String>())
        val cfg = PortalPageConfig(accessPassword = "open-sesame")
        val server = newServer(cfg, captured)
        try {
            val port = server.start(18081, enableDns = false)

            val wrong = postLogin(port, "not-it")
            assertTrue(wrong, wrong.contains("Incorrect password"))

            val right = postLogin(port, "open-sesame")
            assertTrue(right, right.contains("You&#39;re connected"))

            // BOTH entries recorded, in submission order.
            assertEquals(listOf("not-it", "open-sesame"), captured.toList())
        } finally {
            server.stop()
        }
    }
}
