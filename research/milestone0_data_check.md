# Milestone 0: data check

Dates: 2026-11-05 and 2026-11-06. Source: Kaggle `ektarr/counter-strike-pro-matches` v9 (updated 2026-10-31), file `cs2_all_tiers_games.csv`.
Reproduce with:

```powershell
python research/kaggle_check.py data/cs2_all_tiers_games.csv
python research/bo3_first_map.py data/map_picks_last6m_top50.csv
python research/cross_check_prototype.py data/cs2_all_tiers_games.csv data/map_picks_last6m_top50.csv
python research/liquipedia_pilot.py
```

## Verdict

**The gate passes.** Kaggle v9 is usable for series and map results, and it's the source for now. Winners are right: 15/15 by hand and 345/345 against bo3.gg. Map order is right about 98% of the time on series that pass the logic check, and the error is now measured.

**Liquipedia should replace Kaggle as the primary results source in Milestone 2,** if a coverage pilot passes. On 10 disputed series, it matched the independent evidence every time and Kaggle never did. Its public MediaWiki API needs no key, and it adds LAN status, event tier and the unplayed map.

**No free source with a clear right to publish gives who picked or banned each map.** That's the main open risk. Liquipedia's wikitext doesn't record it, so a LiquipediaDB key wouldn't help. bo3.gg has the data, but its `robots.txt` disallows `/api/`, so the plan is to ask permission.

## Hand check

The author checked 15 matches by hand (`research/hand_check.md`).

| Group | Matches | Winners right | Order right |
|---|---|---|---|
| Passed the Kaggle logic check | 12 | 12 | 12 |
| Failed the Kaggle logic check | 3 | 3 | 0 |

The flagged series really were out of order, so rejecting them is correct. In all three the true order couldn't be worked out from Kaggle alone.

## Cross-check against bo3.gg

The prototype CSV reproduces all 10 reference numbers exactly, including 904 valid BO3s (510 at 2-0, 394 at 2-1). Of those 904, 346 also exist as complete series in Kaggle. Most others fail to join because Kaggle has no complete map rows for them.

| Check, on series that pass the Kaggle logic check | Result |
|---|---|
| Same winner on every map | 345/345 = 100% (98.9-100) |
| Same map order | 339/345 = 98.3% (96.3-99.2) |
| ...in 2-0 series | 197/199 = 99.0% (96.4-99.7) |
| ...in 2-1 series | 142/146 = 97.3% (93.2-98.9) |

All six disagreements swap maps 1 and 2, which the logic check can't catch. The effect on the headline number is small: on the same 345 series, the map 1 winner won 78.3% with Kaggle's order and 79.4% with bo3.gg's.

Adding the 1.5% of 2-1s rejected outright to the 2.7% that slip through gives about 4% of 2-1s out of order in the raw data, in line with the earlier estimate.

## Liquipedia pilot

`research/liquipedia_pilot.py` found 10 disputed series in Liquipedia's wikitext, matched by date, maps and both teams.

| Compared with | Series | Liquipedia agrees |
|---|---|---|
| bo3.gg (6 undetected disagreements, 1 flagged series) | 7 | 7 |
| Author's hand check (3 flagged series) | 3 | 3 |
| Kaggle | 10 | 0 |

What the wikitext offers, from 13 pages and 404 matches:

- `map1`, `map2` and `map3` in play order, entered by people rather than inferred from an id.
- Rounds per half and overtime, starting sides, match date with time zone, and match and stats ids.
- From the event infobox: `type=Offline` (LAN), `liquipediatier`, start and end dates.
- The unplayed map: all 146 matches with 2 maps played also list a skipped map, so the decider is known in 2-0 series too.
- **No veto, pick or ban fields** on any of the 13 pages. A wiki-wide search for `mapveto` finds 4 old pages.

Costs: a wikitext parser, resolving team shortcodes such as `tl` and `vpp`, and a pull at one request every 2 seconds. Coverage of the tiers Kaggle has is **not measured yet**, since this pilot read only 13 pages.

## What the file is

- The uploader says the data comes from cybersport.ru's private, undocumented API, which they reverse-engineered. Licence on Kaggle: CC BY-SA 4.0. Expected update: weekly.
- The tier files split the all-tiers file exactly: 5,136 tier 1, 5,352 tier 2 and 906 tier 3 matches, 11,394 in total. No match or tournament is in two tiers. The labels are the source's own and set per tournament, and some look odd, so treat them as rough.
- 98 columns. 18 are match and map fields; the rest are 10 player ids, 10 player names and 6 stats for each of 10 players (kills, deaths, assists, ADR, KAST, K-D diff).
- Each match has one `is_total=True` row (negative `game_id`) plus one row per map (`is_total=False`).

| Measure | Value |
|---|---|
| Rows | 23,888 (11,398 match totals, 12,490 map rows) |
| Distinct `match_id` | 11,394 (4 appear twice) |
| Dates | 2023-10 to 2026-10-31, plus one row from 2023-01 |
| Format (`bestOf`) | BO3 9,192, BO1 1,966, BO5 116, missing 119, BO2 1 |
| Matches with all maps present | 5,026 |
| Matches with some maps | 995 |
| Matches with no map rows | 5,373 |
| Map pool seen | Ancient, Mirage, Nuke, Dust2, Inferno, Anubis, Overpass, Vertigo, Train, Cache |

The row count in the project's earlier notes ("5,903 matches and 12,235 maps") came from an older version. v9 is larger, but under half its matches have complete map data.

## Traps found

| Trap | Evidence | Rule for ingest |
|---|---|---|
| `team1_win` on map rows changes meaning | Before 2026-03 it equals the map winner in 9,448/9,448 rows. From 2026-03 it agrees in only 2,515/3,007: there it's the match winner | Derive the map winner from round scores. Never read `team1_win` on map rows |
| No per-map timestamp | All maps of a match share one `datetime` (6,021/6,021) | Order maps by `game_id` |
| `game_id` order isn't guaranteed play order | 25/1,686 otherwise-valid 2-1 BO3s have the same team winning maps 1 and 2, which can't happen. A random order would do that 33% of the time. Another 1.7% of passing series are still wrong (see the cross-check) | Reject and count the impossible ones, and treat Kaggle's `map[1]` as about 98% reliable |
| Two scrape batches | Number format changes from `3.0` to `3` around March 2026. 4 matches appear in both, with different total rows and tournament names in English and Russian | Reject or merge duplicate `match_id`s explicitly |
| Total rows aren't reliable | 2,885 total rows carry one map's round scores (2,875 also a map name). The dataset README warns about this | Read results from map rows. Use total rows only for match score, format and date |
| `team_id` is per appearance | 864 of 985 names have more than one id. B8 Esports has 308 | Resolve teams by name and alias. Two names differ only by case (`BETBOOM TEAM` / `BetBoom Team`) |
| `team1` isn't neutral | team1 won 55.2% of matches (CI 54.3-56.1) and 54.3% of map 1s in valid BO3s | Never treat slot A as a random team |
| Forfeits and partial maps | 10 BO3s at 1-0 or 0-1, 9 maps at 1-0, two maps at 12-x | Reject scores that don't fit MR12 (13-x, or 16+3k in overtime) |
| Missing fields | 90 map rows have no map name, 35 have no rounds | Reject the series and count it |
| Docs don't match the file | The README lists `team1_win1` and `tournaments.csv(tournament_id, tournament_name)`. The file has `team1_win` and a single `tournament` column | Trust the file, and check columns on ingest |

## BO3 validation

Same rules as the prototype: 2 maps at 2-0, or 3 maps where maps 1 and 2 have different winners. On top of that, every map needs a name and round scores, the map count must match the score, map winners must add up to the match score, no map can repeat, and round scores must fit MR12.

| Rejected because | BO3 matches |
|---|---|
| No map rows | 4,096 |
| Map rows missing or extra | 966 |
| Map without rounds or name | 34 |
| Impossible order (one team won maps 1 and 2 of a 2-1) | 25 |
| Score 1-0 or 0-1 | 10 |
| Implausible round score | 4 |
| Duplicate `match_id` | 4 |
| Map winners disagree with match score | 3 |
| Same map twice | 1 |
| **Valid** | **4,049 (2,388 at 2-0, 1,661 at 2-1)** |

## First-map analysis vs reference

All tiers mixed, Wilson 95% intervals. The reference is the prototype CSV (bo3.gg, top-50 teams, Mar to Sep 2025).

| Metric | Kaggle v9, all tiers | Reference | HLTV 2022 |
|---|---|---|---|
| Series with a decider | 1,661/4,049 = 41.0% (39.5-42.5) | 394/904 = 43.6% | 42% |
| 2-1 series won by the map 1 winner | 814/1,661 = 49.0% (46.6-51.4) | 198/394 = 50.3% (45.3-55.2) | |
| Map 1 winner won the series | 3,202/4,049 = 79.1% (77.8-80.3) | 708/904 = 78.3% (75.5-80.9) | 78.7% |
| Higher-ranked team won the decider (and both splits) | Not possible: no rank or Elo yet | 227/394 = 57.6% | |
| Picker won map 1 or 2, own-pick conversion | Not possible: no picks | 438/904, 521/903, 316/438, 392/466 | 74%, 83% |

The results agree: every comparable Kaggle number sits within or right next to the reference interval. Splitting at March 2026 gives the same picture (map 1 winner: 78.6% before, 80.9% after; 2-1 map 1 winner: 49.0% and 49.1%).

### By tier

| Metric | Tier 1 | Tier 2 | Tier 3 |
|---|---|---|---|
| Valid BO3s | 2,555 | 1,336 | 158 |
| Series with a decider | 40.8% (38.9-42.7) | 41.9% (39.3-44.6) | 36.7% (29.6-44.5) |
| 2-1 series won by the map 1 winner | 47.9% (44.9-51.0) | 51.2% (47.1-55.4) | 46.6% (34.3-59.2) |
| Map 1 winner won the series | 78.7% (77.1-80.3) | 79.6% (77.3-81.6) | 80.4% (73.5-85.8) |
| team1 slot won map 1 | 55.1% (53.1-57.0) | 52.6% (49.9-55.3) | 55.1% (47.3-62.6) |

Deciders are less common from March 2026: 42.0% before and 37.6% after overall, with the drop in every tier (tier 1 41.7% to 37.9%, tier 2 42.7% to 39.1%). So tier mix doesn't explain it, which corrects the note here from 5 November. The scrape batch changes at the same time, so a change in which matches got captured can't be ruled out. There's no sign yet that this is a real shift in the game.

## Sources for picks and bans

Checked 2026-11-06.

| Source | Picks and bans | Can VetoQL publish results? | Verdict |
|---|---|---|---|
| Liquipedia (MediaWiki API or LiquipediaDB) | No: none on 13 sampled pages. LiquipediaDB Basic and Premium are "temporarily unavailable" (author's screenshot), and LiquipediaDB draws on the same wiki content, so a key is unlikely to add vetoes | Yes, CC BY-SA 3.0 | Use for results, not vetoes |
| bo3.gg | Yes: picks, bans and deciders per match, the origin of the prototype CSV | Unknown. `robots.txt` disallows `/api/`, and the site footer links no terms of use | **Ask `support@bo3.gg` for permission first.** Draft in `docs/bo3gg-data-request.md` |
| esportsodds | Yes, back to 2020 | Only on Pro at $299 a month, with the right ending when the plan ends. Standard is $99 a month with no public display. Sandbox is evaluation only | Rejected: too expensive for a non-commercial project |
| Cito API | Yes, has a veto endpoint | Independent aggregator with no rights-cleared feed. Free tier reaches back 30 days | Rejected: free tier can't give history, and paying doesn't clear the rights |
| GRID Open Access | Unconfirmed | Its page now lists commercial, custom-priced plans only | No longer an option as far as the site shows |
| CounterQuant (Hugging Face `KEDevO`) | Schema had veto steps | The pages and API return 401, and the author's public list holds only a crypto dataset | Unavailable |
| PandaScore | Not confirmed | Free plan covers results and context data | Low priority: nothing suggests it has vetoes |
| HLTV | Yes | Scraping isn't allowed | Hard rule: no |

### Veto data without a permission

Even with no permission, some real veto facts are available from Liquipedia:

- Which maps were played, and in what order.
- The decider, even when it wasn't played (146 of 146 sampled).
- Which maps were banned, as the active pool minus the listed maps. This depends on knowing the pool for each date, and it hasn't been built or tested.

It can't say **which team** picked or banned a map. That makes `map[1].picker`, one of the headline examples, dependent on a bo3.gg agreement for any public use. The prototype CSV can still drive development and tests.

## Before Milestone 2

1. Author sends the data request to bo3.gg.
2. Author picks the contact details for the Liquipedia User-Agent (`VETOQL_CONTACT`). The terms ask for them.
3. Measure Liquipedia coverage against a random sample of Kaggle series, by tier and year.
