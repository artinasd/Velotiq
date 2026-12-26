# Velotiq

## Repository and workflow

- Velotiq is a native Android VPN client in Kotlin and Jetpack Compose, forked from Veloce. The current focus is the Android UI. Preserve Veloce's connection reliability, routing, protocol support, and core integration.
- `origin` is `https://github.com/artinasd/Velotiq.git`. `upstream` is `https://github.com/frank-vpl/Veloce.git`. Work on `branded` and keep the fork's `main` available as an upstream mirror.
- The current base is Veloce `v1.0.58` at `8c3d10c`. When asked to sync, fetch upstream tags and merge the chosen release tag or `upstream/main` into `branded`. Inspect the current worktree first and preserve any local changes.
- Keep changes narrowly scoped so upstream merges stay manageable. Treat requests to investigate or plan as read-only when the user asks to hold off on implementation.
- Preserve the GPLv3 license, attribution, and third-party notices. A public release needs corresponding source for the APK and the covered components it bundles. See `LICENSE` and `licenses/README.md`.

## Current product decisions

- New installs and profiles missing appearance settings default to the existing light theme with the existing blue accent. Keep saved appearance choices.
- Home owns the server list. Bottom navigation contains Home, Routing, and Settings. Home has the existing Veloce-style connection dial, a compact status and timer, and a single lazy scroll containing the dashboard and subscription list.
- Keep the dashboard compact. The received/sent counters, selected-server summary card, and routing-region shortcut were removed from Home at the user's request. The Routing tab still provides routing controls.
- Each subscription starts expanded. Its servers form a continuous panel with dividers. Server rows have a selected tint, with no bullet, pencil, or inline Test button. Tap to select and long-press for Edit or Test. The subscription and section controls retain their existing refresh and bulk-test actions.
- Server and subscription names must stay visible with their spelling, non-Latin text, and emoji. Keep this requirement even when optimizing the list.
- Ping is vertically centered on the trailing side of the row. Below 400 ms is green, 400 through 800 ms is yellow, above 800 ms is red, and an unavailable ping reads `n/a`.
- The connect dial is static while idle and connected. With Motion enabled, the spinner makes a roughly one-second turn at the start of connecting, then stays still if the connection takes longer. Motion off keeps it static throughout.
- Remote subscriptions read `profile-title` on import and refresh, including a leading body directive and `base64:` titles. Preserve manually entered titles. Existing hostname-only names can pick up a provider title on refresh. The hostname is the initial fallback when no title is available.
- Connection diagnostics & per-disconnect UI status: keep a bounded local rotating log (`filesDir/connection-log.txt`, 256 KB cap trimmed on newline boundaries) and atomic session state (`filesDir/tunnel-session-state.json`) recording every connect, network handover (`NET_LOST`/`NET_CHANGED`), memory warning (`TRIM_MEMORY`), disconnect reason (manual Home/notification stops, connect cancellations, active server deletion, reconnects, `onRevoke`, core stops, `onDestroy`, `null` intent, launch failures, and Android 11+ `ApplicationExitInfo` silent process kills), without storing credentials, private keys, or browsing destinations. Home shows the latest individual disconnect reason below the dial (red for errors/revocations/unexpected exits, muted for manual disconnects). **Settings → Diagnostics** provides a newest-first `Connection` / `Core stderr` viewer, Copy/Share report, Clear, battery optimization status + App battery settings, and VPN settings (Always-on) shortcut.
- Smart Phantom-Revoke Auto-Recovery (primary survival mechanism, no Always-on required): enabled by default (`Policy.autoRecoverRevoke`, toggleable in **Settings → Tunnel** without reconnecting). Never call `VpnService.prepare()` inside `onRevoke()` before verifying no competing VPN started. Keep the live foreground `TunnelService` running through the settle window (avoiding Android 12–15 `ForegroundServiceStartNotAllowedException`), tear down the revoked TUN/core, wait with screen-aware escalating backoff (`1.2 s → 2 s → 3 s → 4 s → 5 s`, capped at `5 s`; **8 attempts / 90 s** with screen on, **6 attempts / 90 s** with screen off; resets to `1.2 s` after **30 s** of uninterrupted uptime), and wake immediately after the `1.2 s` minimum check when `MainActivity` regains window focus (`onWindowFocusChanged(true)`). Stop cleanly if another VPN is active (`TRANSPORT_VPN`) or VPN consent was cleared (`prepare() != null`). Use calm `"Stabilizing"` / `"Stabilizing connection…"` / `"Stabilizing VPN tunnel…"` wording during recovery (and `"Connection stabilized (auto-recovered)."` once connected).
- Always-on VPN & sticky restart: `android.net.VpnService.SUPPORTS_ALWAYS_ON` is `true` in `AndroidManifest.xml`, `onStartCommand` returns `START_STICKY` with persisted `desiredConnected`, and both `VpnService.SERVICE_INTERFACE` and `intent == null` restarts call `startForeground` immediately before disk/network work. Always-on VPN stays an optional bonus and is never enforced on users.

## Where to look

- `Home.kt` holds the dashboard, dial artwork, timer, connection spinner, `session.problem`/`session.disconnectNote` disconnect notice, and the `"Stabilizing"` status label. `MainActivity.kt` hosts navigation, the connection action, `onWindowFocusChanged` recovery wake-up, and the shared `TwoLines` component.
- `Servers.kt` lays out the subscription groups and rows. `ServerListLabels.kt` prepares display strings and ping eligibility off the UI thread. `VeloceModel.kt` publishes that data alongside the profile, reuses it when only selection or unrelated settings change, passes explicit `StopReason` values, syncs `Tunnel.autoRecoverRevoke`, and recovers unseen errors / `ApplicationExitInfo` on launch.
- `Links.kt` reads subscription title metadata. `Models.kt` persists the source's automatic-name flag and `Policy.autoRecoverRevoke`. `VeloceModel.kt` applies title precedence during import and refresh.
- `ConnectionLog.kt` owns `StopReason`, `RevokeRecoveryGuard`, `LogStore`, `PersistedSessionState`, crash handler chaining, system snapshots, `ApplicationExitInfo` recovery, and `stderr.log` tailing. `ConnectionLogTest.kt` covers its JVM-testable logic.
- `Settings.kt` hosts the `Auto-recover phantom revokes` toggle (under Tunnel), `DiagnosticsCard`, and `ConnectionLogDialog`.
- `TunnelService.kt` implements explicit `StopReason` logging, phantom-revoke recovery, Always-on/sticky restart handling, and `onTaskRemoved`/`onTrimMemory`/`onDestroy` events. `Platform.kt` (`NetMonitor`) logs `NET_LOST`/`NET_CHANGED` interface handovers while active.
- `Core.kt` and the protocol adapters carry connection-sensitive behavior. The user values Veloce's stability. Treat changes to this code as a separate task and verify connection, routing, and cancellation behavior when they are in scope.

## Performance and phone testing

- On the test phone, the debug preview's animated Home drew roughly 110–115 frames per second while idle. The static dial reduced that to zero while disconnected and about one per second for the connected timer.
- Cached labels reduced main-thread CPU work per rendered frame in manual scroll samples. Tail frame times were mixed, so those samples did not establish a consistent scroll improvement.
- The user then installed the R8-optimized ARM64 preview and reported that scrolling felt very smooth. Use the optimized preview for normal phone testing. The user said they no longer need ADB profiling. Resume phone diagnostics only if requested.
- All five ARM64 native core binaries in the optimized preview matched the debug build byte for byte. The VPN session stayed active during the earlier connected scroll checks. Sustained throughput and latency were outside those checks.
- On the Redmi Note 12 (`Xiaomi 23021RAAEG` / `tapas`, Android 15 / SDK 35, `AQ3A.240829.003`), connection diagnostics confirmed phantom `onRevoke()` bursts when opening Xiaomi's Control Center / Quick Settings shade (`otherVpnActive=false`, `consent=intact`), caused by another installed VPN app's `TileService` calling non-read-only `VpnService.prepare()`.
- Smart Phantom-Revoke Recovery survived repeated back-to-back revokes (~216–390 ms core restart, flat ~172 MB PSS / ~295 MB RSS). Screen-aware escalating backoff (`1.2–5 s`, 8 screen-on / 6 screen-off, 30 s clean-uptime reset) plus focus wake-up prevents colliding with prolonged shade sessions (e.g., starting Screen Recorder) while capping worst-case snap-back at ≤ 5 s.
- The test phone also reported `Battery unrestricted: no` and ~295 MB RSS; monitor overnight / screen-off logs before further tuning (e.g., adjusting max attempts or investigating Doze/LMK).
- If lag returns, start with the optimized build and inspect the affected UI path. The exit-location lookup still runs in the service although Home no longer shows it. Any follow-up around that lookup or delay-test concurrency should be evaluated separately from the current UI work.
- Installing a preview update replaces its process and can interrupt an active VPN. Let the user install it themselves or confirm a safe time before installing for them.

## Building on this Windows workstation

- The working clone is `D:\Development\Frontend\React\Projects\Velotiq\Velotiq`. User-facing APKs go in `D:\Development\Frontend\React\Projects\Velotiq\outputs`.
- Android Studio is optional. This workstation has JDK 17 at `C:/Program Files/Java/jdk-17.0.2`, Android SDK 37 at `D:/Android/Sdk`, and cached Gradle 9.7.1. The repository pins Android Gradle Plugin 9.2.0. Keep upstream build pins unless a task calls for changing them.
- The Hiddify AAR (`v6.2.1`) and the Aether/Psiphon/lyrebird (`v2.5.0`) and Tor (`0.4.9.18.1` + `geoip`/`geoip6`) assets are present locally in this clone. If a fresh clone needs them, run `bash build.sh --native-only` (via Git Bash with `SHELLOPTS=igncr` on Windows). Treat downloaded core binaries (`hiddify-core.aar`, `libaether.so`, `libpsiphon.so`, `liblyrebird.so`, `libtor.so`) as build inputs and keep them out of source commits.
- Cached `androidx.*` artifacts on this workstation live under `https://maven.aliyun.com/repository/google`; supply that mirror via an external Gradle init script (outside the tracked repo) for `--offline` builds. Preview release builds use an external init script with AGP 9's `androidComponents.finalizeDsl` to apply the `.velotiqpreview` suffix and `~/.android/debug.keystore` signing on the `release` build type.
- The preview ID is `com.pira.veloce.velotiqpreview`, and the launcher still displays **Veloce**. Use the same preview ID and key (`CN=Android Debug`, SHA-256 `ee6821b1...`) to let Android update the existing preview and retain its profiles. The latest verified ARM64 APK is `outputs/Velotiq-optimized-arm64-preview.apk` (`77.63 MiB`, DEX `3.60 MiB`, `SUPPORTS_ALWAYS_ON=true`, v1+v2 signed).
- The in-app update checker still points to Veloce releases in `Links.kt`. Set the final app identity, signing, update feed, and branding when preparing a public Velotiq release.
- From the repository root, an optimized preview can be built with the following PowerShell commands (pointing `$mirror` and `$preview` at your external init scripts):

```powershell
$env:JAVA_HOME = 'C:/Program Files/Java/jdk-17.0.2'
$env:ANDROID_HOME = 'D:/Android/Sdk'
$gradle = (Get-ChildItem "$env:USERPROFILE/.gradle/wrapper/dists/gradle-9.7.1-bin" -Recurse -Filter gradle.bat | Select-Object -First 1).FullName
$mirror = '<path-to>/velotiq-mirror.init.gradle'
$preview = '<path-to>/velotiq-release-preview.init.gradle'
& $gradle -I $mirror -I $preview --offline --daemon :app:assembleRelease
```

- The ARM64 build lands in `app/build/outputs/apk/release/app-arm64-v8a-release.apk`. Verify its signature, application ID, manifest metadata, and architecture with `build-tools/36.0.0` (`apksigner.bat` and `aapt2.exe`) before copying it to `outputs`.
- Use `:app:testDebugUnitTest :app:compileDebugKotlin` for unit tests and compile checks without producing a new APK (currently **80/80 tests passing**, including `ConnectionLogTest`).
