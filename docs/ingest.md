# Ingest

How a dataset version is built from Liquipedia, what gets rejected and why, and what the current version holds. The code is the `ingest` module (`io.github.arsenihv.cs2ql.ingest`). The design decisions are in `docs/decisions.md`.

## Running it

Docker must be running. Start the local database, then build and load:

```powershell
docker compose up -d
gradlew.bat :ingest:run --args="liquipedia"
```

| Flag | Effect |
|---|---|
| `--offline` | Use only the response cache in `data/liquipedia_cache/`, and fail on anything not cached. Repeat runs make no requests |
| `--dry-run` | Build and report, but don't load |
| `--examples` | Print three example match ids for each rejection reason |

| Variable | Default |
|---|---|
| `CS2QL_DB_URL` | `jdbc:postgresql://localhost:5432/cs2ql` |
| `CS2QL_DB_USER`, `CS2QL_DB_PASSWORD` | `cs2ql` |
| `CS2QL_CONTACT` | Project and author GitHub URLs, sent in the User-Agent |

Each version goes into its own schema, `lp_` plus the first 12 hex digits of its content hash. Loading the same content again is recognised and skipped. Different content never overwrites an existing schema.

## Pipeline

1. **Events:** members of `Category:CS2 Tournaments`. Tier, LAN or online, and finished are read from their categories.
2. **Match pages:** members of the hidden `Category:Pages storing into original match table`. Each one belongs to the finished event whose title is its longest prefix, which catches subpages like `/Stage 2`.
3. **Fetch:** page wikitext, 50 pages per request, at most one request every 2.5 seconds. Every response is cached.
4. **Parse:**
   - Matches are read with balanced-brace template parsing, after wiki comments are removed.
   - A match's id is its container id plus its key, the scheme Liquipedia's own match pages use.
   - Rounds come from total scores, or from halves plus overtime halves.
5. **Times:** zone abbreviations are read from Liquipedia's Commons `Module:Timezone/Data`. `played_on` is the UTC date when the start time is known.
6. **Teams:**
   - Codes resolve through `action=expandtemplates` on `{{Team|code|date}}`, batched, at most one call every 30 seconds, and cached per code and date.
   - A team is its page title.
   - Codes that point to different pages over time resolve at every date they're used.
7. **Validate:** each match becomes a series or a named rejection (see below).
8. **Load:** teams, aliases, events, series and maps go in with ids in a fixed order. `dataset_versions` gets the capabilities, row counts, rejection counts and hash.

## Rejection rules

Nothing is dropped silently: every rejected match is counted under one of these reasons.

| Reason | Meaning |
|---|---|
| forfeit | No map played, and an opponent is marked W, FF, L or DQ |
| not finished | No finished flag and no played map, e.g. an empty bracket slot |
| before CS2's release (2023-09-27) | Played on CS:GO |
| map without name or rounds | A played map lacks a name, has the name `Unknown`, or lacks round scores |
| format unclear (n map slots) | Only 1, 3 or 5 slots fix the format. Two slots can't tell a BO2 from a BO3 2-0 that doesn't list its decider |
| no usable date | Missing or impossible date |
| default or advantage map | A played map named `Default`, as used for map advantages and default wins |
| map forfeited or overturned (W/FF score) | A played map scored `W`, `FF`, `L` or `DQ`. Its round halves, if any, show who won on the server, not who was awarded the map (e.g. Heroic vs NIP, ESL Pro League S20) |
| no played maps | No map played, and no forfeit marker |
| team missing or placeholder | Empty code, `tbd`, `bye`, or markup in the code |
| not a team match (...) | A 1v1 (`SoloOpponent`) or other non-team opponent |
| series not decided | Nobody reached the wins the format needs |
| map outside the competitive pool | Aim, fun or showmatch maps. The pool is Ancient, Anubis, Cache, Dust2, Inferno, Mirage, Nuke, Overpass, Train and Vertigo |
| map without a winner | Equal round scores on a played map |
| played map after an unplayed one | Map order can't be trusted. A map counts as played when `finished` is `true`, `t`, `yes`, `y` or `1`, or a near-typo of `true` (`ture`, `trrue`) |
| map played after the series was decided | Map order can't be trusted |
| duplicate content | Same date, teams, maps and scores as a series already kept |
| team code unresolved | The code's template doesn't exist |
| same team on both sides | Both codes resolve to the same team |

## The first version: `lp_1af15d470c5f`

Built 2026-11-17 from 4,651 pages. Parsing found 74,138 matches.

| Measure | Value |
|---|---|
| Series | **64,464**: BO3 43,736, BO1 20,353, BO5 375 |
| By event tier | S 2,361, A 1,562, B 16,267, C 44,274 |
| Maps | 126,373 played, 26,487 unplayed |
| Teams, aliases, events | 7,389, 15,274, 4,166 |
| Dates | 2023-09-27 to 2026-11-17 |
| Rejected | 9,674 |

| Rejected because | Matches |
|---|---|
| forfeit | 3,904 |
| not finished | 3,195 |
| before CS2's release | 755 |
| map without name or rounds | 580 |
| format unclear (2 map slots) | 437 |
| no usable date | 190 |
| default or advantage map | 184 |
| no played maps | 139 |
| team missing or placeholder | 120 |
| not a team match (SoloOpponent) | 91 |
| series not decided | 23 |
| map outside the competitive pool | 15 |
| map without a winner | 15 |
| played map after an unplayed one | 15 |
| map played after the series was decided | 8 |
| duplicate content | 2 |
| format unclear (7 map slots) | 1 |

**Sanity checks in SQL**, against the reference figures in `docs/reference-results.md`:

| BO3s | Map 1 winner wins the series | 2-1s won by the map 1 winner | Deciders |
|---|---|---|---|
| All tiers (43,736) | 80.2% | 49.4% | 39.1% |
| S and A tier (3,113) | 79.2% | | |
| Reference: prototype, top-50 teams (904) | 78.3% | 50.3% | 43.6% |

- 26,078 of 26,647 BO3 2-0s (97.9%) list their unplayed decider, so `decider_map` is close to complete.
- The run is deterministic: two runs gave the same hash. A bug where `Set.of` iteration order changed the order of matches between JVM runs was caught by a test and fixed.

## Known limits

- **Speed:** queries through the `team_series` view take about 1.6 s at this size (reverse sweeps, 129,000 team rows). `team_series` has since been materialised (migration V2, `docs/verification.md`).
- **Strength:** Elo ratings are added from version `lp_cdb1a611b566` on (`docs/elo.md`). `lp_1af15d470c5f` has none.
- **Rebrand detection:** each team code is checked at its first and last use only. A code that changed team in between and then changed back would be missed.
- **Sources:** Liquipedia only. The Kaggle cross-check and the prototype dataset (for the reference results) are still to be built.

## Second version: `lp_cdb1a611b566`

The same series as `lp_1af15d470c5f`, plus 103,831 Elo ratings in `team_strength` (established teams only), with `strength` set to "elo", `elo` set to true, and the Elo settings in `dataset_versions.capabilities`. The ratings are part of the hash, so this is a new version.

## Prototype source

The prototype CSV (`data/map_picks_last6m_top50.csv`: bo3.gg data, Mar to Sep 2025, research and tests only) loads through the same loader. It exists so the product can reproduce `docs/reference-results.md`.

```powershell
gradlew.bat :ingest:run --args="prototype"
```

- **Rules:** the reference rules, ported from `research/m1/prototype.py`. `map_order` is a veto step and becomes play order. Picks and the decider go into `maps.picker_team_id` and `veto_steps`. Teams are identified by name.
- **Strength:** the source's rank, stored as `-rank`, with capabilities strength "rank" and elo false. So `stronger` works on it, but `control strength` is rejected.
- **No times:** same-day series are ordered by `match_id`.
- **Version `prototype_738eb0d2f77d`:**
  - 1,032 matches from 2,412 rows, giving 1,007 series: BO1 87, BO3 904, BO5 16.
  - 25 rejected, with the same reasons and counts as the Python loader.
  - 185 teams and 2,014 rank ratings.
- **The check:** `ReferenceResultsTest` loads it into PostgreSQL 18 through Testcontainers, runs the SQL of Q01, Q02, Q03, Q04, Q07, Q08, Q10, Q11 and Q12 from `docs/examples.md`, plus a formats-and-deciders query, and compares every number with the reference. All 10 checks pass.

## Legacy build: `lp_9ca9818f5795`

The default version since 2026-11-19 is `lp_5786f7df2c0b`, from the first refresh (see "Monthly refresh" below). This section describes the last version the legacy `liquipedia` command builds.

Built after the cross-check found two parsing problems:
- **`finished` typos:** variants like `finished=t` or `ture` (84 maps) had been read as unplayed. That wrongly rejected series such as SAW vs FaZe, IEM Cologne 2024.
- **Forfeited or overturned maps:** 124 maps scored `W`/`FF` still have their original round halves. Those halves had been used to pick a winner. 50 series that the previous versions accepted had a forfeited or overturned map and possibly a wrong winner. They're now rejected.

| Measure | Value |
|---|---|
| Series | **64,451**: BO3 43,727, BO1 20,349, BO5 375 |
| Rejected | 9,687, including 558 "map forfeited or overturned" (most of them were previously counted under "map without name or rounds", now 94) |
| Teams | 7,393 |
| Elo ratings | 103,799, with both teams rated in 45,464 series (70.5%). Same settings (`docs/elo.md`) |

Earlier versions (`lp_1af15d470c5f`, `lp_cdb1a611b566`, `lp_1e7dadd59365`) may still be in a local database. Each one stays valid for its own content, and new work uses this one.

## Cross-check with Kaggle

```powershell
gradlew.bat :ingest:run --args="crosscheck-kaggle"
```

`KaggleCrossCheck` joins every complete Kaggle series (`data/cs2_all_tiers_games.csv`, v9) to a Liquipedia series without using team names: same date within a day, and the same maps with the same unordered round scores. It then compares team names, map order, map winners and format, and counts every disagreement by kind. Kaggle series with no exact join get a looser second pass (same date, maps and teams, different scores).

Result against `lp_9ca9818f5795`:

| Measure | Count | Share |
|---|---|---|
| Complete Kaggle series | 4,964 | |
| **Joined to Liquipedia** | **4,874** | **98.2%** |
| ...map winner differs | 3 | 0.06% of joined |
| ...format differs | 19 | 0.39% |
| ...team names don't match | 108 | 2.2% (naming: sponsor tags such as `kONO.ECF`, renames, spellings) |
| ...map order differs | 125 | 2.6% |
| ...of which Kaggle's order is impossible (one team won maps 1 and 2 of a 2-1) | 25 | **all 25 valid on Liquipedia** |
| Not joined: same teams, date and maps, different round scores | 49 | 1.0% of Kaggle |
| Not joined: no Liquipedia series | 25 | 0.5% |
| Ambiguous: several Liquipedia series fit | 16 | 0.3% |
| Liquipedia series in Kaggle's date range that Kaggle lacks | 58,121 | |

**Reading:**
- **Coverage:** Liquipedia covers Kaggle almost entirely (98.2% exact, 99.2% counting the score disagreements), and has about 12 times as many series in the same period.
- **Results:** where both have a series, they agree on who won almost always (99.94% of joined series).
- **Map order:** disagreements are 2.6%. Every order that's provably wrong is wrong in Kaggle. Liquipedia also sided with the independent source in all 10 disputes checked in Milestone 0. So Liquipedia's order is the one to trust.
- **The 25 not joined:** they include matches Liquipedia's own rules reject or records differently.

## Monthly refresh

Run it once a month. It never edits a loaded version: it builds a new one next to the old ones, so permalinks to old versions keep working.

```bash
./gradlew :ingest:run --args="refresh"
```

What it does, in order:

1. **Live listing**, never from the request cache: CS2 events with their tier, LAN and status categories, then every match page with its latest revision id (`generator=categorymembers&prop=info`), then the revision of `Module:Timezone/Data` on the commons wiki. The hidden match category holds 19,619 pages (November 2026), most of them CS:GO-era. Only pages owned by a finished CS2 event go into the snapshot, about 4,700.
2. **Move log** (`list=logevents&letype=move`, namespace 0) from where the previous refresh stopped. The first refresh reads from CS2's release (2023-09-27).
3. **Revisions by id**: only revisions not yet in `data/liquipedia_revisions/` are fetched, 50 per request (`revids=`). A revision never changes, so this store never expires.
4. **Team codes**: only new (code, date) pairs are expanded, 30 s apart. A cached expansion can still name a team's old page title. Team titles that the move log would rename are checked live in one `redirects=1` request per 50 titles, and a title becomes its new one only if the wiki redirects it today. The move log alone gets this wrong: editors sometimes move a page aside and create a new one under the old title (Metizport), or move a page into an archive title. The checked redirects go into the snapshot, so a rebuild needs no network.
5. **Offline build** of the whole version from the snapshot, with Elo over the full history and the same settings. The snapshot goes to `data/liquipedia_snapshots/<version>.json`.
6. **Change report** against the current default version, then a load. The new version is **not** made the default.

Options:

| Option | Effect |
|---|---|
| `--list-only` | Steps 1 and 2 only, then the request budget. Fetches no pages and loads nothing |
| `--snapshot FILE` | Rebuild a snapshot offline. It fails if a revision or a team expansion is missing |
| `--accept-changes` | Load even though the report says stop |
| `--dry-run` | Build and report, but don't load |

Exit codes: 0 for loaded or no change, 2 for usage or database problems, 3 for stopped for a look.

### Request budget

Measured on 2026-11-19 with `--list-only`:
- Listing: 82 requests. Most of these are the 19,619-page match listing and the category pages of 4,600 events.
- Move log since 2023-09-27: 11 requests for 1,816 moves.
- Wall time: 4 minutes at one request per 2.5 s.

First full refresh, measured on 2026-11-19: 190 requests in 10.5 minutes. That was 82 listing requests, 11 for the move log, 95 revision batches (4,653 pages) and 2 team-code batches. A rerun an hour later took 84 requests in 4.5 minutes: the listing, 1 move-log request, no revisions and 1 redirect check (29 team titles). So the listing is the fixed cost of a refresh. Later refreshes add only the revisions that changed. The page-edit study (`research/refresh/page-edits.md`) suggests 5 to 25 batches a month; replace that with the first monthly run's number. New team pairs add 30 s per batch of expansions.

The first refresh stopped at 5.54% changed series, all of them team renames, before renames were checked against the wiki's redirects and kept out of the share (`docs/decisions.md`, 2026-11-19). The rerun found 52 added series, 27 changed (events of new subpages taking over matches by longest title prefix, such as `Winline Star Series` to `Winline Star Series/Season 4`), 0 removed, and 2,665 renamed only, from 24 team renames. The headline numbers moved by 0.01 points. It loaded as `lp_5786f7df2c0b`, which isn't promoted yet.

### Reading the report

- **Series added, removed and changed**, by match id, with up to 10 examples. Each change lists the fields that differ (date, event, format, teams, score, winner, maps). Loose matches have ids that start with their page title, and page moves are applied to them, so a moved page isn't counted as removed and added.
- **Renamed only**: series that match once the team redirects and event moves are applied to the old version. They're listed with a count per rename, and they don't count toward the stop.
- **Rejections by reason**, before and now. A jump in one reason, such as "no round scores", points at a parser problem.
- **Headline numbers**: the map 1 winner's BO3 win rate and the decider rate, before and now. They should move by a fraction of a point.
- **Elo calibration on the new months**: log loss and Brier on established ratings after the old version's last date. Coin flip is 0.6931; the tuned test log loss was 0.6478.
- **Kaggle cross-check**, if `data/cs2_all_tiers_games.csv` is newer than the default version.

**When to stop:** if more than 1% of the series accepted before changed or vanished, the refresh doesn't load and exits with 3. That usually means a site-wide template change broke the parser. Look at the examples. If the changes are real corrections, rerun with `--accept-changes`. If they're a parser problem, fix the parser, add a test and rerun; the stored revisions make the rerun free.

"No change" means the build has the same hash as the default version, so nothing is loaded. Bot edits that change no series give the same hash.

### Promote or roll back

Check the new version with the CLI (`-d lp_<hash>`), then make it the default:

```bash
./gradlew :ingest:run --args="promote lp_<hash>"
```

Promotion sets `promoted_at` (migration V3), and the version promoted most recently is the default. With none promoted, the newest Liquipedia version is the default. So before the first refresh loads a version, it promotes the current default; otherwise loading would make the unchecked version the default. To roll back, promote the previous version again. The API re-reads the version list within a minute. Permalinks name their own version and never change.

### Known limits

- If a moved team's old title is later reused by a different team, cached expansions from before the move are mapped to the wrong team. This hasn't been seen yet; the change report would show it as changed teams.
- The team-expansion cache (`data/liquipedia_team_expansions.json`) is part of what a snapshot needs. Deleting it makes an offline rebuild impossible until the expansions are fetched again.
