# One Stream for Mac — plan

Status: plan only, nothing built. Written 2026-12-05 at the user's request ("need to use it in mac").

## What it is

A Mac app of One Stream for the work laptop: browse, My list, play direct sources, and (later) reach home.
It is a new `:desktop` module in this repo, Compose Multiplatform Desktop (Kotlin), reusing `:core`.

**No BitTorrent on the Mac, enforced by the build:** `:desktop` has no libtorrent dependency at all. Torrent
sources show "Download at home" (sent to the TV) instead of Play. This is the standing rule for the work
Mac/office network, made structural rather than a setting.

Why not Flutter (the default for new apps): `:core` is plain JVM Kotlin — 161 files of TMDB parsing,
sources (Stremio addons, the QuickJS plugin runtime, which already runs on the Mac in tests), ranking,
watch history, subtitles, the sync protocol and home RPC. Compose Desktop uses all of it as is; Flutter
would rewrite it. Why not a web app: browsers can't play most MKV/HEVC files and the plugin runtime
doesn't run in a browser.

## What carries over

| Piece | Reuse |
|---|---|
| `core/tmdb`, `core/browse`, `core/ratings` | As is (home rows, search ranking, title facts, top charts) |
| `core/sources`, `core/store` | As is; torrent/magnet results become "Download at home" |
| `core/playback` (history, title prefs, captions), Subtitles | As is |
| `core/sync` (SyncClient, crypto, HomeRpc) | As is, for phases 4–6 |
| `app/data/TmdbRepository`, stores (`WatchlistStore`, `WatchHistoryStore`, …) | Android-bound (Context, files); thin desktop copies in `:desktop`, same JSON formats |
| `ui/**` composables | Not shared in v1 (Android/TV-bound, owned by other sessions). `:desktop` gets its own screens built from the same tokens (Tokens.kt values, Afterglow/M3 look, Instrument Sans) |
| Player | New: libVLC via vlcj inside a Compose `SwingPanel`, with the user's player layout (hairline seek bar, times above its ends, title + "Ends at" left, controls right) |

## Phases

Each phase ends with its tests passing and a screenshot check (light + dark), per ui-craft.

0. **Spike (go/no-go)** — `:desktop` builds with `./gradlew :desktop:run`; a window shows one TMDB row from
   `:core` (key read from `tmdb.key`, never printed); vlcj plays the legal Blender sample from
   `ui/Samples.kt` over HTTP. Checks: Netskope (the JVM needs the Netskope truststore, as core tests do),
   vlcj finding VLC.app in `~/Applications`. Effort: High.
1. **Browse** — Home (rows of posters, hover + keyboard arrows), Search, Title page (hero, seasons,
   episodes, More like this, trailers), Person, Genre grids. Disk cache under
   `~/Library/Application Support/One Stream/`. Window min 960×600, resizes to full screen.
2. **Play direct** — sources from `SourceAggregator` (built-in legal sources, the user's Stremio addons with
   HTTP links); torrents filtered to "Download at home". Player: seek, ±10 s, subtitles (OpenSubtitles v3),
   audio tracks, resume, Next episode, full screen, Space/←/→/F keys. Writes Continue watching.
3. **My list, Continue watching, Settings** — local stores (same JSON as Android); addon store page;
   accent/theme.
4. **Link to home** — the Mac pairs like the phone (6-digit code) and mirrors My list, Continue watching
   and addons from the TV. Needs a route to the TV (see Open questions).
5. **Download at home** — torrent sources send `home.download` to the TV over the existing v3 RPC;
   job progress from `home.jobs`. Depends on the home-disk conveyor (HOME_DISK_PLAN phase 5).
6. **Play from home** — streams from the TV/disk HomeStreamServer (HOME_DISK_PLAN 7.1, not built yet).
7. **Package** — `tool/build_mac.sh`: `packageDmg` with a bundled JRE (jpackage 17 is present), app icon
   from `docs/logo.png`, installs to `~/Applications` (no admin), copy of the .dmg to `~/Desktop/Claude`.
   Locally built, so no Gatekeeper quarantine.

Phases 0–3 and 7 give a usable Mac app on their own. 4–6 depend on reaching home.

## Repo changes

- New: `desktop/` module, `tool/build_mac.sh`.
- Touches `settings.gradle.kts` (add `:desktop`) and the root `build.gradle.kts` (Compose Multiplatform
  plugin version). No edits to `app/` or `ui/**`. Commit by path only.

## Spike result (2026-12-05, phase 0)

- `desktop/` is its own Gradle build (`./gradlew -p desktop run`), not a module of the phone/TV build: that build is
  shared by several sessions, so it stays untouched (`settings.gradle.kts` unchanged). `:core` is included from
  `../core` with its output in `desktop/build/core`.
- Works on the work Mac: Compose Desktop 1.12.2 window, TMDB trending row through `:core` (TmdbPaths + TmdbParser),
  posters via Coil 3, through Netskope (truststore passed from the Gradle properties).
- Blocked on the work Mac: CrowdStrike Falcon blocks VLC, so libVLC hangs in `dlopen` and the player can't run there.
  Testing moves to the user's personal laptop (VLC allowed). On the work Mac only Apple's AVFoundation would play
  (no MKV).
- `./gradlew -p desktop run --args="--play-sample"` opens the player at start (legal Blender film, direct HTTP).

## Open questions for the user

1. **Reaching home from the work Mac.** Tailscale isn't installed and likely needs admin (system extension)
   on the work laptop, plus Netskope may block it. Without it, phases 4–6 can't work from the office.
   Option: the Mac app stays standalone (its own My list) until a route exists.
2. **VLC.app** — needed for the player (`brew install --cask vlc --appdir ~/Applications`, no admin). OK?
3. **Mac look** — same dark Afterglow/TV look, or follow the Mac's light/dark setting like the phone?
