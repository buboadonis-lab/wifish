package com.wifish.app

import com.wifish.recorder.engine.RootRedirector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-function tests for the root redirect helper: subnet derivation must
 * reject malformed input (the value ends up in a root shell command), and
 * the generated scripts must contain exactly the intended scoped rules.
 */
class RootRedirectorTest {

    @Test
    fun subnetCidrDerivation() {
        assertEquals("192.168.43.0/24", RootRedirector.subnetCidr("192.168.43.1"))
        assertEquals("10.0.0.0/24", RootRedirector.subnetCidr("10.0.0.254"))
    }

    @Test
    fun subnetCidrRejectsMalformedInput() {
        assertNull(RootRedirector.subnetCidr(""))
        assertNull(RootRedirector.subnetCidr("999.1.1.1"))
        assertNull(RootRedirector.subnetCidr("192.168.1"))
        assertNull(RootRedirector.subnetCidr("192.168.43.1; reboot"))
        assertNull(RootRedirector.subnetCidr("abc.def.ghi.jkl"))
    }

    @Test
    fun installScriptContainsScopedRedirectRules() {
        val script = RootRedirector.installScript("192.168.43.0/24", includeDns = true, includeHttp = true)
        assertTrue(script, script.contains("-s 192.168.43.0/24 -p udp --dport 53"))
        assertTrue(script, script.contains("--to-port 8053"))
        assertTrue(script, script.contains("-s 192.168.43.0/24 -p tcp --dport 80"))
        assertTrue(script, script.contains("--to-port 8080"))
        assertTrue(script, script.contains("-A PREROUTING"))
    }

    @Test
    fun installScriptCanSkipHttpWhenPort80AlreadyBound() {
        val script = RootRedirector.installScript("192.168.43.0/24", includeDns = true, includeHttp = false)
        assertTrue(script, script.contains("--dport 53"))
        assertFalse(script, script.contains("--dport 80"))
    }

    @Test
    fun removeScriptOnlyDeletes() {
        val script = RootRedirector.removeScript("192.168.43.0/24")
        assertTrue(script, script.contains("-D PREROUTING"))
        assertFalse(script, script.contains("-A PREROUTING"))
    }

    @Test
    fun suBinaryPickPrefersExistingPathAndFallsBackToSu() {
        assertEquals(
            "/sbin/su",
            RootRedirector.pickSuBinary(listOf("/nope/su", "/sbin/su")) { it == "/sbin/su" }
        )
        assertEquals(
            "su",
            RootRedirector.pickSuBinary(listOf("/nope/su")) { false }
        )
    }

    @Test
    fun invalidCidrRejected() {
        assertFalse(RootRedirector.isValidCidr("192.168.43.0/24; rm -rf /"))
        assertFalse(RootRedirector.isValidCidr("192.168.43.1/24"))
        assertTrue(RootRedirector.isValidCidr("192.168.43.0/24"))
    }
}
