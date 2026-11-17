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
| no played maps | No map played, and no forfeit marker |
| team missing or placeholder | Empty code, `tbd`, `bye`, or markup in the code |
| not a team match (...) | A 1v1 (`SoloOpponent`) or other non-team opponent |
| series not decided | Nobody reached the wins the format needs |
| map outside the competitive pool | Aim, fun or showmatch maps. The pool is Ancient, Anubis, Cache, Dust2, Inferno, Mirage, Nuke, Overpass, Train and Vertigo |
| map without a winner | Equal round scores on a played map |
| played map after an unplayed one | Map order can't be trusted |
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

- **Speed:** queries through the `team_series` view take about 1.6 s at this size (reverse sweeps, 129,000 team rows). Indexing or materialising is Milestone 6 work.
- **Strength:** Elo ratings are added from version `lp_cdb1a611b566` on (`docs/elo.md`). `lp_1af15d470c5f` has none.
- **Rebrand detection:** each team code is checked at its first and last use only. A code that changed team in between and then changed back would be missed.
- **Sources:** Liquipedia only. The Kaggle cross-check and the prototype dataset (for the reference results) are still to be built.

## Current version: `lp_cdb1a611b566`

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
