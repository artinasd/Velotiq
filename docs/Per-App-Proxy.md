# Per-App Proxy

[Documentation](README.md) · [Back to Veloce](../README.md)

Per-app proxy (split tunneling) decides which apps use the VPN. Open
**Routing → App selection → Configure apps**.

| Mode | Behavior |
| --- | --- |
| **All** | Every eligible app uses the tunnel. Veloce itself stays outside so it can reach your provider. |
| **Exclude** | Selected apps bypass the VPN and connect directly; everything else uses the tunnel. |
| **Only** | Only the selected apps use the VPN; everything else connects directly. |

Typical uses:

- **Exclude** banking and local apps that refuse foreign IPs, while the
  rest of the phone stays protected.
- **Only** send a browser or a single app through the tunnel and keep
  everything else on your normal connection for speed.

## The app list

The list shows every launchable app with its **real icon**, name and
package name, so apps are easy to recognize. Use the search field to
find an app by name or package, tap to select or deselect, and watch the
selected counter at the top. **Clear** removes the whole selection.

Apps that were selected but later uninstalled stay listed as
"Unavailable app" so you can remove them cleanly.

## Export / Import from clipboard

**Export to clipboard** copies the current mode and selection, and
**Import from clipboard** restores them — for a backup before
reinstalling, or to move the same list to another phone. Import
replaces the selection on screen; nothing is stored until you tap
**Save**.

The clipboard format is the one v2rayNG and the other V2Ray clients
use, so a list copied there imports into Veloce and the other way
round:

```text
true
com.example.bank
org.example.browser
```

The first line is the bypass flag: `true` means the listed apps
bypass the VPN (Exclude mode), `false` means only the listed apps
use the VPN (Only mode). One package name follows per line. Veloce's
All mode exports `all` as the first line instead; other clients skip
that unknown line and still read the packages.

Import is forgiving: a missing first line keeps the current mode
(or switches All to Only), packages may be separated by new lines,
commas, semicolons or spaces, a JSON array of package names works,
and duplicates or anything that is not a package name are dropped.
Veloce itself is never imported — it always stays outside the
tunnel. Apps that are not installed yet stay listed as
"Unavailable app" and become active once installed.

## Notes

- Changes apply on the next connection; if you are connected, reconnect
  to apply a new selection.
- In **Only** mode at least one app must be selected before saving.
- Android itself decides which system components can enter a VPN; a few
  system services always stay outside.
