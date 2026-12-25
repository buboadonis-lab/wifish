# WiFish — Advanced Wi-Fi Hotspot Manager (Android)

**WiFish** is a Kotlin + Jetpack Compose (Material 3) Android application designed to configure, broadcast, monitor, and secure Wi-Fi hotspots that you own and administer. It is automatically built via **GitHub Actions** workflows, with the installable signed `.apk` published under **GitHub Releases**.

---

## Key Features

### 1. Complete Wi-Fi Hotspot Configuration
Configure every major Wi-Fi SoftAP parameter through an organized UI with saved profile presets and real-time validation:
- **Network Identity & Security**: Custom SSID (1–32 UTF-8 bytes), Strong Passphrase Generator, Security Modes (`WPA2-PSK`, `WPA3-SAE`, `WPA2/WPA3 Mixed`, `WPA/WPA2 Mixed`, `OWE Enhanced Open`, `Open`), Hidden SSID (Stealth Broadcast).
- **Radio & Channel**: Frequency Bands (`2.4 GHz`, `5 GHz`, `6 GHz Wi-Fi 6E`, `Dual Band`, `Auto`), explicit Channel selection, ISO Country Code, IEEE 802.11 Standard (`b/g`, `Wi-Fi 4 n`, `Wi-Fi 5 ac`, `Wi-Fi 6 ax`), Channel Width (`20 / 40 / 80 MHz`), Beacon Interval (`50–500 TU`).
- **Network, IP & DHCP**: Custom Gateway IP, Subnet CIDR / Mask, auto-calculated DHCP IP allocation range, DHCP Lease Time (`30m`–`24h`), Primary & Secondary DNS, Upstream Internet Sharing (NAT), Client Isolation (`ap_isolate`).
- **Access Control & Limits**: Max Connected Clients (`1–64`), MAC Filtering Policy (`Disabled`, `Allowlist Only`, `Blocklist`) with persistent rules, Auto-Shutdown Timer (`15m`–`2h`).
- **Wi-Fi QR Sharing**: Generates offline ISO/IEC 18004 QR codes (`WIFI:T:...`) so authorized users can join in one scan.

### 2. Dual Provisioning Engine (Non-Root + Rooted)
- **Standard Android Mode (No Root Required)**: Uses Android's `WifiManager.startLocalOnlyHotspot()` (plus a safe reflection bridge for custom `SoftApConfiguration.Builder` on supported ROMs) and **System Hotspot Monitor Mode** to observe Android's built-in Personal Hotspot.
- **Root `hostapd` + `dnsmasq` Mode**: Generates and applies full `hostapd.conf`, `dnsmasq.conf`, MAC ACL files, and `iptables` NAT / Captive Portal redirection rules for complete hardware-level control.

### 3. Client Identification & Connection Monitoring
Identifies devices connecting to or probing your hotspot and captures every available detail:
- Normalized MAC address + **Locally Administered / Randomized MAC** detection.
- Built-in **IEEE OUI Vendor Lookup** (Apple, Samsung, Google, Xiaomi, Huawei, OnePlus, Intel, Dell, HP, Espressif IoT, Raspberry Pi, routers, etc.).
- IP Address (from ARP `/proc/net/arp` & `ip neigh`, DHCP leases, and Captive Portal sockets).
- Hostname (from `dnsmasq.leases`, DHCP logs, reverse DNS, and NetBIOS UDP 137 queries).
- Device & OS Fingerprint (parsed from HTTP User-Agent, DHCP hints, hostname patterns, and OUI).
- Signal Strength (RSSI dBm + visual bars), frequency/channel, RX/TX traffic bytes, first/last seen timestamps, and connection history.

### 4. Incorrect Password Tracking & Intruder Alerts
- **Captive Portal Password Gate (Works with & without Root)**: Runs an embedded on-device HTTP Captive Portal Server + UDP DNS Captive Redirector (compatible with Android, iOS, macOS, and Windows captive portal detection). Visitors authenticating through the portal enter the Wi-Fi network password; **every incorrect password entered is captured in plaintext**, logged with the client's MAC, IP, Vendor OUI, OS/Device fingerprint, User-Agent, attempt count, and timestamp, and displayed in real time.
- **WPA2/WPA3 `hostapd` & System Auth-Failure Monitor**: Continuously parses `hostapd.log`, `dnsmasq.log`, `logcat`, and `hostapd_cli all_sta` to detect 4-Way Handshake failures (`reason=15`, `MIC failure`, `AP-STA-POSSIBLE-PSK-MISMATCH`, `WRONG_KEY`) when a client enters the wrong passphrase on an encrypted 802.11 WPA2/WPA3 network.
- **Auto-Block & Instant Alerts**: Optional automatic MAC/IP blocking after N wrong password attempts, high-priority Heads-Up notifications, JSON/CSV audit log export, and a built-in Lab Verification Simulator.

---

## CI/CD: Automated Builds & GitHub Releases

The workflow `.github/workflows/build-and-release.yml` automatically:
1. Sets up JDK 17 and Android SDK (API 35, Build Tools 35.0.0).
2. Executes unit tests (`./gradlew testDebugUnitTest`).
3. Signs and builds both Debug and Release APKs (`./gradlew assembleDebug assembleRelease`).
4. Publishes the signed installable `wifish-vX.Y.Z.apk`, debug APK, and `SHA256SUMS.txt` to **GitHub Releases** on pushes to `main`, version tags (`v*`), or manual `workflow_dispatch` runs.

### Optional Custom Release Signing Secrets
By default, if no signing secrets are configured, the workflow generates a signed keystore during the CI run so the release `.apk` is immediately installable on Android devices. To sign with your own permanent release keystore across updates, add these repository secrets under **Settings → Secrets and variables → Actions**:
- `KEYSTORE_BASE64` (base64-encoded `.jks` / `.keystore` file)
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`

---

## Requirements & Permissions
- **Android 8.0+ (API 26–35)**
- On Android 13+: `NEARBY_WIFI_DEVICES` & `POST_NOTIFICATIONS`
- On Android 8–12: `ACCESS_FINE_LOCATION`
- Root access (`su`) is optional and unlocks full `hostapd` / `dnsmasq` custom parameter enforcement and live `hostapd` event streaming.

> **Intended Use**: WiFish is designed strictly for network administrators and device owners to configure, monitor, and audit Wi-Fi hotspots they own and operate. All captured client data is stored exclusively in the local on-device Room database (`allowBackup="false"`).
