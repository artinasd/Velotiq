# Universal chaining

Since 1.0.61 every saved config can carry one optional second hop.
The chain is chosen in the config's own add/edit form and saved with
the profile; connecting never asks. **Alone is the default** — a
config with no chain saved connects exactly as before.

## Where to set it

- **Manual add / pencil edit** (every proxy protocol and endpoint):
  the **Chain** select box at the bottom of the form.
- **VPN endpoint form** (WireGuard, OpenConnect, OpenVPN, IKEv2,
  SSTP, MASQUE, Tailscale): the same Chain select box.
- **Aether form**: the same Chain select box.
- **Psiphon / Tor forms**: their existing chain-direction select
  box, whose partner picker now also accepts the other special
  profiles (Tor for Psiphon server chains; Psiphon and Aether for
  Tor server-after, Psiphon for Tor-after).

## Directions

- **Alone (default)** — this config only.
- **This config after the other** — traffic goes through the other
  config first and exits through this config.
- **This config before the other** — traffic goes through this
  config first and exits through the other config.

The other config can be any saved config that runs alone: every
proxy protocol, every endpoint, and Aether, Psiphon and Tor
profiles. It cannot be the config itself, a native full config, a
selector/urltest/direct/block/dns entry, or a config that already
has a chain — chains are exactly two hops.

## How it runs

- Server ↔ server and server ↔ Tor use sing-box detours; the
  selected config's tag always resolves to the exit hop.
- A Psiphon first hop runs the Psiphon child process (loopback
  SOCKS5); Psiphon as the exit uses the core's Psiphon outbound
  detouring through the first hop.
- An Aether first hop runs the Aether child process; Aether as the
  exit dials its WARP gateway through the first hop with the
  Aether core's `--upstream` option (the core starts first and
  opens a loopback SOCKS inbound for it). Psiphon ↔ Aether keeps
  using the Aether core's internal Psiphon modes.
- Editing the selected config or its chain partner while connected
  reconnects with the new settings.

## Limits

- Aether cannot chain with another Aether profile; use its Gool or
  MASQUE-in-MASQUE protocol for nested WARP hops.
- When Aether is the exit after another hop, its protocol must be
  MASQUE-family (MASQUE, Gool or MASQUE-in-MASQUE). WireGuard and
  classic Gool need UDP to reach WARP and cannot dial through the
  first hop; the form explains this instead of saving a broken
  chain.
- A config that already carries its own imported `detour` is never
  silently re-detoured: saving a chain on it (or using it as the
  exit hop) is refused with the reason. Remove the detour in JSON
  first if you want the chain.
- Delay tests: a chained config is tested on its own through the
  real two hops (URL test), never inside the bulk warm core, so
  bulk testing is unaffected. Chains involving Tor have no delay
  test, exactly like Tor profiles. While connected, only the
  selected chain and a plain server-after-server chain can be
  measured; other chains ask for a disconnect first.
- Psiphon and Aether child-process hops need arm64-v8a, armeabi-v7a
  or x86_64; there is no 32-bit x86 child binary. Psiphon carries
  TCP; UDP may not pass through it.
