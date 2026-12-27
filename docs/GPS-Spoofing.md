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
- The guide checks Android mock-location selection and the system Location
  switch on returning to Veloce or pressing Check. While connected, the VPN
  service alone maintains the periodic mock-provider refresh. Traffic
  counters and provider retries do not reload Settings or the GPS guide.
- In the guide, **Allow location & check** requests Android's foreground
  precise/approximate location permission. Denial does not block the VPN or
  mock injection. **App permissions** opens the Android app settings to
  change permission later. Once a VPN exit and mock providers are available,
  the explicit check requests one fresh location from Google Play Services,
  or from a framework provider if Google Play Services is absent. It reports
  whether that sample is mock and matches the exit (with approximate-location
  tolerance when necessary). Android can show the access in its privacy
  dashboard / Recent access after location is actually accessed. Results
  are local and session-specific. The one-shot request times out and is
  cancelled when the guide closes or the activity leaves the foreground.
- **Setup successful** means Android reports the required settings. It is not
  a claim of active spoofing. Connect in VPN mode, not local Proxy mode.
- The existing exit lookup (through the active connection's mixed inbound) now
  reads and validates the latitude and longitude returned by the public IP
  geolocation services. It prefers a coordinate-bearing response and preserves
  the existing city/country display when coordinates are unavailable.
- The existing VPN foreground service publishes a new mock location about
  twice per second using Android's framework GPS, network and fused test
  providers and, on devices with Google Play Services, the Google Fused
  Location Provider's global mock mode. Google enable/fix/disable operations
  run one at a time so callbacks cannot confirm another target or land out
  of order. An actual source failure retains its warning during retries
  until a successful fix; failed optional sources retry after five seconds.
  **Active** is shown only after the core GPS/network providers accept a fix
  for the exact current connection and no source is still unconfirmed;
  **Synchronizing** means Google has not confirmed yet, and **Active with a
  warning** means a fused source failed while the healthy providers stayed
  installed. Devices without Google Play Services keep framework support.
  The approximate IP-derived point is marked with 5 km accuracy, not a real GPS
  measurement. There are no additional location-specific network requests.
- A disconnected tunnel, server/connection change, proxy mode, missing
  coordinates, Location off, rejected injection or disabled toggle stops
  supplying old mock fixes and attempts to remove Veloce's test providers.
  Provider ownership markers are saved locally for recovery after an interrupted
  process. While an asynchronous Google removal is still pending the UI
  reports **Restoring**; if removal cannot be confirmed, it explicitly
  reports that instead.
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
requests location access only when you choose the optional foreground
check. That check may receive a real location if mocking fails; Veloce
does not store, log or upload the sample. The two exit lookup services
see the connection's public IP as before.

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
   Test grant precise, approximate-only, deny, allow once, and regrant through
   App permissions. With mock injection running, run Check location and verify
   the Veloce entry in Android Location / Recent access on supported devices.
   Background or close the guide during a check and confirm that it stops.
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
   Keep Settings and the GPS guide open across multiple failed Google retries:
   the warnings, controls and scroll positions should remain stable. Verify
   the warning clears only on confirmed recovery and retry timing does not
   change when opening another screen.
6. Verify fresh install/upgrade defaults, persistence of an explicit opt-in,
   reset from Settings and Routing, and that profile import cannot enable it.
7. Test a representative set of Android versions (API 23, 28, 31, 33 and
   current), Google/stock Android, One UI, MIUI/HyperOS, EMUI/MagicOS,
   ColorOS/OxygenOS, Funtouch/OriginOS, and both light/dark and RTL layouts.

Unit tests exercise coordinate validation, parsers, consent gates, lifecycle,
partial-failure isolation, pending Google synchronization/restoration, stale target cleanup and translation coverage. A physical
device/emulator is required to validate the actual Android provider behavior.

References:
- https://developer.android.com/studio/debug/dev-options
- https://developer.android.com/reference/android/location/LocationManager
- https://www.samsung.com/uk/support/mobile-devices/how-do-i-turn-on-the-developer-options-menu-on-my-samsung-galaxy-device/
