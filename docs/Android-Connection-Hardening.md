# Android connection hardening and diagnostics

Base: Veloce main, commit `963e8671088496b1417dcc8908c10ed8a2c840e8`
(1.0.59). Core remains pinned to Hiddify Core v6.2.1. No signing/version or
native dependency upgrades were made.

## Changes

- The foreground service promotes itself before any encrypted profile read,
  eliminates the polling reconnect thread, serializes native startup and
  teardown, keeps the service alive during a deliberate reconnect, and only
  publishes ON when the local proxy and (in VPN mode) Android TUN are ready.
- Native background-core tests and VPN startup/teardown share the same
  ownership lock. Cancellation invalidates delayed callbacks and does not
  stop/close the singleton on the main thread. The selected server is
  reasserted in the startup worker, not a detached retry thread.
- The network monitor requests physical (NOT_VPN) networks, rejects VPN
  interfaces as bootstrap DNS networks, coalesces interface callbacks, and
  unregisters after the connection is stopped. IPv4-only TUNs no longer
  get a fallback IPv6 default route. A missing allow-listed package never
  accidentally turns an only-selected-apps policy into all apps.
- Startup no longer uses the debug Go GC/efence property assignments.
  Background warm-up is skipped on devices reported low-RAM, below 4 GiB
  physical memory, or with more than 200 nodes; explicit Real Delay testing
  is still available. Core RPC clients are reused. The default MTU is now
  1500 for new profiles; previously saved MTUs remain unchanged.
- The Home halo, spinner, geometry, animation durations, and motion switch
  remain. Animation state is read in Canvas drawing, not composition;
  the strand Paths/brush and tick directions are reused.
- Double-tap or long-press the Home app logo/name to view connection logs.
  The native LogListener stream adheres to the Core log level setting.
  Off disables the app's log collection (native fatal is the quiet valid
  level); panic uses fatal. The ring stores at most 400 messages in RAM,
  each capped at 2048 characters. Nothing is automatically copied or shared.
  Clear, Copy, toolbar Back and Android Back are available.
- Config input label is JSON. The schema editor offers common ordered ALPN
  presets and custom ALPN; transport headers are editable as key/value rows
  (existing string or array-valued headers are preserved), and the native
  TLS insecure boolean uses an allowInsecure toggle (off by default).
  Verification is disabled only if the user explicitly turns it on.

## DNS behavior and boundaries

The Hiddify 6.2.1 builder is still responsible for actual DNS transport,
DNS hijacking, FakeIP allocation and direct/proxy routing. Veloce sends its
real option names: remote-dns-address, direct-dns-address, enable-fake-dns,
and independent-dns-cache. See:

- https://github.com/hiddify/hiddify-core/blob/v6.2.1/v2/config/dns.go
- https://github.com/hiddify/hiddify-core/blob/v6.2.1/v2/config/builder.go
- https://github.com/hiddify/hiddify-core/blob/v6.2.1/v2/config/tun_options.go

Direct routes and infrastructure/server hostname lookups use the direct
DNS group, not FakeIP. With Direct DNS enabled, the chosen resolver address
also becomes the direct resolver; otherwise the bootstrap/direct address
is used. Ordinary proxied domains use the remote DNS group. The special
explicit address local uses Android's physical-network resolver. A remote
resolver explicitly set to local is not a private tunneled DNS resolver.
FakeDNS is enabled only in real VPN mode, not for disconnected test cores or
proxy-only mode, because the allocated IPs require a TUN. The core's fake
ranges are 198.18.0.0/15 and fc00::/18; the native cache persists mapping
records across reconnects. Direct and remote caches are isolated when
FakeDNS or Direct DNS is enabled. The old "Disable DNS cache" label incorrectly
described independent-dns-cache; it is now labeled Shared DNS cache.

After native startup, the app inspects the generated current-config.json
(where available and at most 8 MiB), logging structural warnings for missing
direct/remote resolver groups, default direct resolver, FakeIP server/rule,
mapping cache and DNS hijack. This check is not a packet capture and does
not prove actual DNS responses or eliminate all possible DNS leaks.
Config imports keep their existing parser semantics (server and dependencies);
the UI no longer promises arbitrary full-config DNS/route precedence.

## Validation

- Verified all 113 original files against the GitHub blob SHA before editing.
- Existing standalone ParallelDelayRunnerCheck passed on JVM: 47 distinct
  results, concurrency bounds of 32 and 5, socket cancellation, restart,
  no stale results, and 3000 distinct source routes.
- Added ConnectionHardeningTest (DNS option combinations/effective structure,
  ALPN ordering, headers round-trip, duplicate/CRLF rejection, and log filtering/bounds).
- `git diff --check` and shell script syntax validated.
- Gradle, Android SDK/NDK, emulator and native AAR were not available in
  the editing environment. New Kotlin tests and APK build are NOT verified.
  The original repo downloads Hiddify/Aether/Psiphon/Tor native libraries;
  they are not checked into git and are not bundled in this source ZIP.
  The repository's existing build.sh and GitHub Actions build workflow are
  included unchanged. Build with JDK 17, Gradle 9.4.1, Android SDK 37 and
  NDK 28.2.13676358 (as in the existing workflow):

  ```bash
  bash build.sh
  # or after fetching dependencies with bash build.sh --native-only:
  gradle --no-daemon :app:testDebugUnitTest :app:assembleDebug
  ```

## Device acceptance checklist (not yet run)

Use the actual affected Xiaomi/Redmi/Poco/HyperOS/MIUI device and another
Android device. Log level Info/Debug helps track startup and Core errors.

1. Cold-start, connect/disconnect ten times, and cancel rapidly during
   STARTING. Verify Android shows the VPN notification and the tunnel stays
   up. Switch selected server and change DNS settings while connected;
   check that reconnect succeeds, that no old Core stops the new one and
   the chosen server matches. Test while URL delay is running and immediately
   after stopping a delay test.
2. Lock the screen, background the app and clear it from Recents, then wait,
   reconnect Wi-Fi and switch Wi-Fi/mobile data. Confirm the foreground
   notification remains and traffic resumes; intentionally revoke VPN from
   Android Settings to confirm cleanup without silent restart.
3. For older saved MTU=9000 settings, compare MTU 1500 (then 1280 where
   needed) with the old value. Existing selections are not silently changed.
   If MIUI/HyperOS kills the entire process, Android/firmware battery
   management can override even a correct foreground service. Test with
   the device's per-app battery optimization set to No restrictions and
   autostart/background permissions if available. No guarantee against OS
   force-stop, permission revocation, or vendor process kills is made.
4. In all-app VPN mode (include the test terminal), enable FakeDNS. Use a
   DNS client on the device to send A/AAAA queries for a proxied test
   domain via port 53: expect virtual ranges as applicable; a subsequent
   connection to that domain must reach its real destination through the
   chosen proxy. Test non-A/AAAA requests and reconnect with the same IP.
   Add a direct routing rule for a controlled domain: expect real DNS.
5. Turn FakeDNS off and repeat; expect real addresses. Use a resolver you
   control for the direct address and inspect its query logs to verify
   infrastructure/direct names come from the physical network while normal
   proxied names use the remote group. Test over Wi-Fi and mobile data.
6. Double-tap the Home title/logo, confirm warning/info/debug filtering,
   Clear, Copy, Back and no continuous UI work when the page is closed.
   Add/edit WS/HTTP/HTTPUpgrade/XHTTP headers, ALPN combinations and
   allowInsecure; save, reopen, inspect JSON and test compatible endpoints.
7. Test Proxy mode, Aether, Psiphon, Tor, endpoint profiles, LAN sharing
   and split tunneling to catch regressions before release.

Do not upload detailed logs publicly; inspect/redact destination names and
credentials first. Leave allowInsecure off unless the user intentionally
accepts the certificate-verification risk.
