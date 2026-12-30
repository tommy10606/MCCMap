# Web connection logging and native overlays

Trusted proxy support is available in MCCMap 1.0.6.

## Optional connection log

In plugins/MCCMap/configuration.txt, set:

```yaml
webserver-connection-log:
  enabled: true
  timezone: system
  max-file-size-mb: 10
  retained-files: 5
```

Restart MCCMap/Paper after changing these settings. Logging is disabled by default.
The default timezone is `system`, meaning Java's host/JVM default (normally the
operating-system timezone; container TZ or -Duser.timezone may override it).
To override it only for this log, use an IANA zone such as `America/New_York`,
`Europe/London`, or `Asia/Tokyo`, or use `UTC`. Region timezones follow daylight
saving automatically. Every timestamp includes its UTC offset so repeated local
times during daylight-saving transitions are distinguishable. Existing log lines
are not rewritten when settings change. Invalid timezone settings produce a fixed
warning and fall back to the host timezone without stopping logging or the map.
It records each accepted TCP connection once, including its source port:

```text
2026-11-07T09:00:00-05:00 CONNECT 192.0.2.10:54321
2026-11-07T09:00:01-05:00 CONNECT [2001:db8:0:0:0:0:0:10]:54322
```

The file is plugins/MCCMap/logs/web-connections.log. Rotated files use
web-connections.1.log, web-connections.2.log, and so on. retained-files is the
number of backups in addition to the active file. File-size settings are clamped
to 1–100 MiB through the normal configuration; backup counts are clamped to 1–20.
CONNECT records use only generated date/time stamps with a numeric UTC offset, a fixed event name, an IP constructed from
socket address bytes, and an integer port. No DNS lookup or remote hostname,
request URL, header, cookie, user agent, forwarding header, or chat text is logged.
This prevents request strings from adding log lines, terminal controls, HTML,
interpolation expressions, or executable text to this log.

Files have owner-only read/write permissions on POSIX hosts, and the log directory
has owner-only access. Symlink file targets are refused; hardlink targets are also refused where the
filesystem exposes link counts. The path is
fixed outside the web directory; unsafe/public log locations are refused, and
connection-log filenames are blocked by the HTTP filter as an additional safeguard.
Do not move logs into a separately hosted public website. Windows access also
depends on the service account's filesystem ACLs.

A bounded queue keeps disk work off server/network threads. Under overload,
records may be dropped and an aggregate DROPPED count is written. Rotation bounds
normal retention. An I/O failure stops logging with a warning and does not stop
the map. Logging failure is not silent proof that no connections occurred.

## Trusted reverse proxies

By default MCCMap ignores all forwarded IP headers. When Nginx on the same
host is the only proxy, add or edit this top-level section of
`plugins/MCCMap/configuration.txt` and restart Paper.

```yaml
reverse-proxy:
  enabled: true
  trusted-proxies:
    - "127.0.0.1"
    - "::1"
  client-ip-header: "CF-Connecting-IP"
  requests-per-second: 120
```

Trust only the immediate peer that opens the TCP connection to MCCMap.
Use exact IPv4 or IPv6 addresses or narrow CIDRs. An empty or invalid list
disables proxy handling. Avoid trusting shared networks. Any process able
to connect from a trusted address can supply a visitor IP. Restrict backend
access to the proxy. For a local Nginx backend, use `webserver-bindaddress:
127.0.0.1` if no other hosts need to reach MCCMap directly.

### Cloudflare through Nginx

Configure Nginx [real IP handling](https://nginx.org/en/docs/http/ngx_http_realip_module.html)
to trust only [Cloudflare's current source networks](https://www.cloudflare.com/ips/)
using `set_real_ip_from` for each network and `real_ip_header CF-Connecting-IP;`.
Keep those networks updated. Inside the map's existing proxy location, overwrite
the outgoing header with the verified address.

```nginx
proxy_set_header CF-Connecting-IP $remote_addr;
```

Do not relay a raw incoming header. Without the real IP configuration,
Nginx sees the Cloudflare edge address. With direct clients and no Cloudflare,
the same overwrite works with the normal Nginx peer address. If Cloudflare
connects directly to MCCMap, trust its published ranges instead of loopback.
For another proxy you may choose a different single-IP header, such as
`X-Real-IP`, with the same overwrite rule.

MCCMap accepts one numeric address per request. Missing headers, duplicate
headers, comma-separated lists, ports, hostnames and invalid addresses fall
back to the TCP peer. Paper IP bans apply when `check-banned-ips` is enabled.
The visitor limit allows 120 requests/second with a burst of 240 by default
in proxy mode. A rejected request returns HTTP 429 with a one-second retry
hint. Set `requests-per-second` to 0 to disable this limit. The global
`max-open-connections` limit remains a TCP connection cap.

Enable `webserver-connection-log.enabled` separately to verify the result.
CONNECT still identifies the actual TCP peer and source port. In proxy mode,
VISITOR records show a numeric IP on a map request, at most once per minute
per cached address. A single persistent proxy connection can serve multiple
visitors. The plugin tracks up to 16,384 recently used addresses in memory.
Check that VISITOR shows your public IP when opening the map through Nginx.
If every visitor shares the proxy address, check the header overwrite and
the trusted peer list before relying on bans or rate limits.

## Native WorldGuard layer

Install compatible WorldGuard and WorldEdit plugins; no Dynmap-WorldGuard/map
add-on is needed. This build targets WorldGuard 7.0.21 and WorldEdit 7.4.6. Neither
plugin is bundled in MCCMap. MCCMap also starts normally when either plugin is absent or disabled. Both must
be running before the overlay accesses their APIs. If either stops while MCCMap
is running, its region markers are cleared at the next refresh and the layer stays
offline. Restart/reload MCCMap after enabling previously absent dependencies.

```yaml
worldguard-regions:
  enabled: true
  refresh-interval-seconds: 10
  # Failed offline player name lookups. Use boot-only to turn off scheduled retries.
  name-retry-mode: scheduled
  name-retry-time: "03:00"
  name-retry-interval-hours: 24
```

The native WorldGuard Regions layer is enabled by default when WorldGuard is
available. It displays cuboid and polygonal physical regions for enabled map
worlds, with their names, Y ranges, and priority. The global region has no finite
outline and is omitted. Owners and members each list usernames alphabetically first, followed by groups and unresolved UUIDs. MCCMap caches names for referenced players
and reads last-known names from local player data on a background worker.
Unknown players display as UUIDs until a name is available on a subsequent refresh.
Online names take precedence. The first refresh after startup or plugin reload
checks referenced names, and newly referenced UUIDs get an initial lookup.
For existing installs, add the three name-retry settings above to the existing
worldguard-regions section to override the defaults. Restart or reload to apply.

- `scheduled` retries missing names on the first overlay refresh at or after
  03:00 server local time by default. Use quoted 24-hour HH:mm and a positive
  whole number of hours. For example, "04:15" with 12 hours runs at 04:15 and 16:15.
  The interval follows local time, anchored to the configured time on January 1,
  1970. A skipped time runs when clocks advance, and a repeated time runs once.
- `boot-only` skips scheduled retries until the next startup or plugin reload.
  Online names still update on the normal overlay refresh.

Labels are treated as text and generated popup descriptions are HTML-escaped and
sanitized. MCCMap reads region data on the server thread and does not change
WorldGuard's regions or protection rules.

Region creation, geometry/height/priority changes, deletion and unloaded worlds
are reflected by periodic refresh. Generated markers are not persisted as manual
markers. Use the root enabled option to disable the integration. Marker components
and the website's marker layer must remain enabled to display overlays.

## Dedicated WorldBorder plugin compatibility

The default source prefers the dedicated WorldBorder plugin and automatically
uses Minecraft/Paper's built-in border when that plugin is absent or disabled. The repository https://github.com/PryPurity/WorldBorder was inspected
as an API reference only. No WorldBorder implementation, protection logic, JAR,
source, or build dependency is copied, bundled, modified or distributed with MCCMap.

```yaml
world-border:
  source: worldborder
  refresh-interval-seconds: 5
```

MCCMap reads only the running plugin's public getWorldBorder(worldName) and border
getters: center X/Z, radius X/Z and nullable per-world shape. A null shape follows
the plugin's public global ShapeRound setting. Rectangles use their exact configured
bounds; circles/ellipses retain both radii in circle markers. Borders appear on the
native World Border layer, which updates after changes/removal. Per-world showborder
settings are respected. MCCMap does not set borders, change enforcement, save the
provider's configuration, or require the provider's existing Dynmap connector.

When WorldBorder is absent or disabled, the same layer displays Minecraft/Paper's
built-in square border for each mapped world. Provider availability is checked on
each refresh, so enabling or disabling the provider switches sources automatically.
When WorldBorder is enabled but has no border for a world, returns invalid geometry,
or exposes an incompatible API, the corresponding outline stays offline.
MCCMap never changes either provider's borders, and the map continues running.
The provider's own Dynmap connector looks up a plugin named dynmap; this native
read-only adapter avoids relying on that lookup after MCCMap's rename.

Tests cover the inspected API contract using independently authored fixtures,
including the public getter signatures. The actual third-party plugin was not
installed, built or executed as part of this compatibility work. Compatibility with
its public interface is verified; the provider's own compatibility with your Paper
version remains outside this adapter's control.

## Optional native Paper border

To display Paper's built-in square border instead, explicitly select:

```yaml
world-border:
  source: vanilla
```

Use source: disabled to turn off both native border sources. With vanilla selected,
the marker component's showworldborder and each world's showborder flags control the
outline. Missing/invalid native border data is skipped safely. The outline follows
Paper's center, size and absolute limits, including large and one-block borders.
A separate border add-on is not needed for the vanilla source.

Per-world visibility can be changed while renders are paused:

```text
/mccmap pause all
/mccmapconfig worldset world showborder:true
/mccmap pause none
```

Use showborder:false to hide a world's outline. Marker components and the client
marker layer must remain enabled to display overlays.
