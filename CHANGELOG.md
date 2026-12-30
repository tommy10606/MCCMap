# Changelog

## 1.0.6

- Preserve complete map links in player chat and support a public-url override for /mccmap url.

- Find existing Cloudflare tokens in the MCCMap folder, create a private empty token file when missing and check it before ordering a certificate.
- Report certificate failure stages, sanitized exception causes and Cloudflare error codes.

- Clarify the MCCMap web version warning and include hard refresh shortcuts for Windows and Mac.

- Add opt-in trusted reverse proxy support for visitor IP logs, Paper IP bans and per-visitor rate limits.
- Add optional Cloudflare DNS-01 certificate validation and renewal without an inbound HTTP listener. HTTP-01 remains the default.

- List usernames first in WorldGuard owner and member popups, followed by groups and unresolved UUIDs.
- Update the Paper 26.3 API and development bundle to stable build 278.

## 1.0.5

- Resolve offline WorldGuard owner and member names on a single background worker.
  Reuse cached names across regions and prefer current online names.
- Retry missing names at 03:00 server time daily by default. Administrators can
  change the time and interval or select boot-only mode.

## 1.0.4

- Add a confirmed `/mccmap maxrender` command for full renders across loaded worlds. Chat or another command from the requester cancels pending confirmation.

- Restore optional Cave views, default Surface and Cave to disabled, and clean local tiles for disabled views.

- Skip the periodic console summary when every background task is idle.

## 1.0.3

- Show both versions once at startup when the installed MCCMap version is ahead of GitHub Releases.

- Log a short hourly background summary with task names. Detailed counters are available in stats.

- Pause full, update and zoom-out rendering with `/mccmap pause`, inspect it with
  `/mccmap pause status`, and continue with `/mccmap resume`.
- Show command usage for missing arguments and a trailing question mark.

- Send a short, tagged render update every five minutes by default. Keep detailed
  counts in status and stats and remove render time estimates.

- Allow a world’s unversioned PNG tiles to be bound to their original perspective
  for preview and cleanup, correcting duplicated terrain after a resolution change.

- Bundle the WebP codec; store new terrain tiles and convert existing native/preview
  PNG/JPEG tiles to lossless WebP without changing geometry, resolution or age.
  Verify exact pixels and durable output before deleting source files.
- Add restartable low-duty storage maintenance, retired cave/unused hash cleanup,
  safe empty-folder and abandoned-temp cleanup, and net savings/error stats.
- Advance the Paper API/development bundle pin to 26.3 build 273 after checking
  the latest stable release.

- Remove cave views from bundled templates and existing world configurations while
  preserving surviving map resolutions, prefixes and compatible render checkpoints.
  Known retired cave images and empty tile folders are removed by bounded background cleanup.

- Report full-render coverage candidates, existing tiles deferred, missing candidates
  processed, render calls and empty candidates separately. Preserve coverage across
  all supported heights and retain existing render checkpoints.
- Keep periodic progress visible during classification-only and empty-candidate
  work at the existing configured log interval.

## 1.0.2

- Combine routine background-task status into one console line every 30 minutes,
  configurable or disabled independently of manual-render progress and warnings.

- Rate-limit manual-render progress to once per minute by default; add a status
  alias and a configuration option to suppress periodic progress entirely.
- Reclaim verified redundant legacy base/zoom tiles in bounded, restartable batches;
  report cleanup in stats and retain incomplete, active, unknown or unsafe layouts.
- Update the Paper API/development bundle pin to 26.3 build 263 after checking the
  official latest stable release.

## 1.0.1

- Redirect plain HTTP GET/HEAD on the HTTPS map port to the configured HTTPS
  hostname and port, preserving map links and query parameters. Plaintext map
  content remains inaccessible; forwarded headers and URI schemes cannot bypass TLS.
- Keep TLS-only behavior when HTTPS redirects are disabled.
- Keep routine automated-render messages out of the normal console log; expose
  their progress through stats/progress commands while retaining manual updates
  and actionable warnings/errors.
- Correct the HTTPS setup examples to mc.megacitycraft.com.

- Add optional native HTTPS with automatic Let's Encrypt HTTP-01 issuance and
  renewal, private certificate storage, persisted orders/retries, live certificate
  replacement, staging support and certificate status in `/mccmap stats`.

## 1.0.0

- Fill missing native base tiles across selected maps before refreshing pre-existing
  tiles during full renders; checkpoint both passes and defer cleanup safely.

- Reduce occupied-server full/radius rendering to 25% and natural rendering to 10%
  of the original baseline, with a one-worker online limit to reduce CPU bursts.

- Default to balanced stock resolution: flat 8, surface 16 and cave 4 pixels/block.
- Cap browser magnification at 16 displayed pixels/block, independently of storage.
- Resample compatible previous raster layouts in either resolution direction,
  including negative coordinates, with persisted mappings and safe base retirement.

- Separate display previews from renderer input and rebuild affected zoom overviews
  once from native tiles, preserving base tiles and full-render progress.
- Keep previously upgraded PNG terrain on its effective grid instead of stretching
  it using stale low-resolution configuration; map and retire JPEGs independently.

- Restore compatible legacy PNG terrain in versioned tile layouts, including
  same-grid maps and persisted quality-upgrade mappings.
- Composite old terrain beneath partial zoom overviews and preserve old overview
  files until replacement coverage can be established; retire base sources safely.

Initial Paper-only MCCMap fork of Dynmap.

- Target Paper 26.3 build 253 and Java 25.
- Provide anonymous map access with player-only server-to-web chat.
- Integrate WorldGuard regions, WorldBorder/vanilla borders and public EssentialsX warps.
- Use local file storage with usage statistics, caps, disk reserve and private connection logs.
- Support high-detail maps, extended zoom and matching tile/overlay projections.
- Add render percentage/ETA, player-aware pacing and TPS/storage pause controls.
- Resume render queues and scanner positions across restarts.
- Refresh stale tiles after 60 days at 10% baseline speed.
- Fill remaining maps automatically at 25% baseline speed online, yielding to foreground work.
- Respect Paper world clock rates and pause state; default the map view to X=0, Z=0.
- Harden map serving, marker content, filesystem access and skin downloads.

See README.md and the configuration file for settings and commands.
