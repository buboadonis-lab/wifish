package com.wifish.app

import com.wifish.app.engine.CaptivePortalServer
import com.wifish.app.model.HotspotConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Socket
import java.util.Collections

/**
 * Live-socket test of the Password Recorder capture path: a real HTTP client
 * joining the OPEN honeypot must see the password form, a wrong entry must be
 * captured verbatim (and rejected), and the correct portal password must
 * authorize. This is the exact flow a second phone experiences.
 */
class CaptivePortalServerLiveTest {

    private fun http(port: Int, rawRequest: String): String {
        return Socket("127.0.0.1", port).use { sock ->
            sock.soTimeout = 5000
            sock.getOutputStream().write(rawRequest.toByteArray(Charsets.UTF_8))
            sock.getOutputStream().flush()
            BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8)).readText()
        }
    }

    private fun postAuth(port: Int, encodedPassword: String): String {
        val body = "password=$encodedPassword&client_meta=LiveTest"
        return http(
            port,
            "POST /auth HTTP/1.1\r\n" +
                "Host: 127.0.0.1\r\n" +
                "Content-Type: application/x-www-form-urlencoded\r\n" +
                "Content-Length: ${body.toByteArray(Charsets.UTF_8).size}\r\n" +
                "Connection: close\r\n\r\n$body"
        )
    }

    @Test
    fun portalServesPasswordFormAndRecordsWrongAndCorrectEntries() {
        val cfg = HotspotConfig.passwordRecorderHoneypot()
        val wrongCaptured = Collections.synchronizedList(mutableListOf<String>())
        val authorized = Collections.synchronizedList(mutableListOf<String>())
        val visitedIps = Collections.synchronizedList(mutableListOf<String>())

        val server = CaptivePortalServer(
            configProvider = { cfg },
            arpMacLookup = { "aa:bb:cc:11:22:33" },
            hostnameLookup = { null },
            isClientBlocked = { _, _ -> false },
            onClientVisited = { visitedIps += it.ipAddress },
            onWrongPasswordCaptured = { _, entered, _, _ -> wrongCaptured += entered },
            onClientAuthorized = { _, entered -> authorized += entered },
            onServerEvent = {}
        )
        try {
            val port = server.start("127.0.0.1", 18080, null)
            assertTrue(port > 0)

            // 1) Joining the OPEN network and opening any page shows the password form.
            val home = http(port, "GET / HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n")
            assertTrue(home.contains("200"))
            assertTrue("login form missing:\n$home", home.contains("name=\"password\""))

            // 2) A wrong password is captured verbatim and rejected (401).
            val bad = postAuth(port, "WrongGuess%2026%21")
            assertTrue("expected 401, got:\n$bad", bad.contains("401"))

            // 3) The correct portal password authorizes (200).
            val good = postAuth(port, "WiFish2026%21")
            assertTrue("expected 200, got:\n$good", good.contains("200"))

            assertEquals(listOf("WrongGuess 26!"), wrongCaptured.toList())
            assertEquals(listOf("WiFish2026!"), authorized.toList())
            assertTrue(visitedIps.isNotEmpty())
        } finally {
            server.stop()
        }
    }
}
