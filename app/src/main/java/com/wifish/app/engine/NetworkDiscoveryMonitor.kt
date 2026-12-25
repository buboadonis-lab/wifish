package com.wifish.app.engine

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import com.wifish.app.model.EventSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

data class DiscoveredSubnetClient(
    val ipAddress: String,
    val macAddress: String,
    val hostname: String,
    val source: EventSource,
    val rssiDbm: Int? = null,
    val frequencyMhz: Int? = null,
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
    val isAuthorizedOnAp: Boolean = false
)

/**
 * Discovers connected and attempting clients on the active hotspot subnet using:
 * - /proc/net/arp & `ip neigh` (works on stock Android & rooted Android)
 * - hostapd_cli all_sta & dnsmasq.leases & hostapd.log (in Root hostapd mode)
 * - NetBIOS UDP 137 & mDNS / reverse hostname lookup for rich client identification
 */
class NetworkDiscoveryMonitor(private val context: Context) {

    companion object {
        private const val TAG = "NetworkDiscoveryMonitor"
    }

    private val knownHostnames = ConcurrentHashMap<String, String>()
    private val knownArpByIp = ConcurrentHashMap<String, String>()
    private val multicastLock: WifiManager.MulticastLock? by lazy {
        try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            wm?.createMulticastLock("WiFishDiscoveryLock")?.apply {
                setReferenceCounted(false)
            }
        } catch (_: Exception) {
            null
        }
    }

    private var hostapdLogOffset: Long = 0L
    private var dnsmasqLogOffset: Long = 0L

    fun acquireMulticast() {
        try {
            if (multicastLock?.isHeld == false) multicastLock?.acquire()
        } catch (e: Exception) {
            Log.w(TAG, "MulticastLock acquire failed: ${e.message}")
        }
    }

    fun releaseMulticast() {
        try {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        } catch (_: Exception) {}
    }

    fun lookupMacForIp(ipAddress: String): String? {
        knownArpByIp[ipAddress]?.let { return it }
        val entries = readArpEntries(ipAddress.substringBeforeLast('.') + ".1")
        val match = entries.firstOrNull { it.ipAddress == ipAddress }
        if (match != null) {
            knownArpByIp[ipAddress] = match.macAddress
            return match.macAddress
        }
        return null
    }

    fun lookupHostnameForIp(ipAddress: String): String? {
        return knownHostnames[ipAddress]
    }

    suspend fun pollSubnetClients(
        apInterface: String,
        gatewayIp: String,
        isRootBackend: Boolean
    ): List<DiscoveredSubnetClient> = withContext(Dispatchers.IO) {
        val discoveredByKey = LinkedHashMap<String, DiscoveredSubnetClient>()

        // 1. Read ARP table (/proc/net/arp + ip neigh)
        val arpEntries = readArpEntries(gatewayIp).filter { it.ipAddress != gatewayIp }
        arpEntries.forEach { entry ->
            if (entry.ipAddress.isNotBlank()) {
                knownArpByIp[entry.ipAddress] = entry.macAddress
            }
            val host = knownHostnames[entry.ipAddress].orEmpty()
            val key = entry.macAddress.ifBlank { entry.ipAddress }
            discoveredByKey[key] = DiscoveredSubnetClient(
                ipAddress = entry.ipAddress,
                macAddress = entry.macAddress,
                hostname = host,
                source = EventSource.ARP_SCAN
            )
        }

        // 2. If root backend active, enrich with dnsmasq.leases and hostapd_cli all_sta
        if (isRootBackend) {
            val leasesRes = RootShellExecutor.executeRoot("cat ${HostapdConfigGenerator.WORK_DIR}/dnsmasq.leases 2>/dev/null", 3L)
            if (leasesRes.isSuccess && leasesRes.stdout.isNotBlank()) {
                DhcpLeaseParser.parseDnsmasqLeases(leasesRes.stdout).forEach { lease ->
                    if (lease.ipAddress != gatewayIp) {
                        knownArpByIp[lease.ipAddress] = lease.macAddress
                        if (lease.hostname.isNotBlank()) knownHostnames[lease.ipAddress] = lease.hostname
                        val existing = discoveredByKey[lease.macAddress]
                        discoveredByKey[lease.macAddress] = (existing ?: DiscoveredSubnetClient(
                            ipAddress = lease.ipAddress,
                            macAddress = lease.macAddress,
                            hostname = lease.hostname,
                            source = EventSource.DHCP
                        )).copy(
                            ipAddress = lease.ipAddress,
                            hostname = lease.hostname.ifBlank { existing?.hostname.orEmpty() }
                        )
                    }
                }
            }

            val staRes = RootShellExecutor.executeRoot(
                "hostapd_cli -p ${HostapdConfigGenerator.CTRL_DIR} -i $apInterface all_sta 2>/dev/null",
                3L
            )
            if (staRes.isSuccess && staRes.stdout.isNotBlank()) {
                HostapdLogParser.parseAllStaOutput(staRes.stdout).forEach { sta ->
                    val existing = discoveredByKey[sta.macAddress]
                    val resolvedIp = existing?.ipAddress ?: knownArpByIp.entries.firstOrNull { it.value == sta.macAddress }?.key.orEmpty()
                    if (resolvedIp.isNotBlank()) knownArpByIp[resolvedIp] = sta.macAddress
                    discoveredByKey[sta.macAddress] = DiscoveredSubnetClient(
                        ipAddress = resolvedIp,
                        macAddress = sta.macAddress,
                        hostname = existing?.hostname ?: knownHostnames[resolvedIp].orEmpty(),
                        source = EventSource.HOSTAPD,
                        rssiDbm = sta.rssiDbm,
                        frequencyMhz = sta.frequencyMhz,
                        rxBytes = sta.rxBytes,
                        txBytes = sta.txBytes,
                        isAuthorizedOnAp = sta.authorized
                    )
                }
            }
        }

        // 3. Attempt lightweight hostname discovery for any IP missing a hostname
        val enriched = discoveredByKey.values.map { client ->
            async {
                if (client.hostname.isBlank() && client.ipAddress.isNotBlank()) {
                    val resolved = resolveHostnameLightweight(client.ipAddress)
                    if (!resolved.isNullOrBlank()) {
                        knownHostnames[client.ipAddress] = resolved
                        client.copy(hostname = resolved)
                    } else {
                        client
                    }
                } else {
                    client
                }
            }
        }
        enriched.awaitAll()
    }

    suspend fun pollRootLogLines(): List<Pair<String, EventSource>> = withContext(Dispatchers.IO) {
        val lines = mutableListOf<Pair<String, EventSource>>()

        // Tail hostapd.log
        val hostapdFile = File(HostapdConfigGenerator.WORK_DIR, "hostapd.log")
        if (hostapdFile.exists() && hostapdFile.canRead()) {
            lines += readNewLinesFromFile(hostapdFile, isHostapd = true).map { it to EventSource.HOSTAPD }
        } else {
            val tailRes = RootShellExecutor.executeRoot("tail -n 25 ${HostapdConfigGenerator.WORK_DIR}/hostapd.log 2>/dev/null", 3L)
            if (tailRes.isSuccess && tailRes.stdout.isNotBlank()) {
                tailRes.stdout.lineSequence().forEach { l ->
                    if (l.isNotBlank()) lines += l to EventSource.HOSTAPD
                }
            }
        }

        // Tail dnsmasq.log
        val dnsmasqFile = File(HostapdConfigGenerator.WORK_DIR, "dnsmasq.log")
        if (dnsmasqFile.exists() && dnsmasqFile.canRead()) {
            lines += readNewLinesFromFile(dnsmasqFile, isHostapd = false).map { it to EventSource.DHCP }
        }

        lines
    }

    suspend fun pollSystemLogcatLines(): List<String> = withContext(Dispatchers.IO) {
        val res = if (RootShellExecutor.isRootAvailable()) {
            RootShellExecutor.executeRoot(
                "logcat -d -t 40 -s hostapd:V SoftApManager:V HostapdManager:V WifiVendorHal:V wpa_supplicant:V DhcpServer:V 2>/dev/null",
                4L
            )
        } else {
            RootShellExecutor.executeLocal("logcat -d -t 25 -s hostapd:V SoftApManager:V HostapdManager:V 2>/dev/null", 3L)
        }
        if (res.isSuccess && res.stdout.isNotBlank()) {
            res.stdout.lineSequence().filter { it.isNotBlank() }.toList()
        } else {
            emptyList()
        }
    }

    fun resetLogOffsets() {
        hostapdLogOffset = 0L
        dnsmasqLogOffset = 0L
    }

    private fun readArpEntries(gatewayIp: String): List<IpNetworkUtils.ArpEntry> {
        val combined = mutableListOf<IpNetworkUtils.ArpEntry>()
        // Try /proc/net/arp directly first
        try {
            val procFile = File("/proc/net/arp")
            if (procFile.exists() && procFile.canRead()) {
                combined += IpNetworkUtils.parseProcNetArp(procFile.readText())
            }
        } catch (_: Exception) {}

        // Also run `ip neigh show` (works on Android 10–15 where /proc/net/arp may be restricted!)
        val neighRes = if (RootShellExecutor.isRootAvailable()) {
            RootShellExecutor.executeRoot("ip neigh show 2>/dev/null", 3L)
        } else {
            RootShellExecutor.executeLocal("ip neigh show 2>/dev/null", 3L)
        }
        if (neighRes.isSuccess && neighRes.stdout.isNotBlank()) {
            combined += IpNetworkUtils.parseIpNeighOutput(neighRes.stdout)
        }

        val isRooted = RootShellExecutor.isRootAvailable()
        if (isRooted && combined.isEmpty()) {
            val rootArp = RootShellExecutor.executeRoot("cat /proc/net/arp 2>/dev/null", 3L)
            if (rootArp.isSuccess) {
                combined += IpNetworkUtils.parseProcNetArp(rootArp.stdout)
            }
        }

        // Deduplicate by MAC/IP, preferring active interface matches
        return combined
            .filter { it.ipAddress.isNotBlank() && it.macAddress.isNotBlank() }
            .distinctBy { "${it.ipAddress}_${it.macAddress}" }
    }

    private fun readNewLinesFromFile(file: File, isHostapd: Boolean): List<String> {
        return try {
            val currentOffset = if (isHostapd) hostapdLogOffset else dnsmasqLogOffset
            val len = file.length()
            if (len < currentOffset) {
                if (isHostapd) hostapdLogOffset = 0L else dnsmasqLogOffset = 0L
            }
            val start = if (isHostapd) hostapdLogOffset else dnsmasqLogOffset
            if (len <= start) return emptyList()
            val raf = java.io.RandomAccessFile(file, "r")
            raf.use {
                it.seek(start)
                val size = (len - start).coerceAtMost(32768L).toInt()
                val buf = ByteArray(size)
                val read = it.read(buf)
                val newOffset = start + maxOf(0, read)
                if (isHostapd) hostapdLogOffset = newOffset else dnsmasqLogOffset = newOffset
                if (read > 0) {
                    String(buf, 0, read, StandardCharsets.UTF_8)
                        .lineSequence()
                        .map { l -> l.trim() }
                        .filter { l -> l.isNotEmpty() }
                        .toList()
                } else emptyList()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun resolveHostnameLightweight(ip: String): String? {
        // 1. Try quick reverse DNS with short timeout via InetAddress.getHostName
        try {
            val addr = InetAddress.getByName(ip)
            val host = addr.canonicalHostName
            if (host.isNotBlank() && host != ip && !host.startsWith(ip)) {
                return host
            }
        } catch (_: Exception) {}

        // 2. Try NetBIOS Node Status (UDP 137 NBSTAT query) — very effective for Windows / Android / Samba clients
        val nbName = queryNetBiosName(ip)
        if (!nbName.isNullOrBlank()) return nbName

        // 3. Try quick port 5353 mDNS unicast or common router/UPnP banner if open
        return null
    }

    /**
     * Sends a standard RFC 1002 NetBIOS Node Status query (UDP 137) to discover client computer name.
     */
    private fun queryNetBiosName(ip: String): String? {
        return try {
            val query = byteArrayOf(
                0x13, 0x37, // Transaction ID
                0x00, 0x00, // Flags: query
                0x00, 0x01, // Questions: 1
                0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
                0x20, // Name length 32
                0x43, 0x4B, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41,
                0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41,
                0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41,
                0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41,
                0x00, // Terminator
                0x00, 0x21, // Type: NBSTAT
                0x00, 0x01  // Class: IN
            )
            DatagramSocket().use { sock ->
                sock.soTimeout = 350
                val addr = InetSocketAddress(ip, 137)
                sock.send(DatagramPacket(query, query.size, addr))
                val buf = ByteArray(512)
                val resp = DatagramPacket(buf, buf.size)
                sock.receive(resp)
                if (resp.length > 57) {
                    val numNames = buf[56].toInt() and 0xFF
                    if (numNames > 0 && resp.length >= 78) {
                        val rawName = String(buf, 57, 15, StandardCharsets.US_ASCII).trim()
                        if (rawName.isNotBlank()) rawName else null
                    } else null
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun quickTcpPing(ip: String, port: Int = 80, timeoutMs: Int = 200): Boolean {
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress(ip, port), timeoutMs)
                true
            }
        } catch (_: Exception) {
            false
        }
    }
}
