package com.wifish.app.engine

import android.util.Log
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Listens for LAN announcement traffic that associated clients emit on the AP
 * subnet: mDNS (UDP 5353 → 224.0.0.251) and SSDP (UDP 1900 → 239.255.255.250).
 *
 * Source IPs prove a device is present on the hotspot even when
 * `SoftApCallback` registration is denied by the system and `/proc/net/arp` /
 * `ip neigh` are restricted in the app sandbox. Callbacks are throttled per IP.
 *
 * Honest limit: a client that entered a WRONG WPA password never associates and
 * emits no IP traffic — those attempts are only visible via privileged
 * logcat/hostapd logs (root or Shizuku), which WiFish streams separately.
 */
class LanAnnouncementListener {

    companion object {
        private const val TAG = "LanAnnouncementListener"
        const val MIN_INTERVAL_MS = 4_000L

        /** Pure throttle predicate (unit-testable without sockets). */
        fun isAnnounceDue(
            lastByIp: Map<String, Long>,
            ip: String,
            nowMs: Long,
            minIntervalMs: Long = MIN_INTERVAL_MS
        ): Boolean {
            val last = lastByIp[ip] ?: return true
            return nowMs - last >= minIntervalMs
        }
    }

    @Volatile
    var isListening: Boolean = false
        private set

    private val running = AtomicBoolean(false)
    private val sockets = mutableListOf<MulticastSocket>()
    private val threads = mutableListOf<Thread>()
    private val lastAnnounceByIp = ConcurrentHashMap<String, Long>()

    @Synchronized
    fun start(apInterfaceName: String, onAnnouncement: (srcIp: String, kind: String) -> Unit) {
        stopLocked()
        running.set(true)
        startSocket(5353, "224.0.0.251", "mDNS", apInterfaceName, onAnnouncement)
        startSocket(1900, "239.255.255.250", "SSDP", apInterfaceName, onAnnouncement)
    }

    @Synchronized
    fun stop() {
        stopLocked()
    }

    private fun stopLocked() {
        isListening = false
        running.set(false)
        sockets.forEach { try { it.close() } catch (_: Exception) {} }
        sockets.clear()
        threads.forEach { try { it.interrupt() } catch (_: Exception) {} }
        threads.clear()
        lastAnnounceByIp.clear()
    }

    private fun startSocket(
        port: Int,
        groupIp: String,
        kind: String,
        apInterfaceName: String,
        onAnnouncement: (String, String) -> Unit
    ) {
        try {
            // MulticastSocket(null) creates an UNBOUND socket so reuseAddress can
            // be set before bind(); the no-arg constructor pre-binds an ephemeral
            // port and a later bind() would fail with "already bound".
            val socket = MulticastSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(port))
            }
            val group = InetAddress.getByName(groupIp)
            val ifaces = candidateInterfaces(apInterfaceName)
            if (ifaces.isEmpty()) {
                try {
                    socket.joinGroup(InetSocketAddress(group, port))
                } catch (_: Exception) {
                }
            } else {
                ifaces.forEach { ni ->
                    try {
                        socket.joinGroup(InetSocketAddress(group, port), ni)
                    } catch (_: Exception) {
                    }
                }
            }
            sockets += socket
            val thread = Thread({
                val buf = ByteArray(2048)
                while (running.get()) {
                    try {
                        val packet = DatagramPacket(buf, buf.size)
                        socket.receive(packet)
                        val srcIp = packet.address?.hostAddress ?: continue
                        val now = System.currentTimeMillis()
                        if (isAnnounceDue(lastAnnounceByIp, srcIp, now)) {
                            lastAnnounceByIp[srcIp] = now
                            onAnnouncement(srcIp, kind)
                        }
                    } catch (_: SocketException) {
                        if (!running.get()) break
                    } catch (_: Exception) {
                        if (!running.get()) break
                    }
                }
            }, "wifish-lan-$kind")
            thread.isDaemon = true
            thread.start()
            threads += thread
            isListening = true
            Log.i(TAG, "$kind listener active on UDP $port")
        } catch (e: Exception) {
            Log.w(TAG, "$kind listener unavailable on UDP $port: ${e.message}")
        }
    }

    private fun candidateInterfaces(apInterfaceName: String): List<NetworkInterface> {
        val result = mutableListOf<NetworkInterface>()
        try {
            apInterfaceName.takeIf { it.isNotBlank() }?.let { name ->
                try {
                    NetworkInterface.getByName(name)?.let { result += it }
                } catch (_: Exception) {
                }
            }
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().forEach { ni ->
                val already = result.any { it.name == ni.name }
                if (!already && ni.isUp && !ni.isLoopback && ni.supportsMulticast()) {
                    result += ni
                }
            }
        } catch (_: Exception) {
        }
        return result
    }
}
