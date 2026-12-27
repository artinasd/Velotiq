# GPS Spoofing (Android)

**Default: Off.** In Settings, enable GPS Spoofing. Veloce opens a localized
setup page in English, Persian, Arabic, Chinese, Russian, German or Turkish.
It recognizes common manufacturers and lets you change the selected family.

The setup uses Android's standard Developer options / Select mock location app
mechanism (Android 6+, the project's minimum SDK is 23). Unlock Developer options
by tapping Build number seven times; manufacturer-specific paths, alternate
paths and direct buttons are shown inside the app. Select Veloce, enable
system Location, then return to the guide. USB debugging and root are not needed.
Managed devices or restricted OS builds may not permit mock locations.

## Behavior

- An explicit locally saved opt-in is required. Profile imports and exports
  cannot silently enable GPS spoofing; resetting Settings or Routing turns it off.
- The guide checks the Android mock-location app op and the system Location
  switch on return and every second while the page is visible.
- **Setup successful** means Android reports the required settings. It is not
  a claim of active spoofing. Connect in VPN mode, not local Proxy mode.
- The existing exit lookup (through the active connection's mixed inbound) now
  reads and validates the latitude and longitude returned by the public IP
  geolocation services. It prefers a coordinate-bearing response and preserves
  the existing city/country display when coordinates are unavailable.
- The existing VPN foreground service publishes a new mock location once per
  second using Android's framework GPS and network test providers. **Active**
  is shown only after both accept a fix for the exact current connection.
  The approximate IP-derived point is marked with 5 km accuracy, not a real GPS
  measurement. There are no additional location-specific network requests.
- A disconnected tunnel, server/connection change, proxy mode, missing
  coordinates, Location off, rejected injection or disabled toggle stops
  supplying old mock fixes and attempts to remove Veloce's test providers.
  Provider ownership markers are saved locally for recovery after an interrupted
  process. If removal cannot be confirmed, the UI explicitly reports it.
- Turning off GPS Spoofing does not disconnect the VPN. The system mock-app
  selection itself is controlled by Android and cannot be changed by Veloce.
  To fully clean up: turn the feature off, select None in Developer options,
  and if needed toggle system Location and reopen the affected app. If
  restoration is unconfirmed, select Veloce again, turn spoofing off and recheck
  before selecting None.

## Scope and limitations

This is Android **software mock location**, not radio/GNSS hardware manipulation.
Android labels these fixes as mock; apps may detect or ignore them. Apps can
also infer location from Wi-Fi, Bluetooth, cellular, cached data, raw GNSS,
accounts, IP bypass routes or their own location providers. A VPN is not a
guarantee that every app or website receives the VPN IP or coordinates. Veloce
does not request access to the phone's real location and does not upload it.
The two exit lookup services see the connection's public IP as before.

Do not use spoofing for navigation, emergency services or other location-critical
tasks. Forced process termination and vendor restrictions can interfere with
cleanup; Android controls the mock-app permission and provider behavior. The
guide describes recovery and never treats unconfirmed cleanup as proof of
restoration. Menu names and paths vary by firmware, system language and region.

## Test checklist (physical device / emulator)

1. Clean install: Settings shows GPS Spoofing off; connect a VPN and verify no
   mock provider is installed.
2. Enable: guide opens immediately. Before selecting Veloce, no success state.
   Follow the device-family guide; verify automatic transition on return, in
   all seven app languages. Turn system Location off and verify the warning.
3. With no VPN, expect Setup successful / Ready (not Active). Connect a VPN
   with valid exit coordinates; wait for Active. Use a standard Android
   LocationManager test app to observe mock GPS and network fixes. Validate the
   coordinates match the approximate exit region and that isMock is true.
4. Switch VPN server and reconnect. Old coordinates must not be used for the
   new session. Test exit services unavailable or returning invalid coordinates:
   waiting/error must not claim Active. Switch to Proxy mode: no mock fixes.
5. Turn the setting off while connected: all Veloce providers should be removed
   and VPN traffic should continue. Test disconnect, VPN revoke, service
   teardown, background, process interruption, re-opening and permission revoke.
   Simulate provider errors and verify cleanup status plus recovery guidance.
6. Verify fresh install/upgrade defaults, persistence of an explicit opt-in,
   reset from Settings and Routing, and that profile import cannot enable it.
7. Test a representative set of Android versions (API 23, 28, 31, 33 and
   current), Google/stock Android, One UI, MIUI/HyperOS, EMUI/MagicOS,
   ColorOS/OxygenOS, Funtouch/OriginOS, and both light/dark and RTL layouts.

Unit tests exercise coordinate validation, parsers, consent gates, lifecycle,
provider rollback, stale target cleanup and translation coverage. A physical
device/emulator is required to validate the actual Android provider behavior.

References:
- https://developer.android.com/studio/debug/dev-options
- https://developer.android.com/reference/android/location/LocationManager
- https://www.samsung.com/uk/support/mobile-devices/how-do-i-turn-on-the-developer-options-menu-on-my-samsung-galaxy-device/

## Source delivery validation

Base repository: `frank-vpl/Veloce`, main commit
`fe3b2a4f151ac5e7d5ceeb52a92bf2a0dd15bc06`.

- PASS: 16 JVM tests in `GpsMockEngineTest` and `ExitLocationTest`, using
  Kotlin 2.2.10 and JUnit 4.13.2 in an isolated harness (Android-bound
  session/service callbacks shimmed, production state engine, translations,
  coordinate parsing and lookup code compiled).
- PASS: isolated compilation of the new GPS guide and Android backend with
  Kotlin/Compose compiler 2.2.10, the project's Compose BOM versions and
  official Android API 35 class stubs, with the existing app UI primitives
  and tunnel-state owner represented by compile-only signature shims.
- PASS: all 54 guide string keys in all seven app languages, navigation,
  default-off setting, mock-location-only manifest and whitespace checks.

The full Gradle build (SDK 37, native cores and APK packaging) and real
device/emulator acceptance tests were **not run** in the delivery environment.
The ZIP contains the full upstream source tree and changes, not a prebuilt
APK or downloaded native cores. Build on a configured Android SDK machine or
using the repository's existing GitHub Actions workflow. See [Building](Building.md).
