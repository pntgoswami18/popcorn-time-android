# Desktop feature parity plan

Plan to close the 40 feature gaps between popcorn-desktop (0.5.6, `98eddb1`) and this app (`76c9477`), the [player requests](#player-requests) found while using it, plus a record of the differences we are deliberately **not** treating as gaps.

- **Basis:** source reading only. Neither app was run. Items marked *verify* need a device check before work starts.
- **Paths** are relative to `app/src/main/kotlin/com/popcorntime/android/`.
- **Size** is relative scope: S = one or two files, M = one feature area, L = crosses layers or needs a redesign.
- **Gap IDs** (P1-1 etc.) follow the gap report's priority groups. Phase order differs from priority where one item depends on another. See [Coverage](#coverage).

## Approach

1. Make the torrent engine survive between streams. Nothing else is testable until it does.
2. Finish features that already exist in code but are not wired up.
3. Complete playback and casting on the current single-torrent engine.
4. Replace the engine with a multi-torrent one, then build downloads and preloading on it.
5. Library, metadata, languages and remote follow. Most of it can run in parallel with phase 3.

```
Phase 0 -> Phase 1 -> Phase 2 -> Phase 3 (engine) -> 3.7 preload
      \-> Phase 4 (library, Trakt)
      \-> Phase 5 (browse, languages) -> Phase 6 (settings, remote)
```

## Decisions needed

Work can start without these. Each lists the default the plan assumes.

| # | Decision | Default | Blocks |
|---|---|---|---|
| D1 | Torrent search: ship built-in scrapers for public indexers, or rely on Jackett/Prowlarr? | Jackett + existing Nyaa first; built-in indexers as separate optional adapters, because scrapers break often | 3.6 |
| D2 | TMDB key for cast and crew | Own key via `local.properties`/env, like Trakt. Do not reuse desktop's | 5.4 |
| D3 | Support the YTS API, or only remove the bad mirror? | Remove now (0.4), add the adapter in 5.6 | 5.6 |
| D4 | Which UI languages first? | Import desktop's JSON where strings match; ship only languages with good coverage | 5.1 |

## Phase 0: foundations

| Task | Size | Work | Done when |
|---|---|---|---|
| **0.1 Engine lifecycle** *(done in PR #5; verify on device)* | S | `TorrentService.onDestroy` calls `TorrentEngine.release()`, which stops the session and permanently cancels the `@Singleton` engine's scope. Leaving the player stops the service, so later `startStream` calls launch into a dead scope. Call `stopCurrent()` there instead; the engine lives as long as the process. | Play A, back out, play B, then start a download: all work without an app restart |
| **0.2 Test and schema setup** | S | Add `coroutines-test`, Ktor `MockEngine` and Room testing. Turn on `exportSchema` (DB is v4, currently off) **before** any new migration. | CI runs a ViewModel test, an API test and a migration test |
| **0.3 Typed media identity** | M | Add `MediaKey(imdbId, type, season?, episode?)` in `domain/model`. Today episodes are strings like `tt123_s1e2`, passed around as IMDb IDs, and the player depends on in-memory `MovieCache`/`ShowCache`. Migrate `watched`, `downloads` and `library_items` to separate season/episode columns. Pass `MediaKey` through player routes, including `player_local`. | Existing rows survive the migration; the player opens after process death |
| **0.4 Truth pass** | S | Remove `yts.bz` from `DEFAULT_MOVIE_SERVERS` (different API). Remove the dead headset button. Correct README claims and stale CONTRIBUTING notes (DB version, server location). New UI strings go in `strings.xml` from here on. | README lists only what works |

## Phase 1: wire up what exists

| Task | Gap | Size | Work | Done when |
|---|---|---|---|---|
| **1.1 Episode subtitles** | P1-5 | S | `SubtitleService`: send `parent_imdb_id`, `season_number`, `episode_number` for episodes | S02E03 returns subtitles for S02E03 |
| **1.2 Default subtitle** | P1-6 | S | Add an "auto-select" preference. `PlayerViewModel.loadSubtitles` picks the first match in language order. Keep the playback position when the media item is rebuilt; `setMediaItem` currently has no start position *(verify)* | Preferred language loads by itself; changing subtitles does not restart the video |
| **1.3 Subtitle style** | P1-7 | S | Add font, bold and edge type to `SubtitleStyleStore`; add UI in `SubtitleSettingsScreen`; apply through `SubtitleView.setStyle` | Change is visible during playback and persists |
| **1.4 Watched display and age rating** | P3-7 | S | Settings UI for the existing `BrowserPrefsStore` setters, plus a fade/hide choice | Toggles change both browsers |
| **1.5 Jump to next episode** | P3-5 | S | `ShowDetailViewModel`: select season and scroll to next or first-unwatched, by setting | A part-watched show opens at the right episode |
| **1.6 Background downloads** | P2-2 | S-M | Start `TorrentService` from `DownloadManager`; stop it only when neither stream nor download is active; show progress and a stop action in the notification | Download finishes with the screen off and app in background |
| **1.7 Sort and rating filters** | P4-5, P4-6 | S | Sort-direction toggle, name sort for shows, minimum-rating chip | Results change and paging still works |

## Phase 2: playback and casting

| Task | Gap | Size | Work | Done when |
|---|---|---|---|---|
| **2.1 Autoplay next** | P1-1 | M | Resolve the next episode, across seasons, from show data. Keep quality, or fall back to the closest. A user-made remote queue wins. Add an on/off setting. Preload waits for 3.7 | Finale of S1 rolls into S2E1; cancel works |
| **2.2 Local subtitles** | P1-9 | S-M | Pass `MediaKey` to local playback; find sidecar `.srt`/`.vtt`; remove the local-URI guard in `PlayerScreen` | A downloaded episode offers sidecar and online subtitles |
| **2.3 Subtitle offset and position** | P1-8 | M | Download subtitles to cache, shift cue times, serve the result. Position through bottom padding. Embedded tracks cannot be shifted this way; hide the control for them | ±0.1 s steps apply without losing position |
| **2.4 Chromecast** | P1-2 | M | Add a MediaRouter picker. `MainActivity` is a `ComponentActivity`, so use the dialog rather than the fragment chooser. Set `Connected` only after the session starts. Send the real MIME type instead of fixed `video/mp4` | Pick a device, play, disconnect; failures show an error |
| **2.5 DLNA** | P1-3 | M | Replace the mDNS lookup with SSDP `M-SEARCH` under a multicast lock. Read the AVTransport control URL from the device description | At least two real renderers are found and play |
| **2.6 Cast controls and subtitles** | P1-4 | M | Common caster interface: play, pause, seek, status. Serve VTT (Chromecast) and SRT (DLNA) from `TorrentStreamServer` with CORS headers. Local playback is paused by 2.11 | Controls and subtitles work on Chromecast; DLNA where the device supports it |

### Player requests

Found while using the app, not desktop gaps, so they have no gap ID. All are independent of 2.1-2.6; do them first.

| Task | Size | Work | Done when |
|---|---|---|---|
| **2.7 Keep the screen on** *(done; verify on device)* | S | `PlayerScreen` only holds a CPU wake lock (`setWakeMode`), which does not keep the display on. Set `keepScreenOn` while playing or buffering; clear it when paused, ended or closed | A film plays through with no touch and no screen timeout; a paused player still times out |
| **2.8 Hide all controls together** *(done; verify on device)* | S | The top row (back, aspect ratio, brightness etc.) and the stream stats are drawn separately from the `PlayerView` controller and never hide. Drive them from its visibility listener. Keep them visible while loading, on errors and while a dialog is open | Everything fades together and returns on tap |
| **2.9 Show what is playing** *(done; verify on device)* | S | Title in the top row, hidden with the controls; for episodes also show name, SxxEyy and episode title; file name for local files. Set the same `MediaMetadata` on the media item so the media session has it. Update it when the queue advances | The right title shows for a film, an episode, a local file and the next queued item |
| **2.10 Real title when casting** *(done; verify on device)* | S-M | Everything except Chromecast gets only a URL ending in `/stream`, which players show as the title. External players: add the `title` intent extra. DLNA: fill the empty `CurrentURIMetaData` with escaped DIDL-Lite. Kodi and players that ignore metadata: serve `/stream/<encoded file name>` and keep `/stream` working | VLC, Kodi and a DLNA renderer show the title, not "stream" |
| **2.11 Pause while playing elsewhere** *(done; verify on device)* | S-M | Casting never pauses the local player; there is only a small "Casting to" bar at the bottom. Pause on any `CastState.Connected`, for all four targets, and replace the video with a "Playing on ..." screen showing the title, the chosen target and "Play here instead". Keep the torrent and stream server running. For external players, use a chooser with a callback so the screen can name the app picked (e.g. VLC). Chromecast currently shows the media title as the device name; use the real one. If casting fails, stay in local playback and show the error | Audio never plays in both places; the screen names the chosen app or device; "Play here instead" resumes from where local playback paused |

**Limit to state in the UI:** the default Chromecast receiver cannot play every container and codec. Transcoding is out of scope.

## Phase 3: torrent engine and downloads

3.1 is the riskiest task. Land it alone, behind the existing `TorrentEngine` API, before building on it.

| Task | Gap | Size | Work | Done when |
|---|---|---|---|---|
| **3.1 Multi-torrent engine** | P2-1 | L | Track handles by infohash with per-torrent state flows. Separate stream and download ownership. Persist resume data. Let the stream server route by torrent and file, and wait for missing pieces instead of reading holes | Stream one title while two others download |
| **3.2 Seedbox** | P2-1 | M | Pause, resume, active limit (default 5), queue. New `DownloadDao` states; stop deleting incomplete rows at start | Kill the app mid-download; it resumes |
| **3.3 File selection** | P2-4 | M | Add `file` to `EpisodeTorrentDto`. Match by file hint, then SxxEyy, then ask. Largest file only for movies | A season pack plays the chosen episode |
| **3.4 Open magnet and .torrent** | P2-3 | M | Handle `onCreate`/`onNewIntent` in `MainActivity`; add paste and import. Confirm with the user before starting, since any web page can send a magnet link | Links from a browser and file manager reach the file picker |
| **3.5 Full torrent list** | P2-7 | S-M | Call `movie/{id}/torrents`, `show/{id}/torrents`, `show/{id}/{s}/{e}/torrents`; "More" list with provider, size, seeds | Any listed torrent can stream or download |
| **3.6 Search and saved torrents** | P2-5, P2-6 | L | New `ui/search` over a `TorrentSearchProvider` interface (D1). Saved-torrents table with rename and delete | One failing provider does not hide the others' results |
| **3.7 Preload next episode** | P1-1 | S-M | Start the next torrent N minutes before the end (default 1, 0 = off). Drop it if the user cancels | Next episode starts without a long buffer |
| **3.8 Connection settings** | P2-8 | S-M | Connection limit, DHT limit, encryption, resume seeding. Enforce the ratio setting that is saved but ignored. Apply at engine start, not only from the service | Seeding stops at the set ratio |
| **3.9 Storage** | P2-10 | M | Choose among app storage volumes; clear cache on exit; low-space warning. "Clear cache" must skip active torrents. libtorrent needs file paths, so exporting to a user folder is a copy | SD card works; warning appears before a too-large download |
| **3.10 API proxy** | P2-9 | S | SOCKS setting for the Ktor client; rebuild the client on change. Label it clearly: it does **not** cover torrent traffic, matching desktop | API calls use the proxy; bad proxy shows an error |

## Phase 4: library and Trakt

| Task | Gap | Size | Work | Done when |
|---|---|---|---|---|
| **4.1 Token refresh and startup sync** | P3-3 | S-M | Refresh before expiry and on 401. Sync at start when stale. Use Trakt playback position when there is no local one | An expired token recovers without a new login |
| **4.2 Episode sync** | P3-1 | M | Scrobble and history send show IDs plus season and episode. Fix watched pushes that send composite keys as IMDb IDs | Watching S1E2 marks only S1E2 on Trakt |
| **4.3 Import** | P3-2 | M | Keep type and episode from Trakt; fetch title and poster. Repair existing blank, `movie`-typed rows | Shows import as shows, with artwork |
| **4.4 On deck** | P3-4 | M | "Continue watching" list with next episode and unseen count | List updates after finishing an episode |
| **4.5 Favourites tools** | P3-6 | S | Sort, type filter, search. Needs rating stored in `library_items` | All sort options work offline |
| **4.6 Backup and reset** | P3-8 | M | Versioned JSON export/import through the system file picker, choosing data types. Exclude tokens and passwords. Confirm before resets | Export, wipe, import restores the library |

## Phase 5: browse, metadata, languages

| Task | Gap | Size | Work | Done when |
|---|---|---|---|---|
| **5.1 UI translations** | P4-1 | L | Extract all strings, then import matching desktop translations (D4). Add an in-app language picker and check right-to-left layouts | No hardcoded UI text; language switches |
| **5.2 Content language** | P4-2 | M | Keep all torrent languages in `flattenTorrents` instead of English-or-first. Send `locale`, `contentLocale`, `showAll`. Audio-language picker on detail pages | A title with several languages lets you choose |
| **5.3 Translated metadata** | P4-3 | M | Parse `locale` title, synopsis and poster; add display settings | Falls back to the original when missing |
| **5.4 Cast, crew, links** | P4-4 | S-M | TMDB credits (D2); IMDb, TMDB and parental-guide links | Page still works with no key |
| **5.5 In-app trailer** | P4-8 | S | YouTube embed, keeping the external app as fallback | Trailer plays and Back returns to the title |
| **5.6 YTS provider** | P4-7 | M | Separate adapter with its own mirror list and mapping (D3) | YTS and Butter mirrors never share a rotation |

## Phase 6: settings and remote

| Task | Gap | Size | Work | Done when |
|---|---|---|---|---|
| **6.1 Default quality** | P5-2 | S | Separate movie and show defaults with nearest-quality fallback; autoplay uses them too | Default is preselected |
| **6.2 Start screen and layout** | P5-4 | S-M | Start tab, visible tabs, poster size, saved filters | Survives restart; at least one tab stays on |
| **6.3 Themes** | P5-3 | S | Extra colour schemes in `ui/theme` | Text contrast passes in every theme |
| **6.4 Disclaimer and About** | P5-5 | S | First-run notice; version, licences, links | Shown once |
| **6.5 Remote parity** | P5-1 | M-L | Browse, search, open and play titles, choose subtitles, volume. Update the bundled web page. Keep the TLS, pairing and body-size limits; every new route needs a token | Start a movie from a paired phone |

## Not real gaps

These differ from desktop but need no parity work. Reopen one only if its "revisit" condition is met.

| Item | Why it is not a gap | Evidence | Revisit when |
|---|---|---|---|
| **VPN** | No VPN feature was found in desktop. Android already runs system-wide VPN apps | No `vpn` match in desktop `src/app` JS or templates | We want a product feature of our own, such as "stop torrents if the VPN drops" |
| **Automatic mirror updates** | Desktop shows the toggle, but it does nothing in this fork: the DHT key is empty and the updater returns early. Android has user-editable mirrors | `settings.js` (`dht: ''`), `updater.js` (`if (!Settings.dht)`) | Someone runs a signed mirror feed |
| **AirPlay** | Apple protocol. Chromecast, DLNA and Kodi are the Android targets | `lib/device/airplay.js` | Users ask for Apple TV support |
| **Tray, always-on-top, native window frame** | Desktop window management. Picture-in-picture is the closest Android match and exists | `settings.js`, `MainActivity.kt` | Never, unless we target desktop-style windows |
| **Keyboard shortcuts** | Built for a desktop keyboard. On Android the need is D-pad and media keys | `templates/keyboard.tpl` | TV testing finds focus or media-key problems; file those as TV bugs |
| **Playback speed** *(verify)* | Media3's player menu should already offer it | `PlayerView` with `useController = true` | The menu is missing on a device |
| **Embedded audio tracks** *(verify)* | Same Media3 menu. Desktop's audio menu picks a torrent language, not a track; that is P4-2 | `PlayerScreen.kt`, desktop `play_control.js` | The menu is missing on a device |

**Android is ahead on:** remote-control security (TLS, QR pairing), Jackett/Prowlarr, picture-in-picture, per-title resume positions. Do not regress these for parity.

**README-only claims, not desktop gaps:** the random picker and local file browser have no code path. 0.4 removes the claims. Building either is a separate product decision.

## Coverage

All 40 gaps, each mapped to at least one task.

| Gap | Feature | Task |
|---|---|---|
| P1-1 | Autoplay next episode | 2.1, 3.7 |
| P1-2 | Chromecast | 2.4 |
| P1-3 | DLNA | 2.5 |
| P1-4 | Cast subtitles and controls | 2.6 |
| P1-5 | Episode subtitles | 1.1 |
| P1-6 | Default subtitle language | 1.2 |
| P1-7 | Subtitle style | 1.3 |
| P1-8 | Subtitle offset and position | 2.3 |
| P1-9 | Subtitles on local files | 2.2 |
| P2-1 | Seedbox | 3.1, 3.2 |
| P2-2 | Background downloads | 1.6 |
| P2-3 | Open magnet / .torrent | 3.4 |
| P2-4 | File selector | 3.3 |
| P2-5 | Torrent search | 3.6 |
| P2-6 | Saved torrents | 3.6 |
| P2-7 | Full torrent list | 3.5 |
| P2-8 | Connection settings | 3.8 |
| P2-9 | Proxy | 3.10 |
| P2-10 | Storage | 3.9 |
| P3-1 | Trakt episode sync | 4.2 |
| P3-2 | Trakt import metadata | 4.3 |
| P3-3 | Trakt session and startup sync | 4.1 |
| P3-4 | On deck | 4.4 |
| P3-5 | Jump to next episode | 1.5 |
| P3-6 | Favourites sort, filter, search | 4.5 |
| P3-7 | Watched display | 1.4 |
| P3-8 | Database import/export | 4.6 |
| P4-1 | UI translations | 5.1 |
| P4-2 | Content and audio language | 5.2 |
| P4-3 | Translated metadata | 5.3 |
| P4-4 | Cast, crew, links | 5.4 |
| P4-5 | Sort direction and name sort | 1.7 |
| P4-6 | Minimum rating filter | 1.7 |
| P4-7 | YTS provider | 0.4, 5.6 |
| P4-8 | In-app trailer | 5.5 |
| P5-1 | Remote parity | 6.5 |
| P5-2 | Default quality | 6.1 |
| P5-3 | Themes | 6.3 |
| P5-4 | Start screen and layout | 6.2 |
| P5-5 | Disclaimer and About | 6.4 |

## Delivery rules

- One task per PR, on `feature/<name>` or `fix/<name>`. 3.1 and 5.1 will need several.
- Every PR runs `./gradlew testDebugUnitTest assembleDebug`. Parsers, mappers, next-episode logic and migrations need unit tests.
- Test on hardware for 0.1, 1.6 and all of phases 2 and 3. Emulators do not prove casting, background limits or torrent throughput. Include one Android TV device.
- Release after phases 1, 2, 3 and 6, so fixes ship before the engine rewrite.
- Update the README in the same PR that makes a claim true.
