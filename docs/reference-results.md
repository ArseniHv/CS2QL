# Reference results

These numbers come from the prototype CSV, and the product must reproduce them. The reference tests check them on every local build (query (a) gives 198/394). Never change a number here to make a test pass without an entry in `docs/decisions.md` explaining why.

## Source and validation

- **Data:** `map_picks_last6m_top50.csv` from [lc-leonardo/cs2-match-prediction](https://github.com/lc-leonardo/cs2-match-prediction). The data comes from bo3.gg and covers 2025-03-25 to 2025-09-12, with teams chosen as the top 50 by earnings. Download steps are in `data/README.md`.
- **Reproduce:**
  - Original script: `python research/bo3_first_map.py data/map_picks_last6m_top50.csv` (reproduced exactly on 2026-11-06).
  - Through the product: the Java ingest loads the CSV (`gradlew.bat :ingest:run --args="prototype"`), and `ReferenceResultsTest` runs the hand-written SQL from `docs/examples.md` on PostgreSQL 18. All checks passed on 2026-11-17. The test is skipped where the CSV is missing, such as in CI, because the CSV can't be committed.
- **Validation:**
  1. Group rows by `match_id` and sort by `map_order`. In this file `map_order` is a veto step, not play order: 3 and 4 are picks and 7 is the decider.
  2. Keep series whose steps are unique and whose winners took part in the match.
  3. Each kept series must be either 2 maps at 2-0, or 3 maps where maps 1 and 2 have different winners, map 3 is labelled decider and no earlier map is.
  4. This takes 1,032 matches to **904 valid BO3s: 510 at 2-0 and 394 at 2-1**.

## Results

Wilson 95% intervals. The coin-flip baseline assumes every map is a 50-50.

| Metric | Result | 95% CI | Coin-flip baseline |
|---|---|---|---|
| Series with a decider | 394/904 = 43.6% | 40.4-46.8 | 50% |
| 2-1 series won by the map 1 winner | 198/394 = 50.3% | 45.3-55.2 | 50% |
| Map 1 winner won the series | 708/904 = 78.3% | 75.5-80.9 | 75% |
| Higher-ranked team won the decider | 227/394 = 57.6% | 52.7-62.4 | none |
| ...after winning map 1 | 123/215 = 57.2% | 50.5-63.6 | none |
| ...after losing map 1 | 104/179 = 58.1% | 50.8-65.1 | none |
| Picker won map 1 | 438/904 = 48.5% | 45.2-51.7 | 50% |
| Picker won map 2 | 521/903 = 57.7% | 54.4-60.9 | 50% |
| Won map 1 on own pick, won series | 316/438 = 72.1% | 67.8-76.1 | 75% |
| Won map 1 on opponent's pick, won series | 392/466 = 84.1% | 80.5-87.2 | 75% |

"Rank" is the prototype's `team_A_rank` and `team_B_rank`. Its meaning isn't verified, so treat it as a rough proxy. The product uses Elo instead.

## Outside checks

- **HLTV's 2022 analysis of 178 BO3s:** 78.7% conversion, 42% deciders, 74% own pick and 83% opponent's pick.
- **Kaggle v9:** 4,049 valid BO3s across all tiers. It gives 79.1% for the map 1 winner and 41.0% deciders. Details are in `research/milestone0_data_check.md`.
