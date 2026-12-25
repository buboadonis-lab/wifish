package com.wifish.app

import com.wifish.app.engine.LanAnnouncementListener
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for the LAN announcement (mDNS/SSDP) throttle predicate: the
 * first announcement from each IP must always surface a client, repeats inside
 * the throttle window must not spam duplicate records.
 */
class LanAnnouncementListenerTest {

    @Test
    fun firstAnnouncementAlwaysDueThenThrottled() {
        val last = mutableMapOf<String, Long>()
        assertTrue(LanAnnouncementListener.isAnnounceDue(last, "192.168.43.7", 1_000L))
        last["192.168.43.7"] = 1_000L
        assertFalse(LanAnnouncementListener.isAnnounceDue(last, "192.168.43.7", 2_000L))
        assertFalse(LanAnnouncementListener.isAnnounceDue(last, "192.168.43.7", 4_999L))
        assertTrue(LanAnnouncementListener.isAnnounceDue(last, "192.168.43.7", 5_000L))
    }

    @Test
    fun throttleIsPerIpNotGlobal() {
        val last = mutableMapOf("192.168.43.7" to 1_000L)
        assertTrue(LanAnnouncementListener.isAnnounceDue(last, "192.168.43.9", 1_500L))
        assertFalse(LanAnnouncementListener.isAnnounceDue(last, "192.168.43.7", 1_500L))
    }

    @Test
    fun customIntervalIsHonored() {
        val last = mutableMapOf("10.0.0.2" to 0L)
        assertFalse(LanAnnouncementListener.isAnnounceDue(last, "10.0.0.2", 500L, minIntervalMs = 1_000L))
        assertTrue(LanAnnouncementListener.isAnnounceDue(last, "10.0.0.2", 1_000L, minIntervalMs = 1_000L))
    }
}
