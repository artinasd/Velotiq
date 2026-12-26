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

## Where to look

- `Home.kt` holds the dashboard, dial artwork, timer, and connection spinner. `MainActivity.kt` hosts navigation, the connection action, and the shared `TwoLines` component.
- `Servers.kt` lays out the subscription groups and rows. `ServerListLabels.kt` prepares display strings and ping eligibility off the UI thread. `VeloceModel.kt` publishes that data alongside the profile and reuses it when only selection or unrelated settings change.
- `Links.kt` reads subscription title metadata. `Models.kt` persists the source's automatic-name flag. `VeloceModel.kt` applies title precedence during import and refresh.
- `TunnelService.kt`, `Core.kt`, and the protocol adapters carry connection-sensitive behavior. The user values Veloce's stability. Treat changes to this code as a separate task and verify connection, routing, and cancellation behavior when they are in scope.

## Performance and phone testing

- On the test phone, the debug preview's animated Home drew roughly 110–115 frames per second while idle. The static dial reduced that to zero while disconnected and about one per second for the connected timer.
- Cached labels reduced main-thread CPU work per rendered frame in manual scroll samples. Tail frame times were mixed, so those samples did not establish a consistent scroll improvement.
- The user then installed the R8-optimized ARM64 preview and reported that scrolling felt very smooth. Use the optimized preview for normal phone testing. The user said they no longer need ADB profiling. Resume phone diagnostics only if requested.
- All five ARM64 native core binaries in the optimized preview matched the debug build byte for byte. The VPN session stayed active during the earlier connected scroll checks. Sustained throughput and latency were outside those checks.
- If lag returns, start with the optimized build and inspect the affected UI path. The exit-location lookup still runs in the service although Home no longer shows it. Any follow-up around that lookup or delay-test concurrency should be evaluated separately from the current UI work.
- Installing a preview update replaces its process and can interrupt an active VPN. Let the user install it themselves or confirm a safe time before installing for them.

## Building on this Windows workstation

- The working clone is `work/Velotiq` under the Codex task folder. The workspace's `work` directory also contains temporary build helpers. User-facing APKs go in the workspace's `outputs` directory.
- Android Studio is optional. This workstation has JDK 17 at `C:/Program Files/Java/jdk-17.0.2`, Android SDK 37 at `D:/Android/Sdk`, and cached Gradle 9.7.1. The repository pins Android Gradle Plugin 9.2.0. Keep upstream build pins unless a task calls for changing them.
- The Hiddify AAR and the Aether, Psiphon, lyrebird, and Tor assets are present locally. If a fresh clone needs them, the upstream entry point is `bash build.sh --native-only`. Treat downloaded core binaries as build inputs and keep them out of source commits.
- The local init script `../velotiq-mirror.init.gradle` supplies the dependency mirror used on this PC. `../velotiq-release-preview.init.gradle` sets the release preview app ID suffix, uses the local debug key for install compatibility, and adds a shell-profileable manifest overlay from `../velotiq-profileable.xml`. These helpers are outside the tracked repository. They are for preview builds.
- The preview ID is `com.pira.veloce.velotiqpreview`, and the launcher still displays **Veloce**. Use the same preview ID and key to let Android update the existing preview and retain its profiles. The optimized ARM64 APK verified on this workstation is `outputs/Velotiq-optimized-arm64-preview.apk`. Its DEX is about 3.5 MiB, down from about 62.1 MiB in the debug preview.
- The in-app update checker still points to Veloce releases in `Links.kt`. Set the final app identity, signing, update feed, and branding when preparing a public Velotiq release.
- From the repository root, an optimized preview can be built with the following PowerShell commands. The first release build needed a network-enabled run to fetch the release lint tool. Both dependency sets are now cached on this workstation.

```powershell
$env:JAVA_HOME = 'C:/Program Files/Java/jdk-17.0.2'
$env:ANDROID_HOME = 'D:/Android/Sdk'
$gradle = (Get-ChildItem "$env:USERPROFILE/.gradle/wrapper/dists/gradle-9.7.1-bin" -Recurse -Filter gradle.bat | Select-Object -First 1).FullName
$mirror = (Resolve-Path ../velotiq-mirror.init.gradle).Path
$preview = (Resolve-Path ../velotiq-release-preview.init.gradle).Path
& $gradle -I $mirror -I $preview --offline --daemon :app:assembleRelease
```

- The ARM64 build lands in `app/build/outputs/apk/release/app-arm64-v8a-release.apk`. Verify its signature, application ID, and architecture before copying it to `outputs`. The workspace's `../verify-velotiq-release-preview.ps1` has the previous verification commands and is run from the task folder.
- Use `:app:testDebugUnitTest` for the unit suite or `:app:compileDebugKotlin` for a compile-only check. They can run without producing a new APK. If a debug APK is needed, the separate `../velotiq-preview.init.gradle` supplies the same preview package suffix for `:app:assembleDebug`.
