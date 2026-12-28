# WiFish Recorder

An Android app that opens an **OPEN Wi-Fi hotspot** and uses the standard
**Captive Portal Detection** method to redirect anyone who joins to a fake
sign-in webpage. The moment a visitor types a password on that page, it is
captured and displayed in the app — instantly, whether it was right or wrong.

> Designed for auditing/testing networks you own or are authorized to test.

## How it works

1. **OPEN hotspot** — tap *Start OPEN Hotspot* and the phone broadcasts an
   open network (default name `WiFish-Guest`, editable). No Wi-Fi password is
   needed to join, so anyone nearby can connect.
2. **Captive Portal Detection** — the phone's built-in connectivity probes
   (`http://connectivitycheck.gstatic.com/generate_204`,
   `http://connectivitycheck.android.com/generate_204`, Apple's
   `/hotspot-detect.html`, Windows' `/ncsi.txt`, Firefox's `/success.txt`, …)
   are answered directly with the fake portal page (HTTP 200 instead of the
   expected 204/empty body), and a tiny DNS redirector answers every DNS
   query with the hotspot's own IP so those probe hostnames resolve to this
   phone. That is exactly how hotel/café Wi-Fi forces its sign-in page open:
   the visitor's phone sees "not the real internet" and automatically opens
   its sign-in browser at the probe URL — which loads our page. **The
   visitor never needs to know or type any address.** (Fallbacks if a phone
   doesn't auto-open: open any website in its browser — it lands on the
   portal — or open the portal address shown on the Home tab.)
3. **Fake login page** — the visitor sees a fully customizable page
   (headline, fake-information text, password prompt, button, colors…).
4. **Instant capture** — whatever is typed into the password field is stored
   and shown in the **Captured** tab the second it is submitted, together
   with time, IP address and a device guess from the browser's user-agent.
   The visitor then sees a fake "You're connected" page.
5. **Optional gate** — leave the access password blank to accept and record
   everything. Set one and only that password "succeeds"; every other entry
   is still recorded, then shown a retry page.

## The page is customizable

The **Customize** tab edits every word on the fake page: headline, tab
title, the fake-information paragraph, password label/placeholder, button
text, small print, accent color, and the success page text. Changes apply
**instantly**, even while the hotspot is running — no restart needed.

## Troubleshooting: "DNS trap OFF" / nothing loads on the guest phone?

On a stock (unrooted) phone this is expected, and the app now tells you why:
**Android reserves ports below 1024 (53 and 80) for system apps**, so a normal
app cannot listen on them — the Home tab shows the exact bind error
(e.g. `bind UDP 192.168.43.1:53 failed: Permission denied`). The automatic
sign-in pop-up needs guest traffic on ports 53/80 to reach the portal, so
there are exactly two ways to get it:

- **Rooted phone (Magisk/KernelSU/APatch):**
  1. Start recording — the app asks for root (`su`); tap **Allow** in the
     prompt (choose "remember"/forever if offered).
  2. The Home status should switch to `DNS trap ON (root redirect)`. If it
     still says OFF, tap **Enable automatic pop-up (root)** on the Home tab
     (re-asks immediately) and allow again — e.g. if the first prompt was
     denied, missed, or root was granted in the manager app only afterwards.
  3. Rules are scoped to the hotspot subnet only (guest UDP 53 → 8053,
     TCP 80 → 8080) and are removed when you tap Stop; a reboot also clears
     them. If the status line shows a `su` error, make sure root is granted
     to this app in your root manager (Superuser list) and `su` is enabled.
- **Stock phone:** auto-detection cannot engage — Android's own hotspot DNS
  keeps answering guest queries and probes never reach the app. The portal
  still works manually: on the guest phone open the exact address shown on
  the Home tab (e.g. `http://192.168.43.1:8080`) in its browser.

Either way, while recording the Home tab shows the live chain status
(**Portal port · DNS trap · answers as …** plus the verbatim bind error), and
guest-side VPN / Private DNS (DoT/DoH) must be off during the test, as they
bypass normal DNS by design.

## Notes

- **ROMs that refuse OPEN:** a few devices won't allow an open LocalOnlyHotspot
  and instead hand out a system-assigned password network. The app detects
  this and tells you plainly on the Home screen (showing the forced Wi-Fi
  password). The portal still captures passwords after joining — strangers
  just need that Wi-Fi password first.
- **Why OPEN?** On WPA/WPA2/WPA3 networks a wrong passphrase is never
  transmitted (only a handshake MIC), so no app can capture it. With an OPEN
  network + captive portal, the portal itself is the lock — which is why the
  entered password is visible and recordable.
- Captured entries persist on-device (plain file in app storage), newest
  first, and can be copied, deleted individually, or cleared entirely.

## Build & release

GitHub Actions builds the app on every pull request and publishes signed +
debug APKs to **GitHub Releases** when `main` is updated:

- `testDebugUnitTest` — JVM unit tests (page rendering, live portal capture
  over a real socket, capture-store round-trip, user-agent parsing)
- `assembleDebug` / `assembleRelease` — APKs attached to the release
  (version auto-generated from the workflow run number, or set manually via
  workflow dispatch)

## Tech

Kotlin + Jetpack Compose (Material 3), foreground service, `WifiManager`
LocalOnlyHotspot (custom OPEN config via `SoftApConfiguration` with standard
API fallback), embedded HTTP portal + DNS redirector. `minSdk 26`,
`compileSdk/targetSdk 35`.
