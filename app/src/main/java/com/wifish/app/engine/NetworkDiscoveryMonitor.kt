package com.wifish.app.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.util.Log
import com.wifish.app.model.EventSource
import com.wifish.app.model.HotspotRuntimeBackend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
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
    val isAuthorizedOnAp: Boolean = false,
    /** Neighbor state as reported by `ip neigh` (REACHABLE, STALE, DELAY, PROBE, ...). Empty for other sources. */
    val neighState: String = ""
)

/** Detected address of the AP-facing interface: e.g. wlan1 · 192.168.43.1/24 · network 192.168.43.0. */
data class ApNetworkInfo(
    val interfaceName: String,
    val ipAddress: String,
    val prefixLength: Int,
    val networkAddress: String
) {
    val subnetLabel: String get() = "$interfaceName · $ipAddress/$prefixLength"
}

/**
 * Discovers connected and attempting clients on the active hotspot subnet using:
 * - /proc/net/arp & `ip neigh` (works on stock Android & rooted Android), filtered to the
 *   *actually detected* AP subnet, plus an active ARP sweep so silent clients materialize
 * - hostapd_cli all_sta, dnsmasq.leases & hostapd.log (in Root hostapd mode)
 * - root `dumpsys wifi` SoftApManager connected stations (any backend, rooted devices)
 * - NetBIOS UDP 137 for lightweight hostname enrichment
 *
 * Important platform limit: a client that enters a WRONG WPA/WPA2/WPA3 password never
 * completes association, never gets an IP, and therefore never appears in ARP/neighbor
 * tables. Those attempts are only visible in hostapd/system logs (root backend or a
 * readable system logcat), which this monitor polls on every cycle.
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

    @Volatile
    private var cachedLogcatReadable: Boolean? = null

    @Volatile
    private var cachedLogcatReadableAtMs: Long = 0L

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

    // ------------------------------------------------------------------
    // AP interface / subnet detection
    // ------------------------------------------------------------------

    /**
     * Detects the interface that actually serves the hotspot and its IPv4 subnet.
     * AP-capable interface names (ap*, swlan*, softap*, wlan1, wlan2) are strongly
     * preferred over wlan0, which on most devices is the *station* (uplink) interface —
     * treating wlan0's address as the AP gateway was a root cause of missed clients.
     */
    fun detectApNetwork(): ApNetworkInfo? {
        val candidates = mutableListOf<ApNetworkInfo>()

        try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().forEach { ni ->
                if (!ni.isUp || ni.isLoopback) return@forEach
                try {
                    ni.interfaceAddresses.forEach { ia ->
                        val addr = ia.address
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            val ip = addr.hostAddress ?: return@forEach
                            val prefix = ia.networkPrefixLength.toInt().coerceIn(8, 30)
                            val network = IpNetworkUtils.networkAddress(ip, prefix) ?: return@forEach
                            candidates += ApNetworkInfo(ni.name, ip, prefix, network)
                        }
                    }
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }

        // Fallback / supplement: ConnectivityManager link properties (covers the
        // LocalOnlyHotspot network on ROMs where it appears as a Network).
        try {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.allNetworks?.forEach { network ->
                try {
                    val lp = cm.getLinkProperties(network) ?: return@forEach
                    val ifaceName = lp.interfaceName?.takeIf { it.isNotBlank() } ?: return@forEach
                    lp.linkAddresses.forEach { la ->
                        val addr = la.address
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            val ip = addr.hostAddress ?: return@forEach
                            val prefix = la.prefixLength.coerceIn(8, 30)
                            val net = IpNetworkUtils.networkAddress(ip, prefix) ?: return@forEach
                            if (candidates.none { it.interfaceName == ifaceName && it.ipAddress == ip }) {
                                candidates += ApNetworkInfo(ifaceName, ip, prefix, net)
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }

        return candidates.minByOrNull { apInterfaceRank(it.interfaceName) }
    }

    fun apInterfaceRank(interfaceName: String): Int {
        val name = interfaceName.lowercase()
        return when {
            name.startsWith("ap") -> 0
            name.startsWith("swlan") -> 1
            name.startsWith("softap") -> 2
            name.startsWith("wlan1") -> 3
            name.startsWith("wlan2") -> 4
            name.contains("ap") -> 5
            name.startsWith("wlan0") -> 9
            else -> 8
        }
    }

    fun ownIpAddresses(): Set<String> {
        val result = mutableSetOf<String>()
        try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().forEach { ni ->
                if (ni.isLoopback) return@forEach
                try {
                    ni.inetAddresses?.toList()
                        ?.filterIsInstance<Inet4Address>()
                        ?.forEach { addr ->
                            if (!addr.isLoopbackAddress) {
                                addr.hostAddress?.let { result += it }
                            }
                        }
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    fun lookupMacForIp(ipAddress: String): String? {
        knownArpByIp[ipAddress]?.let { return it }
        val match = readArpEntriesRaw().firstOrNull { it.ipAddress == ipAddress }
        if (match != null) {
            knownArpByIp[ipAddress] = match.macAddress
            return match.macAddress
        }
        return null
    }

    fun lookupIpForMac(macAddress: String): String {
        val norm = IpNetworkUtils.normalizeMac(macAddress)
        knownArpByIp.entries.firstOrNull { it.value.equals(norm, ignoreCase = true) }?.let { return it.key }
        val match = readArpEntriesRaw().firstOrNull { it.macAddress.equals(norm, ignoreCase = true) }
        if (match != null) {
            knownArpByIp[match.ipAddress] = match.macAddress
            return match.ipAddress
        }
        return ""
    }

    fun lookupHostnameForIp(ipAddress: String): String? {
        return knownHostnames[ipAddress]
    }

    /**
     * Sends one UDP datagram (discard port 9) to every host in the AP subnet.
     * The kernel must ARP-resolve each destination first, which forces associated
     * but silent clients into the neighbor/ARP table where the next poll sees them.
     * Cheap and harmless: ~254 tiny packets per sweep at most.
     */
    fun triggerArpSweep(ap: ApNetworkInfo?) {
        if (ap == null) return
        val ownIps = ownIpAddresses()
        val hosts = IpNetworkUtils.subnetHosts(ap.networkAddress, ap.prefixLength, 254)
        if (hosts.isEmpty()) return
        try {
            DatagramSocket().use { sock ->
                val payload = byteArrayOf(0)
                for (host in hosts) {
                    if (host == ap.ipAddress || host in ownIps) continue
                    try {
                        val target = InetAddress.getByName(host)
                        sock.send(DatagramPacket(payload, payload.size, target, 9))
                    } catch (_: Exception) {
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "ARP sweep failed: ${e.message}")
        }
    }

    // ------------------------------------------------------------------
    // Client polling
    // ------------------------------------------------------------------

    suspend fun pollSubnetClients(
        apInterface: String,
        gatewayIp: String,
        isRootBackend: Boolean,
        apNetwork: ApNetworkInfo? = null,
        backend: HotspotRuntimeBackend = HotspotRuntimeBackend.NONE,
        includeDumpsys: Boolean = false
    ): List<DiscoveredSubnetClient> = withContext(Dispatchers.IO) {
        val discoveredByKey = LinkedHashMap<String, DiscoveredSubnetClient>()
        val ownIps = ownIpAddresses()

        // 1. Read ARP table (/proc/net/arp + ip neigh), filtered to the AP subnet.
        val arpEntries = readArpEntriesRaw().filter { entry ->
            entry.ipAddress !in ownIps &&
                entry.ipAddress != gatewayIp &&
                (apNetwork == null ||
                    IpNetworkUtils.sameSubnet(entry.ipAddress, apNetwork.networkAddress, apNetwork.prefixLength) ||
                    (apNetwork.interfaceName.isNotBlank() && entry.deviceInterface == apNetwork.interfaceName))
        }
        arpEntries.forEach { entry ->
            knownArpByIp[entry.ipAddress] = entry.macAddress
            val host = knownHostnames[entry.ipAddress].orEmpty()
            val key = entry.macAddress.ifBlank { entry.ipAddress }
            discoveredByKey[key] = DiscoveredSubnetClient(
                ipAddress = entry.ipAddress,
                macAddress = entry.macAddress,
                hostname = host,
                source = EventSource.ARP_SCAN,
                neighState = entry.flags
            )
        }

        // 2. Root hostapd backend: enrich with dnsmasq.leases and hostapd_cli all_sta.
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
                        isAuthorizedOnAp = sta.authorized,
                        neighState = existing?.neighState.orEmpty()
                    )
                }
            }
        }

        // 3. Rooted non-hostapd backends: SoftApManager connected stations from dumpsys wifi.
        if (includeDumpsys && !isRootBackend && backend != HotspotRuntimeBackend.ROOT_HOSTAPD &&
            RootShellExecutor.hasPrivilegedShell()
        ) {
            val dumpRes = RootShellExecutor.executeBest("dumpsys wifi 2>/dev/null", 10L)
            if (dumpRes.isSuccess && dumpRes.stdout.isNotBlank()) {
                HostapdLogParser.parseDumpsysWifiStations(dumpRes.stdout).forEach { mac ->
                    if (!discoveredByKey.containsKey(mac)) {
                        val ip = knownArpByIp.entries.firstOrNull { it.value.equals(mac, ignoreCase = true) }?.key.orEmpty()
                        discoveredByKey[mac] = DiscoveredSubnetClient(
                            ipAddress = ip,
                            macAddress = mac,
                            hostname = knownHostnames[ip].orEmpty(),
                            source = EventSource.SYSTEM,
                            isAuthorizedOnAp = true
                        )
                    }
                }
            }
        }

        // 4. Lightweight hostname enrichment for IPs missing a hostname (strictly time-bounded).
        val enriched = discoveredByKey.values.map { client ->
            async {
                if (client.hostname.isBlank() && client.ipAddress.isNotBlank()) {
                    val resolved = withTimeoutOrNull(900L) { resolveHostnameLightweight(client.ipAddress) }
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

    // ------------------------------------------------------------------
    // Log polling (root hostapd files + system logcat)
    // ------------------------------------------------------------------

    suspend fun pollRootLogLines(): List<Pair<String, EventSource>> = withContext(Dispatchers.IO) {
        val lines = mutableListOf<Pair<String, EventSource>>()
        val hostapdPath = "${HostapdConfigGenerator.WORK_DIR}/hostapd.log"
        val dnsmasqPath = "${HostapdConfigGenerator.WORK_DIR}/dnsmasq.log"

        if (RootShellExecutor.isRootAvailable()) {
            // Offset-based tail via root: every new line is delivered exactly once,
            // no 25-line window to miss bursts in, no timestamp dedupe games.
            readNewLinesViaRoot(hostapdPath, isHostapd = true).forEach { lines += it to EventSource.HOSTAPD }
            readNewLinesViaRoot(dnsmasqPath, isHostapd = false).forEach { lines += it to EventSource.DHCP }
        } else {
            val hostapdFile = File(hostapdPath)
            if (hostapdFile.exists() && hostapdFile.canRead()) {
                lines += readNewLinesFromFile(hostapdFile, isHostapd = true).map { it to EventSource.HOSTAPD }
            }
            val dnsmasqFile = File(dnsmasqPath)
            if (dnsmasqFile.exists() && dnsmasqFile.canRead()) {
                lines += readNewLinesFromFile(dnsmasqFile, isHostapd = false).map { it to EventSource.DHCP }
            }
        }

        lines
    }

    private fun readNewLinesViaRoot(path: String, isHostapd: Boolean): List<String> {
        val sizeRes = RootShellExecutor.executeRoot("wc -c < $path 2>/dev/null", 3L)
        val size = sizeRes.stdout.trim().toLongOrNull() ?: return emptyList()
        var offset = if (isHostapd) hostapdLogOffset else dnsmasqLogOffset
        if (size < offset) offset = 0L
        if (size <= offset) {
            if (isHostapd) hostapdLogOffset = offset else dnsmasqLogOffset = offset
            return emptyList()
        }
        val tail = RootShellExecutor.executeRoot("tail -c +${offset + 1} $path 2>/dev/null", 4L)
        if (isHostapd) hostapdLogOffset = size else dnsmasqLogOffset = size
        return if (tail.isSuccess) {
            tail.stdout.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        } else {
            emptyList()
        }
    }

    suspend fun pollSystemLogcatLines(): List<String> = withContext(Dispatchers.IO) {
        // Privileged shells (root/Shizuku) can read the WHOLE system log buffer.
        // A deep, unfiltered window matters: on busy devices a tag-filtered
        // 300-line tail can rotate away a SoftApManager auth-failure line
        // between two poll cycles (a real cause of "no attempts detected").
        // Lines are keyword-prefiltered here; the parser makes the final call
        // and the controller dedupes by full timestamped line.
        val privileged = RootShellExecutor.hasPrivilegedShell()
        val cmd = if (privileged) {
            "logcat -d -v threadtime -t 3000 2>/dev/null"
        } else {
            "logcat -d -v threadtime -t 300 2>/dev/null"
        }
        val res = RootShellExecutor.executeBest(cmd, 6L)
        if (res.isSuccess && res.stdout.isNotBlank()) {
            res.stdout.lineSequence()
                .filter { it.isNotBlank() && HostapdLogParser.isPotentiallyRelevantLogLine(it) }
                .toList()
        } else {
            emptyList()
        }
    }

    /**
     * Empirical check: can this process read OTHER processes' system logs?
     * Since Android 4.1, third-party apps normally only see their own logcat
     * lines (READ_LOGS is signature|privileged), which silently disables all
     * logcat-based wrong-password detection. Root/Shizuku/system contexts pass.
     */
    suspend fun probeSystemLogcatReadable(): Boolean = withContext(Dispatchers.IO) {
        val cached = cachedLogcatReadable
        if (cached != null && System.currentTimeMillis() - cachedLogcatReadableAtMs < 60_000L) {
            return@withContext cached
        }
        // Probe through the best shell: root/Shizuku-shell contexts see other
        // processes' lines; the app sandbox (correctly) does not.
        val cmd = "logcat -d -v threadtime -t 120 2>/dev/null"
        val res = RootShellExecutor.executeBest(cmd, 5L)
        val myPid = android.os.Process.myPid()
        val pidRegex = Regex("^\\d{2}-\\d{2}\\s+\\d{2}:\\d{2}:\\d{2}\\.\\d+\\s+(\\d+)\\s+\\d+\\s+[VDIWEF]\\s+")
        var readable = false
        if (res.isSuccess && res.stdout.isNotBlank()) {
            res.stdout.lineSequence().forEach { line ->
                val pid = pidRegex.find(line)?.groupValues?.get(1)?.toIntOrNull()
                if (pid != null && pid != myPid) {
                    readable = true
                    return@forEach
                }
            }
        }
        cachedLogcatReadable = readable
        cachedLogcatReadableAtMs = System.currentTimeMillis()
        readable
    }

    fun probeArpEntriesVisible(): Int = readArpEntriesRaw().size

    fun resetLogOffsets() {
        hostapdLogOffset = 0L
        dnsmasqLogOffset = 0L
    }

    // ------------------------------------------------------------------
    // Internals
    // ------------------------------------------------------------------

    private fun readArpEntriesRaw(): List<IpNetworkUtils.ArpEntry> {
        val combined = mutableListOf<IpNetworkUtils.ArpEntry>()
        try {
            val procFile = File("/proc/net/arp")
            if (procFile.exists() && procFile.canRead()) {
                combined += IpNetworkUtils.parseProcNetArp(procFile.readText())
            }
        } catch (_: Exception) {
        }

        // Neighbor table via the best available shell: root/Shizuku see every
        // entry on the AP interface; the app-sandbox view is often empty.
        val neighRes = RootShellExecutor.executeBest(
            "/system/bin/ip neigh show 2>/dev/null || ip neigh show 2>/dev/null",
            3L
        )
        if (neighRes.isSuccess && neighRes.stdout.isNotBlank()) {
            combined += IpNetworkUtils.parseIpNeighOutput(neighRes.stdout)
        }

        if (combined.isEmpty() && RootShellExecutor.hasPrivilegedShell()) {
            val shellArp = RootShellExecutor.executeBest("cat /proc/net/arp 2>/dev/null", 3L)
            if (shellArp.isSuccess) {
                combined += IpNetworkUtils.parseProcNetArp(shellArp.stdout)
            }
        }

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
        // 1. NetBIOS Node Status (UDP 137) — bounded 350ms, effective for many clients.
        val nbName = queryNetBiosName(ip)
        if (!nbName.isNullOrBlank()) return nbName

        // 2. Reverse DNS (caller wraps with a strict timeout).
        try {
            val addr = InetAddress.getByName(ip)
            val host = addr.canonicalHostName
            if (host.isNotBlank() && host != ip && !host.startsWith(ip)) {
                return host
            }
        } catch (_: Exception) {
        }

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
