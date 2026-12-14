# Team strength (Elo)

One overall rating per team, used only as a hidden statistical control. It's never shown as a ranking: team pages and match predictions are non-goals. It powers three things in `docs/language.md`:

- **`control strength`:** next to the observed rate, the rate the teams' ratings predicted. The difference is what's actually surprising.
- **`stronger` and `weaker` roles:** the team with the higher or lower rating before the series.
- **`elo(t)`:** a team's rating before the series, for filters.

Code: `ingest/.../strength/Elo.java`, `Calibration.java` and `EloTuning.java`. Ratings are computed at ingest, stored in `team_strength`, and part of the dataset hash.

## How it works

| Rule | Detail |
|---|---|
| No leakage | A series' ratings come only from series earlier in canonical order, never its own maps. A test flips a series' own result and a later one and checks its ratings don't change |
| Per map | p = 1 / (1 + 10^((opponent − team) / 400)) is the chance of winning one map, the p of the baseline model. Each played map updates both teams, and the updates are applied together after the series |
| One rating per team | No per-map ratings: map results depend heavily on who picked the map, so per-map ratings would mostly measure picks (author's decision, 2026-11-17) |
| Starting rating by tier | A team starts by the tier of the first event it appears in: S at 1725, A at 1575, B at 1425, C at 1275. Tiers rarely meet, so a common start would leave them mixed for a long time |
| New teams | K doubles for a team's first 20 maps |
| Provisional ratings | A rating built on fewer than 10 maps is stored as missing. Queries needing it exclude the row and count it, as the undefined-values rule says |
| Determinism | Same canonical order, fixed settings, ratings rounded to 3 decimals and included in the hash |

## Settings, chosen from evidence

`EloTuning` scored 144 settings on map predictions between established teams from 2024-03-01 to 2025-08-31, then reported the winner on 2025-09-01 onward, which it never saw. The months before March 2024 are burn-in. The provisional threshold and new-team period were fixed in advance, so every setting is scored on the same maps.

| Setting | Grid | Chosen |
|---|---|---|
| K | 8, 12, 16, 24, 32, 48 | **16** |
| New-team K factor | 1, 1.5, 2, 3 | **2** |
| Tier spread (start step) | 0, 100, 150, 200, 250, 300 | **150** |
| New-team period | fixed | 20 maps |
| Provisional below | fixed | 10 maps |

The winner sits inside the grid, not at an edge. The first, narrower grid had its best value at an edge, so it was widened.

```powershell
gradlew.bat :ingest:run --args="liquipedia --offline --dry-run --tune-elo"
```

| Window | Maps | Log loss | Brier |
|---|---|---|---|
| Tuning (2024-03 to 2025-08) | 45,087 | 0.6526 | |
| **Test (2025-09 on)** | **41,046** | **0.6478** | **0.2283** |
| Coin flip | | 0.6931 | 0.2500 |
| Worst setting on tuning (K 8, factor 1, spread 300) | | 0.6842 | |

**Calibration on the test window.** Each map is counted from both teams' side, which cancels the slot bias (the higher seed tends to be listed first):

| Predicted map win chance | Maps | Mean predicted | Actual |
|---|---|---|---|
| 0.0-0.1 | 154 | 0.084 | 0.117 |
| 0.1-0.2 | 1,619 | 0.163 | 0.171 |
| 0.2-0.3 | 5,987 | 0.259 | 0.257 |
| 0.3-0.4 | 13,394 | 0.355 | 0.364 |
| 0.4-0.5 | 19,892 | 0.452 | 0.449 |
| 0.5-0.6 | 19,892 | 0.548 | 0.551 |
| 0.6-0.7 | 13,394 | 0.645 | 0.636 |
| 0.7-0.8 | 5,987 | 0.741 | 0.743 |
| 0.8-0.9 | 1,619 | 0.837 | 0.829 |
| 0.9-1.0 | 154 | 0.916 | 0.883 |

From 0.1 to 0.9 the ratings are within about one percentage point. The extreme bins are slightly overconfident, but they hold very few maps.

| Event tier, test window | Maps | Log loss | Brier |
|---|---|---|---|
| S | 2,250 | 0.6540 | 0.2309 |
| A | 1,191 | **0.6908** | 0.2477 |
| B | 13,127 | 0.6480 | 0.2285 |
| C | 24,478 | 0.6450 | 0.2270 |

A-tier maps are barely better than a coin flip. That may be a small, mixed sample (1,191 maps), or A-tier events may bring together teams that rarely meet. Tracked as a known limit.

## Checks in SQL on `lp_cdb1a611b566`

Observed and expected rates use the SQL patterns from `docs/examples.md`. These checks ran before the statistics layer existed, so they are point estimates without intervals.

| Query | Rows | Observed | Expected from ratings |
|---|---|---|---|
| Higher-rated team wins a BO3 | 33,005 | 0.6454 | 0.6647 |
| Q01: in a 2-1, the map 1 winner wins (expected = its chance on map 3) | 13,449 (3,640 excluded, no rating) | 0.4950 | 0.4948 |
| Q05: BO3 after losing a series within 3 days | 20,598 (4,190 excluded) | 0.5028 | 0.4916 |

- **Q01:** the map 1 winner's 49.5% is exactly what strength predicts. There's no sign of momentum beyond team strength.
- **Q05:** teams coming off a recent loss do slightly better than expected. There's no sign of fatigue.
- **Series odds:** the model's BO3 chance, p²(3 − 2p), overstates the favourite by about 2 points (66.5% expected, 64.5% observed), although map-level calibration is good. The formula assumes independent maps. They aren't: the underdog picks its best map. Queries warn about this (W111) instead of correcting it; `docs/decisions.md` says why.

Coverage: 103,831 ratings are stored. Both teams are established in 45,478 of 64,464 series (70.5%). The rest are excluded from strength-controlled queries and counted.

The current version, `lp_9ca9818f5795` (after the cross-check fixes in `docs/ingest.md`), uses the same settings: 103,799 ratings, both teams rated in 45,464 of 64,451 series (70.5%). The checks above weren't rerun on it. It differs by 13 series net, so they shouldn't move.

## Known limits

- **Rosters:** a team is its Liquipedia page, so a rebuilt roster keeps the old rating. There's no decay for inactivity yet.
- **Same-day order:** series with unknown start times fall back to event and match id within a day, so the order of a team's two same-day series can be wrong.
- **Burn-in:** ratings before about March 2024 rest on little history.
- **Series odds:** the independent-maps assumption (above).
