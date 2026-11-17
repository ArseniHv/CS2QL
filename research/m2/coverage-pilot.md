# Liquipedia coverage pilot

Date: 2026-11-17. Script: `research/m2/liquipedia_coverage.py` (fixed seed 20261117). It made 266 cached API requests at one per 2.5 seconds. Reproduce with:

```powershell
python research/m2/liquipedia_coverage.py data/cs2_all_tiers_games.csv --per-stratum 6
```

## Verdict

**Liquipedia passes: every sampled series is there.** All 54 Kaggle BO3s, drawn evenly from tiers 1 to 3 and years 2024 to 2026, are on Liquipedia (95% CI 93.4-100%). That confirms Liquipedia as the primary results source for Milestone 2.

There's one big lesson for ingest: **don't find Liquipedia pages by searching for event names.** Search found the right page for only 43 of 54 series. The rest needed pages resolved by hand. Ingest should list Liquipedia's own events and fetch every subpage instead.

## Method

1. **Sample:** valid Kaggle BO3s (the `research/kaggle_check.py` rules), 6 per tier (1, 2, 3) and year (2024, 2025, 2026). Oct to Dec 2023 counts as 2024.
2. **Find the event page:** search Liquipedia for the event name, with Russian qualifier labels translated (for example "Закрытая квалификация" becomes "Closed Qualifier"). Read the top two hits and up to 8 subpages of each.
3. **Find the series:** a match counts as the same series when its date is within a day of Kaggle's, and the two have the same maps with the same unordered round scores. That's specific enough to need no team-code resolution.
4. **Second pass:** for the misses, list the right pages by hand (`MANUAL_PAGES` in the script) and check those pages exactly.

## Results

| Step | Series found | 95% CI |
|---|---|---|
| Automatic page search | 43 / 54 | 67.1-88.2% |
| Plus hand-resolved pages, exact round scores | 53 / 54 | 90.2-99.7% |
| Plus the one series whose round score differs | **54 / 54** | **93.4-100%** |

| Tier | 2024 | 2025 | 2026 |
|---|---|---|---|
| 1 | 6/6 | 6/6 | 6/6 |
| 2 | 6/6 | 6/6 (one with a score difference) | 6/6 |
| 3 | 6/6 | 6/6 | 6/6 |

**Why the automatic search missed 11:**
- 5 hits were commentator or player pages that mention the event, such as "Dolan" or "Mett".
- 4 were Play-In subpages, while the series was on the main page.
- 1 was a stage page past the 8-subpage limit (Austin Major Stage 2).
- 1 event's page wasn't in the search results at all (DraculaN Season 7).
- One qualifier listed under the Kaggle event name was really on another region's page: Eruption vs Gods Reign is on the "Mongolia and West Asia" qualifier.

**Agreement on found series:**
- **Map order:** the same as Kaggle in 51 of 53 (87.2-99.0%). The two differences are RES European Series #5 (Sampi vs Nemiga) and CCT Europe 2026 Series #4 (1w vs INOX). Given Kaggle's known order errors and Liquipedia's 10-for-10 record in Milestone 0, Liquipedia is likely right, but these two aren't checked.
- **Round scores:** one map in 54 series differs. In CCT Season 3 European Series #5, Tricked vs Reason, Ancient is 13-7 on Liquipedia and 13-9 in Kaggle. Unresolved.

**What Liquipedia adds:**
- **LAN status** on every found series: 26 offline, 27 online.
- **Tier labels:** Kaggle's tiers map only roughly onto Liquipedia's.

| Kaggle tier | Liquipedia tier |
|---|---|
| 1 | S-Tier 12, A-Tier 4, B-Tier 1, C-Tier 1 |
| 2 | B-Tier 14, C-Tier 2, A-Tier 1 |
| 3 | C-Tier 10, B-Tier 8 |

## Limits

- **Direction:** the sample starts from Kaggle, so this measures how much of Kaggle Liquipedia covers. Liquipedia probably has more (more qualifiers and lower tiers), but that wasn't measured.
- **Sample size:** 54 series is small. With 6 per cell, a cell's interval is wide. The overall lower bound of 93.4% is the useful number.
- **Pull size:** measured afterwards. See "Event listing and pull size" below.

## What this means for ingest

1. **List events, don't search for them.** Use Liquipedia's lists of events by tier and date, then fetch each event page and all its subpages (Play-In, stages, regional qualifiers).
2. **Resolve team shortcodes.** Matches name teams by codes such as `tl` and `vpp`. Ingest needs the code-to-team mapping before Elo and history work.
3. **Keep Kaggle as a cross-check** that joins on date, maps and round scores, and report disagreements by kind: order, round score, missing series.

## Event listing and pull size

Script: `research/m2/list_events.py`, which reads categories only, no page content. It writes one row per event to `data/liquipedia_events.csv` (gitignored).

```powershell
python research/m2/list_events.py --out data/liquipedia_events.csv
```

**How events are found:**
- **Events:** members of `Category:CS2 Tournaments`. That's 4,601 pages, counting qualifiers as their own events.
- **Event details:** tier, LAN/online, qualifier and finished/upcoming are categories on each event page.
- **Match pages:** members of the hidden `Category:Pages storing into original match table`. There are 19,617 in the main namespace across all eras. Each is assigned to the CS2 event whose title is its longest prefix, which catches subpages like `/Stage 2` and `/Play-In`, since those carry no visible categories. That gives 4,777 match pages under CS2 events.

**Events by tier.** Years come from titles, which many lower-tier events don't have:

| Tier | 2023 | 2024 | 2025 | 2026 | 2027+ | No year in title | Total |
|---|---|---|---|---|---|---|---|
| S | 6 | 17 | 22 | 26 | 27 | 25 | 123 |
| A | 7 | 27 | 14 | 11 | 0 | 24 | 83 |
| B | 20 | 102 | 88 | 95 | 17 | 273 | 595 |
| C | 230 | 695 | 419 | 506 | 6 | 1,944 | 3,800 |

**Other counts:**
- **Status:** 4,436 finished, 132 upcoming and 33 other.
- **LAN or online:** 1,059 LAN, 3,424 online and 118 unknown.
- **Qualifiers:** 1,620.
- **Finished events with no match pages:** 81. They're mostly umbrella pages, such as season overviews (`CCT/Season 2/Europe`), leaderboards (`BLAST/Premier/2024/Leaderboard`) and circuits (`ESL/Grand Slam/VI`).

**Pull size, finished events only.** A full pull fetches each event page (for its infobox) and each match page. One test request with 50 titles returned all 50 pages' wikitext (1.2 MB). Big pages may need a continuation request, so the batched counts are a lower bound.

| Scope | Events | Pages to fetch | One page per request | 50 pages per request |
|---|---|---|---|---|
| S | 81 | 123 | 5 min | 3 requests, under a minute |
| S+A | 163 | 230 | 10 min | 5 requests |
| S+A+B | 713 | 848 | 35 min | 17 requests, about 1 min |
| S+A+B+C | 4,436 | 4,724 | 3.3 h | 95 requests, about 4 min |

**What this means:**
- **Scope:** cost doesn't limit the scope, so ingest every tier and let queries filter with `tier`.
- **Updates:** a request with 50 titles and `prop=info` returns each page's `lastrevid`. So an update checks about 95 requests' worth of revision ids and refetches only the pages that changed.
