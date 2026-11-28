# Watch & download plan (2026-11-28)

The goal: there's no fast server, so **One Stream becomes a local library**. What you watch, what's next and what's on My
list is already on the disk when you press Play: playback starts at once and seeking is instant. Streaming stays as the
fallback for titles you haven't downloaded.

## What exists today (so we build on it, not beside it)
- libtorrent queue: `SessionTuning` sets 2 active downloads on TV and 3 on phone, fixed. HTTP downloads allow 3 at once.
- While you watch, `govern()` caps the speed of the other downloads, and `wakeForStream` keeps the playing download
  out of the queue.
- The next episode is prefetched when the buffer is healthy (`NextEpisodePrefetcher`).
- My list → download: Settings → "When I add to My list" offers Ask / Best / Just add. A series downloads **one
  episode** only.
- An overnight window, "Start now", and storage and space rules.

## Phase A: fixes (this session)
| # | Change | Why |
|---|---|---|
| A1 | **TV Settings is a full page** (a rail tab like Search and Downloads), not a side panel. | The panel trapped focus and kept losing it ("jumps out"). |
| A2 | **Back from the player lands on the title page.** Navigation (tab and page stack) survives Android killing the app behind the player. | The nav state lived only in memory. On the low-RAM TV, Android kills the app during playback, and you came back to Home. |
| A3 | **Downloads no longer pause by themselves on reopen.** The network rule's hold is its own flag and is never recorded as "you paused it". | `P2pGate` paused through `engine.pause()`, which saves `userPaused = true`, so a hold on one network became a permanent pause. |
| A4 | **Resume all** button on the Downloads page (and Pause all). | — |

## Phase B: speed-aware downloading
| # | Feature | How |
|---|---|---|
| B1 | **Internet speed test** in Settings → Storage (a "Test speed" row: Mbps down, ping), and shown on the Downloads page header. | A timed HTTPS download from Cloudflare's speed endpoint (`speed.cloudflare.com/__down`), 10 s; the 75th percentile of 250 ms windows after a 1 s warm-up. Re-tested by itself daily or on a new network (at least 10 min apart), only on Wi-Fi / Ethernet, never during playback. Not the torrent speed: the line's capacity. |
| B2 | **Speed shown while buffering**: on the buffering card, "Your internet: 38 Mbps · this video needs ~8 Mbps", plus which side is slow (your internet or the source). The mid-film chip reads "Buffering… · internet 38 Mbps". | The last test from this network when under 6 h old (a test while buffering shares the line with the stream), else one 3 s test per player. |
| B3 | **Parallel downloads follow the line speed**: < 10 Mbps → 1, 10–40 → 2, 40–100 → 3, > 100 → 4 (TV max 3, its CPU and disk). | `SessionTuning.activeDownloads` becomes a function of the measured speed; HTTP `MAX_PARALLEL` too. Re-measured daily and after a network change. |
| B4 | **Downloads grouped by show**: a show with 2+ downloads is one row (backdrop, "2 seasons · 14 episodes · 9 ready", overall progress) with Show episodes, Resume / Pause all and Delete all; open, it lists season headers and the episode rows. | `DownloadGroups` in `:core`; which shows are open survives leaving the page. |

## Phase C: watching = downloading
| # | Feature | How |
|---|---|---|
| C1 | **Playing an episode downloads it to the end** (it becomes a download, not stream cache). | `ModeChange` "Save as download" automatically on Play for torrents and direct links (it already exists as a manual action). Space rules still apply. |
| C2 | **Watching takes priority** (done in 0.16.28, as a trickle rather than a pause): while a player is open, torrent and direct downloads share the "While watching" cap (AUTO = 25 % of the line); while the stream is short of buffer (before the first frame, or under 15 s ahead) they drop to 64 KB/s in all. | `StreamPriority` + `WatchGovernor.tick(starving)` for torrents; `SharedRateLimit` in `HttpDownloader` for direct downloads, fed every 2 s from `ReelApp`. Still to do: the next episode at the queue top. |

## Phase D: My list = My downloads
| # | Feature | How |
|---|---|---|
| D1 | **Adding to My list asks once** what to download. Film: "Download in 1080p?". Series: season and episode picker with everything selected; untick what you don't want. | A new picker sheet. `MyListDownloader` moves from one episode to a list of episodes. |
| D2 | **Bulk source choice: 1080p first, else 720p**, fastest (most seeds, then smallest) per episode. Season packs are preferred when they cover the picked episodes. | `SourceRanker` with a "bulk" profile; one torrent per pack, file selection per episode. |
| D3 | **Home "My downloads" row** replaces "My list": My list titles with their download state (ready / x % / queued). Titles you added without downloading still show (greyed, "Not downloaded"). | `TvHome` / `PhoneHome` row `MY_LIST` renamed and fed from watchlist + downloads. |

## Phase E: automation ideas (pick what you want)
1. **Keep up with series**: a new episode of a show on My list downloads by itself when it airs (TMDB air dates, checked daily).
2. **Next 2 episodes always ready**: while watching a series, keep the next 2 downloaded; delete watched ones after N days.
3. **Auto-clean**: watched + older than 14 days → deleted (only if space is needed; never My list titles you haven't finished).
4. **Overnight bulk**: big bulk downloads run in the overnight window, and the day is for what you're watching.
5. **Upgrade later**: download 720p fast, swap to 1080p in the background when a good source appears.
6. **Phone → TV**: downloading on the phone also queues it on the TV (the home-box sync already pairs them).
7. **Download health**: a stalled torrent (no peers for 30 min) switches to the next best source by itself.
8. **Space forecast**: "Season 2 needs 14 GB, you have 9 GB: download 4 episodes now, the rest as you watch."

## Viewing experience (beyond downloads)
- Instant start for downloaded titles: open the file directly (no engine warm-up).
- "Ready to watch" badge on posters and title pages when the file is complete.
- Resume the exact episode from Continue watching, with "Next episode" counting down at the end.
- Skip intro / recap by remembered timestamps per show.
