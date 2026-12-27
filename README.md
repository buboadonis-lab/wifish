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
   (`/generate_204`, `/hotspot-detect.html`, …) are answered by our portal
   server, and a tiny DNS redirector answers every DNS query with the
   hotspot's own IP. This is exactly how hotel/café Wi-Fi forces its sign-in
   page open: the visitor's phone automatically pops up the portal browser.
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
