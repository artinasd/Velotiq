# DNS

[Documentation](README.md) · [Back to Veloce](../README.md)

DNS decides where your traffic really goes, so Veloce treats it as a
first-class setting. Open **Settings → DNS** to configure it.

## Resolver

The main resolver answers queries for everything inside the tunnel.
Default: Cloudflare DNS-over-HTTPS, `https://1.1.1.1/dns-query`. Presets
for Cloudflare, Google and Quad9 are built in, or enter your own plain
IP or `https://` DoH address. Resolver traffic goes through the proxy,
so your provider and ISP do not see your queries.

## Bootstrap DNS

Infrastructure names — above all your **proxy server's own hostname** —
must be resolved before the tunnel exists. The bootstrap resolver
(default `1.1.1.1`) handles only those names, outside the tunnel.

## FakeDNS

Enabled by default, in real VPN mode (the fake IPs need the TUN; it
does not apply to proxy-only mode or disconnected delay tests). Apps
receive fake IP addresses in the core's `198.18.0.0/15` / `fc00::/18`
ranges, and the core maps each fake IP back to its domain when
routing. This keeps domain-based rules (including
[region routing](Region-Routing.md)) accurate even for apps that only
connect by IP. Direct routes and server hostnames still resolve with
real DNS through the direct resolver group.

## Direct DNS

With **Direct DNS** on, your chosen resolver also becomes the direct
resolver: proxy-server hostnames and direct-routed domains are
resolved with it outside the tunnel instead of with the bootstrap
address. Ordinary proxied domains still use the remote resolver
through the proxy — this switch does not send all DNS outside the
VPN. Leave it off unless you have a reason.

Regional domains always use local system DNS when region routing is on —
see [Region Routing](Region-Routing.md#local-dns-for-regional-domains).

## IP strategy

| Option | Meaning |
| --- | --- |
| Prefer IPv4 | Ask for both, prefer IPv4 answers (default) |
| Prefer IPv6 | Ask for both, prefer IPv6 answers |
| IPv4 only | Never return IPv6 |
| IPv6 only | Never return IPv4 |

If some apps fail to load on an IPv6 network, try **IPv4 only**.

## Cache

**Shared DNS cache** shares one cache between the direct and remote
resolvers while FakeDNS and Direct DNS are off. With FakeDNS or
Direct DNS on, the caches are kept separate so a direct answer can
never poison a proxied lookup (and the other way around).
