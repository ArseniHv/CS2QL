# Team codes and what the full pull contains

Date: 2026-11-17. Scripts: `research/m2/team_codes.py` (resolve codes) and `research/m2/pull_stats.py` (count what the pages hold). Outputs, both gitignored: `data/liquipedia_team_codes.csv` and `data/liquipedia_team_expansions.json`.

```powershell
python research/m2/team_codes.py --kaggle data/cs2_all_tiers_games.csv
python research/m2/pull_stats.py
```

## Verdict

**Team codes are solved.** All 8,348 codes used in dated CS2 matches resolve to a Liquipedia team page, 7,723 teams in all. A team's page title is its identity. Its codes and display names become aliases.

The first full pull also shows the dataset is much bigger than Kaggle's: **66,675 finished matches with played maps, 44,789 of them BO3s.** Kaggle had 4,049 valid BO3s. 98.9% of those matches have a map name and round score on every played map.

## How codes resolve

Matches name teams with `{{TeamOpponent|code}}`. The data behind codes isn't stored as readable wiki pages on either the CS wiki or Liquipedia Commons, so the only reliable way to resolve a code is to let Liquipedia render it:

```text
action=expandtemplates, text={{Team|tl|2025-01-29}}
-> ...<span class="team-template-text">[[Team Liquid|Team Liquid]]</span>...
```

- **Identity:** the link target (`Team Liquid`) is the team's page.
- **Name:** the display text is the team's name at that date.
- **Dates:** the date argument picks the version of the template in force then, so rebrands resolve correctly.
- **Batching:** many templates go in one POST, and calls are limited to one every 30 seconds (the terms' limit for `action=parse`, applied here to be safe).
- **Caching:** results are cached per code and date, so adding codes costs only the new ones.

Each code is expanded at the first and the last date it appears: 13,609 code-date pairs.

## Results

| Measure | Value |
|---|---|
| Opponent slots in finished matches | 141,886 (141,704 team, 182 1v1) |
| Distinct team codes | 8,373 (8,348 used in dated matches) |
| Codes resolved | **8,348 / 8,348** |
| Distinct teams (pages) | 7,723 |
| Teams with more than one code | 550 (up to 5, e.g. KRÜ Esports) |
| Codes that point to a different page over time | 56, e.g. `1win`: 1win → 1w Team; `33`: 33 → TPuDCATb TPu |
| Codes whose display name changes but page stays | 6, mostly capitalisation |
| Kaggle team names matching a Liquipedia page or name | 908 / 985, covering 22,194 / 22,796 slots (97.4%) |

The Kaggle names that don't match are sponsor names and academy or staff teams, such as Betclic (96 slots), BET-M 33 (89) and Aurora Young Blood (51). A small hand-made alias table will cover the cross-check.

## What the pull contains

All finished CS2 match pages: 4,651 pages, all from the cache.

| Finished matches | Count |
|---|---|
| With two team opponents | 70,852 |
| ...with played maps | **66,675** |
| ...every played map has a name and round scores | 65,918 (98.9%) |
| ...listing unplayed maps too | 27,669 |
| Forfeits (no played maps) | 4,012 |
| No played maps, not marked as a forfeit | 165 |
| Date not parsable | 190 |
| Duplicates (same date, teams and maps) | 4 |
| 1v1 showmatches (excluded) | 91 |

| Format (from map slots) | Matches with played maps |
|---|---|
| BO3 | 44,789 |
| BO1 | 20,900 |
| BO5 | 548 |
| BO2 | 437 (not a v1 format) |
| 7 slots | 1 (malformed) |

| Year | 2023 | 2024 | 2025 | 2026 |
|---|---|---|---|---|
| Matches | 5,608 | 22,440 | 22,787 | 19,827 |

## Parsing traps found

| Trap | Fix |
|---|---|
| Opponent templates contain nested templates for substitutions (`{{TeamOpponent|gun5|substitutes={{PlayerSubstitutions...}}}}`). A simple regex missed about 3,400 matches | Parse templates with balanced braces, and split arguments only at the top level |
| A wiki comment inside a code (`housebets<!--`) commented out the rest of a 300-template expansion batch, leaving 42 codes "unresolved" | Strip `<!-- ... -->`, including unclosed comments, before parsing |
| Dates are written as `January 29, 2025`, `Oct 12, 2026`, `Sept 3, 2025` or `2025-01-29` | Parse full and short month names. Count unparsable dates instead of crashing |
| Caching whole batches meant one new code shifted every batch and re-expanded all of them (about 25 minutes) | Cache each code-date pair on its own |
| Codes can be given by name: `template=tl`, `team=tl` | Read the first positional argument, or a `template` or `team` argument |

## What this means for ingest

1. **Teams:**
   - A team's identity is its Liquipedia page title.
   - Its aliases are its codes and display names, with dates.
   - The 56 codes that switch page get resolved per match date, not once.
2. **Rows to load:** matches with two team opponents and at least one played map, in BO1, BO3 or BO5.
3. **Rows to reject, with counts by reason:** forfeits, BO2s, 1v1s, unparsable dates and duplicates.
4. **Still to check:**
   - Match identity: Liquipedia has bracket ids plus match keys such as `R01-M001`, which may be steadier than date, teams and maps.
   - Whether any 2023 matches come from before CS2's release (27 Sep 2023).
