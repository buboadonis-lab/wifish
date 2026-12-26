package com.wifish.app

import com.wifish.app.model.HotspotConfig
import com.wifish.app.model.SecurityMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the canonical Password Recorder (honeypot) configuration: OPEN network +
 * Captive Portal password gate on port 80, plaintext capture always on, and no
 * auto-block (blocking would stop further password entries from being recorded).
 */
class PasswordRecorderConfigTest {

    @Test
    fun honeypotConfigIsOpenPortalRecorderAndValid() {
        val cfg = HotspotConfig.passwordRecorderHoneypot()
        assertEquals(SecurityMode.OPEN, cfg.securityMode)
        assertTrue(cfg.captivePortalEnabled)
        assertTrue(cfg.captivePortalPasswordGate)
        assertEquals(80, cfg.captivePortalPort)
        assertTrue(cfg.captureWrongPasswords)
        assertTrue(cfg.notifyOnNewClient)
        assertTrue(cfg.notifyOnWrongPassword)
        assertEquals(0, cfg.autoBlockThreshold)
        val errors = cfg.validate()
        assertTrue("validation errors: $errors", errors.isEmpty())
    }

    @Test
    fun honeypotPortalPasswordMeetsOpenGateRule() {
        // OPEN + gate requires a portal password of at least 4 characters.
        val cfg = HotspotConfig.passwordRecorderHoneypot()
        assertTrue(cfg.password.length >= 4)
        assertTrue(cfg.ssid.isNotBlank())
    }
}
