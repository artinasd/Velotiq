# Privacy Policy

Veloce is a VPN client. It does not run servers, collect analytics, or
track you.

## What stays on your device

- Your profiles, subscriptions, server links and settings are stored only
  on your device, in an encrypted vault.
- GPS Spoofing opt-in and framework/Google mock-mode recovery markers stay in separate local device settings. They are never imported with profiles.
- Nothing is uploaded to the developer. There is no account, no telemetry,
  no crash reporting and no advertising SDK.

## Network traffic

- When connected, your traffic goes through the server **you** chose.
  That server's operator can see connection metadata the same way any VPN
  provider can. Choose providers you trust.
- Subscription updates and delay tests contact only the URLs and servers
  in your own profiles.
- DNS queries go to the resolver in your settings (default Cloudflare
  `1.1.1.1` over HTTPS, through the tunnel). Regional domains (Iran,
  China, Russia, Afghanistan, Indonesia, Turkey, Brazil, Other) use your
  system DNS directly when region routing is enabled.
- The existing VPN-exit IP geolocation lookup contacts ipwho.is and freeipapi.com through the active connection. GPS Spoofing uses the approximate coordinates returned by these services. Mock injection itself does not read the phone’s location.
- On devices with Google Play Services, the optional GPS Spoofing feature
  also uses the local Google Fused Location mock API. Veloce sends only the
  synthetic exit coordinates for mock injection. The optional foreground
  location check in the GPS guide requests a fresh location from Google Play
  Services (or Android when Google Play Services is absent) to compare it
  locally with the VPN exit. If spoofing fails, that check may receive a real
  location. Veloce does not store, log or upload the sampled coordinates.
  Google Play Services remains a separate device service governed by Google's
  own terms and privacy practices.
- The app checks GitHub for new releases only when you use the update
  check.

## Permissions

- **VPN permission** — required to create the tunnel.
- **Notifications** — shows the ongoing connection notification.
- **Mock location app** (optional) — requires the user to select Veloce in Android Developer options. Sends synthetic fixes only with explicit opt-in and an active VPN; does not read real location.
- **Location permission** (optional) — approximate or precise location while
  using the app, requested from the GPS setup guide for a user-initiated check.
  No background location permission or continuous real-location tracking.
- No contacts, storage or microphone access.

## Contact

Questions: Hossein Pira — Telegram [@h3dev](https://t.me/h3dev) ·
h3dev.pira@gmail.com
