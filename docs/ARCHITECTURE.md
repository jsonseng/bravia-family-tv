# Architecture and recovery

[English guide](../README.md) · [中文指南](../README.zh-CN.md) · [Package audit](PACKAGE_AUDIT_GUIDE.md)

## Following a remote key

`MainActivity` handles HOME and Leanback launches. Its Compose navigation stack owns the current hub, detail page, player and Settings. Up moves from the three dock tiles through any local previews to Settings. Down opens the library shelves when there are synced videos. Holding OK for three seconds unlocks Settings. The opening release is consumed so it cannot activate the first action accidentally.

`RemoteShortcutAccessibilityService` filters configured color keys and their matching releases. It does not retrieve window contents. Unmapped keys, HOME, Back, volume and the D-pad remain available to Android. Firmware may consume a key before the service sees it.

`HdmiInputSwitcher` enumerates live top-level HDMI passthrough inputs via [TvInputManager](https://developer.android.com/reference/android/media/tv/TvInputManager). An explicit selection must still be present. Automatic selection looks for a port number in HDMI labels or the descriptive ID suffix. A unique Sony external input breaks ties. Hardware handles are opaque. Use the console to choose the input if labels are unavailable or ambiguous.

The preferred launch uses a passthrough channel URI. A configured Sony local control key enables a loopback JSON-RPC fallback if the launch fails. The configured physical port must match the chosen input. Cold boot and optional standby wake are separate events. HOME cancels a pending switch. Launch restrictions and CEC behavior vary by firmware.

## From a cloud folder to a frame

1. The TV manages Quark QR authorization, polls until completion or timeout and verifies access. Closing Settings cancels the session. The mobile page only needs to read the current state.
2. `MediaSyncRepository` allows one scan per channel. Opera and cinema can scan their bound roots concurrently. A successful scan replaces only that channel’s Room entries in one transaction. A failed scan keeps the previous index. An opera scan leaves cinema enrichment alone. History, opera overrides and movie metadata use separate tables.
3. Playback normally tries the original first, with short-lived reuse as described below. Some legacy formats start in cloud mode. The Quark client restricts cookies to trusted hosts. On media HTTP 401, 403 or 410 the player can refresh a link twice while retaining position. If the original fails during lookup, preparation or playback, or no track of a present audio or video type is supported, the player switches to cloud mode. Matching SRT, ASS and VTT siblings can accompany a video.
4. The player sends `supports=fmp4,m3u8` to `file/v2/play`. Error 21002 can arrive in an HTTP 400 body or in the JSON envelope. A single cancellable job waits three seconds between retries, up to eight times. OK on the retry button ends the current delay. Leaving cancels the delay or the in-flight play request. An exhausted wait offers a fresh attempt.
5. The parser skips inaccessible, unfinished and missing streams. After any explicitly selected tier, it ranks 4K, 2K, super, high, normal and low. Within a tier it prefers a recognized MP4 family container, then HLS, then an unknown container. Media3 receives the M3U8 MIME type only for identified playlists. Both manual and automatic selection can recover with a same-tier alternative. Automatic selection can also step down.
6. Each preparation clears the old video size. The ready badge uses Media3 video dimensions with a single selected video track as fallback. Its resolution class uses either dimension to accommodate wide pictures. The player screen owns the speed above the episode key and applies it on every media change. Leaving the screen discards the speed.
7. The player saves positions in milliseconds during playback and on pause or exit. Large files stream directly to the device. Coil downsamples images, and a separate client strips authorization and cookies from public artwork requests and CDN redirects. Only direct HTTPS GETs to the drive's three video still endpoints matching the current index can use the scoped drive session. Their disk cache is disabled. The home shelf uses only synced videos. The existing thumbnail column stores ordered HTTPS alternatives separated by newlines, so older single-URL rows remain usable. Folder previews use visible descendant videos.

## Startup and cache lifetime

- One focused card or the current detail page may own a silent player after 350 ms. A click for the same file revision and resume position takes over its request, extractor, decoder and buffers. A different selection, leaving the screen or 45 seconds of inactivity releases the parked player. It cannot write viewing history. HLS preparation waits for confirmation after resolving the link.
- The Media3 data source limits speculative network reads to a leading MP4 index (up to 18 MiB) plus 4 MiB. It uses the server's index size or reads the initial box headers. The loader waits at the limit until confirmation or cancellation. A paused preview can decode its first frame to a detached surface before the real view takes over. When decoding is unfinished at handoff, playback waits for a visible frame with a four-second fallback for renderers that need a running clock. Media3 chooses the correct Range for the resume position. The first request can include the entire index even if only a few seconds of samples are needed.
- A private SimpleCache in `cacheDir/media_cache` stores progressive spans with a 192 MiB LRU and 2 MiB fragments. At startup, less than 384 MiB free disables caching. The key includes a hashed login namespace, file ID, update timestamp or size, rendition, container and variant metadata. A successful login or account loss rotates the namespace and schedules cleanup. HLS, subtitle URLs and media without a version or size bypass disk caching. URLs and redirect targets are excluded from cache keys and persistent redirect metadata. Eviction, changed revisions and OS cache reclamation can cause a miss.
- In-memory links use a bounded six-minute cache with shared requests, cancellation of the last waiter and invalidation on expired media responses. Only HTTP 400 plus drive code 23018 can suppress automatic original checks for 24 hours in the running process. A manual check always contacts the drive before changing the current item. Container ranking stays unchanged.
- Sibling subtitles are indexed by channel and parent folder. Resolution overlaps the video lookup with a 1.2-second budget. Silent library scans yield between directory requests while a selected video starts. Media3 uses a 750 ms start target, 2 s after a stall, 6–15 s loading targets and a 12 MiB allocator target. These values are media durations or targets, not guaranteed wall-clock times. The loading indicator fades in after 250 ms. On Sony BRAVIA 4K VH22 the player avoids requesting a display mode change because observed 50 Hz transitions retained 60 Hz release timing. This leaves system settings and source timestamps unchanged.

### Cache diagnostics

TV diagnostics and the paired console use the same application-level cache operations. The TV reads the snapshot on entry and every three seconds while the panel is visible. The paired `/api/state` response adds `mediaCacheUsedBytes`, `mediaCacheLimitBytes`, `storageAvailableBytes` and `mediaCacheBypassed`. The last field records the low-storage decision made at initialization. Current partition capacity comes from `StatFs`. Values use binary multiples with short unit labels on screen.

The same-origin paired `POST /api/cache/clear` returns those four fields and `freedBytes`. A mutex serializes reads and clears on the I/O dispatcher. The player owner checks for active playback on Main, cancels focus work, releases the silent player and clears both the link and refusal caches. New disk opens bypass the cache until existing loaders finish closing. If they fail to drain within eight seconds the operation fails without removing spans. A live cache uses `cacheSpace` and `removeResource` for each key. When no live instance exists, usage comes from the media directory and only an unlocked directory can be removed with Media3’s `SimpleCache.delete`. The result uses the measured change in cache bytes. A clear never rotates the account namespace, changes settings, writes watch history or touches library curation.

## Library refresh and ordering

The hub checks elapsed time since the last successful sync of its own channel. The cooldown is 30 seconds on entry, 20 seconds on selecting the directory tab or moving up a folder, and 60 seconds on resume. A manual refresh bypasses the cooldown and makes any ongoing scan visible. Settings and the mobile console can request both channels.

`LibrarySnapshot` publishes the catalog, settings and derived shows together. Stable keys preserve card focus and scroll anchors during refresh. If a folder disappears, the hub uses the nearest surviving ancestor. Search checks display titles and original episode filenames, ignoring case, whitespace and underscores.

Room migration 1 → 2 adds cloud timestamps to `Entry`. Migration 2 → 3 adds `firstSeenAt`. Existing rows and the initial scan keep zero. Later scans preserve each file's value and timestamp new videos. An episode uses the later of local discovery and cloud creation, falling back to the cloud update time if creation is unknown. The newest episode determines the group's date.

Each channel remembers its own sort. Smart order places unwatched additions from the last 14 days first, then other unwatched titles, unfinished titles, frequent titles and the remaining history. Users can also sort by date, replay activity or Chinese title. A pin or a second play of any one episode qualifies the group for the frequent shelf. Resume prefers the latest unfinished episode, then the next unwatched episode after the last completed one, then the first episode.

## Watch history and playback queues

Room v3 adds `playCount` and `completedCount` to `Watch`. Migration and old version 1 backups infer one play for a finished item or a positive position, and one completion for a finished item. For new sessions, `PlaybackCounter` measures actual playing time. It counts a play once after 15 seconds, sooner for clips under 30 seconds or on natural completion. Replaying starts a new count. The DAO merges increments and progress in a transaction.

`PlaybackQueue` freezes the selected order and deduplicates by channel and file ID. Opera can continue across shows. Cinema stays within a title unless playback started from a folder. Folder queues use natural episode order. Every switch checks the latest visible catalog and skips missing or hidden items without wrapping. Completed items restart at zero. The five-second prompt and manual controls share a switch guard. Back closes an open menu, cancels a visible prompt or saves progress and exits.

## Rendering

The launcher keeps three 640 × 360 WebP tiles decoded while the activity is alive. Each tile includes its gradient and raised white icon. A fourth WebP supplies the layered blue folder artwork when no video preview is available. All four live in `drawable-nodpi`.

Up to three playable previews sit above the dock. The launcher samples backdrops to 960 × 540 and composites the gradients off the main thread. During focus changes, one image fades in after 140 ms. The hubs and the detail fallback share two precomputed gradient backgrounds. Focus shadows are quarter-resolution rounded textures with animated opacity.

## Settings and network boundary

The TV starts NanoHTTPD on its private IPv4 interface, port 8765, while Settings is resumed. Pausing, leaving Settings or changing the interface ends that listener. The QR contains a fresh session value in a URL fragment. The browser removes the fragment from history and sends the value as an API header. The server checks the Host, the pairing value and the origin on writes. Each value is valid for the lifetime of that Settings session and may authorize multiple requests.

HTTP has no transport encryption. Keep pairing codes private and use a trusted LAN. Android Keystore holds the key that protects stored secrets. Catalog metadata, local preferences, exported history and ADB inspection files require separate protection. Never attach them to public issues. The public build contains no account or API keys.

The debug source set provides three paired test endpoints for synthetic upload, status and cleanup. Only predefined fixture names and bound test roots are accepted. Cleanup checks a TV-issued receipt against a fresh listing and addresses one file ID at a time. The release variant has no implementation of these endpoints. Use the release APK on a family TV.

## Deployment invariants

- Every script requires an explicit TV IPv4 address. Inspection scopes ADB to the selected serial. A snapshot records the model, firmware, current HOME, input and package inventories and a digest of the Android ID. Keep these files local.
- `01_inspect_and_backup.sh --approve` pins an already reviewed, complete snapshot under the target's private backup directory. Approval changes only the local baseline file. No script silently replaces it. Every apply run takes another snapshot and checks identity, firmware, manufacturer and owner profile.
- Setup is for a fresh install. It records HOME and both accessibility values, writes the active pointer before installation and records attempted steps. Installation leaves the stock launcher available. The package allowlist is empty.
- Rollback uses the active pointer and package journals, verifies preconditions and restores the original HOME and secure values, including absent settings. It retains application data by default. Resume an interrupted rollback only after checking the journal against the device.
- If the TV moves to another address, first identify the physical device and preserve a separate copy of the original backup directory. If firmware or settings changed, compare a new read-only snapshot with the journal. Never bypass the checks or edit a fingerprint to make a restore run.

The routine procedure and commands are in the [setup guide](../README.md#set-up-a-tv-you-own).
