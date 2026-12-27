package com.wifish.app

import com.wifish.recorder.engine.CaptivePortalServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * Unit tests for the DNS redirector response builder: A queries must be
 * answered with the hotspot IP; AAAA (and other) queries must get a clean
 * NOERROR/NODATA so dual-stack clients fall back to A instead of choking
 * on a wrong-type record (a real "nothing loads" cause).
 */
class DnsRedirectorTest {

    private fun buildQuery(host: String, qtype: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(
            byteArrayOf(
                0x12, 0x34, 0x01, 0x00, 0x00, 0x01,
                0x00, 0x00, 0x00, 0x00, 0x00, 0x00
            )
        )
        for (label in host.split(".")) {
            val bytes = label.toByteArray(Charsets.US_ASCII)
            out.write(bytes.size)
            out.write(bytes)
        }
        out.write(0)
        out.write(byteArrayOf((qtype shr 8).toByte(), (qtype and 0xFF).toByte(), 0x00, 0x01))
        return out.toByteArray()
    }

    @Test
    fun aQueryIsAnsweredWithHotspotIp() {
        val ip = byteArrayOf(192.toByte(), 168.toByte(), 43, 1)
        val query = buildQuery("connectivitycheck.gstatic.com", 1)
        val resp = CaptivePortalServer.buildDnsResponse(query, query.size, ip)
        assertNotNull(resp)
        resp!!
        assertEquals(0, resp[6].toInt())
        assertEquals(1, resp[7].toInt()) // ancount = 1
        assertTrue(resp.takeLast(4) == ip.toList())
    }

    @Test
    fun aaaaQueryGetsNodataInsteadOfWrongTypeAnswer() {
        val ip = byteArrayOf(192.toByte(), 168.toByte(), 43, 1)
        val query = buildQuery("connectivitycheck.android.com", 28)
        val resp = CaptivePortalServer.buildDnsResponse(query, query.size, ip)
        assertNotNull(resp)
        resp!!
        assertEquals(0, resp[6].toInt())
        assertEquals(0, resp[7].toInt()) // ancount = 0 (NODATA)
    }
}
