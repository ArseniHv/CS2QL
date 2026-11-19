# Example queries

Twenty questions, each written as a CS2QL query with the SQL it should compile to. The SQL is hand-written against `db/src/main/resources/db/migration/V1__schema.sql`, and `research/m1/run_examples.py` runs every block on PostgreSQL 18 with the prototype data loaded. The result lines below come from that run. Milestone 3 uses these as differential tests: compiled query vs this SQL on the same data.

**Conventions**

- Values the user typed are bind parameters (`$1`, `$2`, ...): dates, numbers, scores, team ids, map names and patterns. Values from closed sets are inlined, because they're part of the query's shape: format (`'bo3'`), veto actions, `W`/`L`, and history window sizes.
- Teams are bound as ids. The runner resolves `team(Vitality)` through the `teams` table.
- `k` counts rows where the measure holds and `n` counts eligible rows. Each `excluded_<reason>` column counts rows dropped because a value was missing from the data. In grouped queries, a `NULL` group key holds the rows whose key was missing.
- `expected` is the strength baseline from `control strength`. The prototype's ratings are ranks, not Elo, so the compiler would reject `control strength` on it (E501). The SQL still runs, and its `k` and `n` are checked, but `expected` means nothing there.

**What "on prototype data" means.** Data: `map_picks_last6m_top50.csv` (bo3.gg, Mar to Sep 2025, top 50 teams, picks but no bans or round scores). Each result is labelled:
- *reference*: equals a number in `docs/reference-results.md`;
- *differential*: equals an independent Python computation in the runner;
- *runs only*: the prototype lacks the data, so it shows the SQL runs and why the compiler must reject the query on this dataset.

| # | Question | Shows | Check |
|---|---|---|---|
| Q01 | Map 1 winner in 2-1 series since March 2025 | Original (a), `score`, dates | reference |
| Q02 | Map 1 winner in all BO3s | Coin-flip baseline 75% | reference |
| Q03 | Losing your own map 1 pick, then winning anyway | Original (b), `pov` roles | reference |
| Q04 | How many reverse sweeps | Original (c), `maps(t)` pattern, `count` | reference |
| Q05 | After losing the previous series within 3 days | Original (d), `prev(t)`, `days_since` | differential |
| Q06 | Vitality vs Spirit, by map | Original (e), maps grain, team set | differential |
| Q07 | Picker wins their own map | Maps grain, picks | reference |
| Q08 | Conversion after winning map 1 on own vs opponent's pick | Group by a condition | reference |
| Q09 | Bouncing back on map 2 after losing own map 1 pick | Two indexed maps | differential |
| Q10 | Stronger team wins the decider | `stronger` role | reference |
| Q11 | ...split by who won map 1 | Role plus grouping | reference |
| Q12 | Map 2 winner wins the decider, given strength | `control strength` | reference (k, n) |
| Q13 | Teams on a 3+ series win streak | `streak(t)`, all formats | differential (k, n) |
| Q14 | Next series after a reverse sweep | `prev(t).maps` pattern | differential (k, n) |
| Q15 | Teams that won at most 1 of their last 5 | `series(t, 5)` window pattern | differential |
| Q16 | Map 1 winner in BO5s | Coin-flip baseline 68.75% | differential |
| Q17 | Overtime rate by map | Round scores | runs only |
| Q18 | Spirit's first ban | Veto bans | runs only |
| Q19 | Decider map and how often it's played | Unplayed maps | runs only |
| Q20 | Maps played per series, by format | `avg` | differential |

---

### Q01: Map 1 winner in 2-1 series since March 2025

Original example (a). The original adds `control strength`; Q12 shows that part.

```cs2ql
series bo3 where score = 2-1 and date >= 2025-03-01
measure winner = map[1].winner
```

```sql
SELECT count(*) FILTER (WHERE s.winner_id = m1.winner_id) AS k,
       count(*) AS n
FROM series s
JOIN maps m1 ON m1.series_id = s.id AND m1.number = 1 AND m1.played
WHERE s.format = 'bo3'
  AND greatest(s.maps_a, s.maps_b) = $1
  AND least(s.maps_a, s.maps_b) = $2
  AND s.played_on >= $3;
```

Params: `2, 1, 2025-03-01`

On prototype data: 198/394 = 50.3% (reference and differential, checked)

### Q02: Map 1 winner in all BO3s

If every map were a coin flip, the map 1 winner would take the series 75% of the time, not 50%.

```cs2ql
series bo3
measure winner = map[1].winner
```

```sql
SELECT count(*) FILTER (WHERE s.winner_id = m1.winner_id) AS k,
       count(*) AS n
FROM series s
JOIN maps m1 ON m1.series_id = s.id AND m1.number = 1 AND m1.played
WHERE s.format = 'bo3';
```

Params: none

On prototype data: 708/904 = 78.3% (reference and differential, checked)

### Q03: Losing your own map 1 pick, then winning anyway

Original example (b). `t` is bound to the team that picked map 1, separately for each series.

```cs2ql
series bo3
pov t = map[1].picker
where map[1].winner != t
measure winner = t
```

```sql
WITH rows AS (
    SELECT s.winner_id, m1.winner_id AS map1_winner, m1.picker_team_id AS t
    FROM series s
    JOIN maps m1 ON m1.series_id = s.id AND m1.number = 1 AND m1.played
    WHERE s.format = 'bo3'
)
SELECT count(*) FILTER (WHERE t IS NOT NULL AND map1_winner <> t AND winner_id = t) AS k,
       count(*) FILTER (WHERE t IS NOT NULL AND map1_winner <> t)                     AS n,
       count(*) FILTER (WHERE t IS NULL)                                               AS excluded_no_picker
FROM rows;
```

Params: none

On prototype data: 74/466 = 15.9% (reference and differential, checked)

### Q04: How many reverse sweeps

Original example (c). With `pov t = any`, each series yields one row per team. Only the team that came back matches `LWW`, so each reverse sweep counts once. The compiler checks the pattern against the pattern grammar, then binds it anchored at both ends.

```cs2ql
series bo3
pov t = any
where maps(t) ~ "LWW"
measure count
```

```sql
SELECT count(*) AS n
FROM team_series ts
WHERE ts.format = 'bo3'
  AND ts.map_seq ~ $1;
```

Params: `'^(LWW)$'`

On prototype data: n = 196 reverse sweeps (reference and differential, checked)

### Q05: After losing the previous series within 3 days

Original example (d). `prev(t)` is t's previous series in any format, in strict chronological order. Rows with no previous series in the dataset are excluded and counted.

```cs2ql
series bo3
pov t = any
where prev(t).lost and days_since(prev(t)) <= 3
measure winner = t
control strength
```

```sql
WITH history AS (
    SELECT ts.series_id, ts.team_id, ts.opponent_id, ts.format, ts.won, ts.played_on,
           lag(ts.won)       OVER w AS prev_won,
           lag(ts.played_on) OVER w AS prev_played_on
    FROM team_series ts
    WINDOW w AS (PARTITION BY ts.team_id ORDER BY ts.team_seq)
),
team_rows AS (
    SELECT h.series_id, h.team_id AS t, h.won, h.prev_won,
           h.played_on - h.prev_played_on AS days_since_prev,
           1 / (1 + power(10, (ro.rating_before - rt.rating_before) / 400.0)) AS p
    FROM history h
    LEFT JOIN team_strength rt ON rt.series_id = h.series_id AND rt.team_id = h.team_id
    LEFT JOIN team_strength ro ON ro.series_id = h.series_id AND ro.team_id = h.opponent_id
    WHERE h.format = 'bo3'
)
SELECT count(*) FILTER (WHERE p IS NOT NULL AND won) AS k,
       count(*) FILTER (WHERE p IS NOT NULL)          AS n,
       avg(p * p * (3 - 2 * p))                       AS expected,
       count(*) FILTER (WHERE p IS NULL)              AS excluded_no_rating,
       (SELECT count(*) FROM team_rows WHERE prev_won IS NULL) AS excluded_no_previous_series
FROM team_rows
WHERE prev_won = false
  AND days_since_prev <= $1;
```

Params: `3`

On prototype data: 188/350 = 53.7%, expected 0.498 (excluded, no previous series: 159) (differential, checked)

### Q06: Vitality vs Spirit, by map

Original example (e), at maps grain. `teams = {A, B}` means exactly these two teams, in either slot.

```cs2ql
maps where teams = {Vitality, Spirit} and date >= 2025-01-01
measure winner = Vitality
group by name
```

```sql
SELECT m.map_name AS name,
       count(*) FILTER (WHERE m.winner_id = $1) AS k,
       count(*) AS n
FROM maps m
JOIN series s ON s.id = m.series_id
WHERE m.played
  AND ((s.team_a_id = $1 AND s.team_b_id = $2) OR (s.team_a_id = $2 AND s.team_b_id = $1))
  AND s.played_on >= $3
GROUP BY m.map_name
ORDER BY m.map_name;
```

Params: `team(Vitality), team(Spirit), 2025-01-01`

On prototype data: Anubis: 1/1 = 100.0%; Mirage: 2/2 = 100.0%; Nuke: 1/2 = 50.0% (differential, checked)

### Q07: Picker wins their own map

At maps grain, `picker` doesn't exist on deciders. The query has to say `not decider`, or it fails to compile (see G12).

```cs2ql
maps bo3 where not decider
measure winner = picker
group by number
```

```sql
SELECT m.number,
       count(*) FILTER (WHERE m.winner_id = m.picker_team_id) AS k,
       count(*) FILTER (WHERE m.picker_team_id IS NOT NULL)   AS n,
       count(*) FILTER (WHERE m.picker_team_id IS NULL)       AS excluded_no_picker
FROM maps m
JOIN series s ON s.id = m.series_id
WHERE s.format = 'bo3'
  AND m.played
  AND NOT m.is_decider
GROUP BY m.number
ORDER BY m.number;
```

Params: none

On prototype data: 1: 438/904 = 48.5%; 2: 521/903 = 57.7% (excluded, no picker: 1) (reference and differential, checked)

### Q08: Conversion after winning map 1 on own vs opponent's pick

`group by` accepts a condition, so the result has a `true` and a `false` group.

```cs2ql
series bo3
pov t = map[1].winner
measure winner = t
group by map[1].picker = t
```

```sql
WITH rows AS (
    SELECT s.winner_id, m1.winner_id AS t, m1.picker_team_id AS map1_picker
    FROM series s
    JOIN maps m1 ON m1.series_id = s.id AND m1.number = 1 AND m1.played
    WHERE s.format = 'bo3'
)
SELECT map1_picker = t AS "map[1].picker = t",
       count(*) FILTER (WHERE winner_id = t) AS k,
       count(*) AS n
FROM rows
GROUP BY 1
ORDER BY 1 DESC NULLS LAST;
```

Params: none

On prototype data: true: 316/438 = 72.1%; false: 392/466 = 84.1% (reference and differential, checked)

### Q09: Bouncing back on map 2 after losing own map 1 pick

```cs2ql
series bo3
pov t = map[1].picker
where map[1].winner != t
measure map[2].winner = t
```

```sql
WITH rows AS (
    SELECT m1.picker_team_id AS t, m1.winner_id AS map1_winner, m2.winner_id AS map2_winner
    FROM series s
    JOIN maps m1 ON m1.series_id = s.id AND m1.number = 1 AND m1.played
    JOIN maps m2 ON m2.series_id = s.id AND m2.number = 2 AND m2.played
    WHERE s.format = 'bo3'
)
SELECT count(*) FILTER (WHERE t IS NOT NULL AND map1_winner <> t AND map2_winner = t) AS k,
       count(*) FILTER (WHERE t IS NOT NULL AND map1_winner <> t)                     AS n,
       count(*) FILTER (WHERE t IS NULL)                                               AS excluded_no_picker
FROM rows;
```

Params: none

On prototype data: 169/466 = 36.3% (differential, checked)

### Q10: Stronger team wins the decider

`stronger` is the team with the higher rating before the series. Ties and missing ratings are excluded and counted. `map[3]` is allowed only because `score = 2-1` guarantees a third map.

```cs2ql
series bo3
pov t = stronger
where score = 2-1
measure map[3].winner = t
```

```sql
WITH rows AS (
    SELECT s.team_a_id, s.team_b_id, m3.winner_id AS map3_winner,
           ra.rating_before AS rating_a, rb.rating_before AS rating_b
    FROM series s
    JOIN maps m3 ON m3.series_id = s.id AND m3.number = 3 AND m3.played
    LEFT JOIN team_strength ra ON ra.series_id = s.id AND ra.team_id = s.team_a_id
    LEFT JOIN team_strength rb ON rb.series_id = s.id AND rb.team_id = s.team_b_id
    WHERE s.format = 'bo3'
      AND greatest(s.maps_a, s.maps_b) = $1
      AND least(s.maps_a, s.maps_b) = $2
),
roles AS (
    SELECT map3_winner,
           CASE WHEN rating_a > rating_b THEN team_a_id
                WHEN rating_b > rating_a THEN team_b_id END AS t
    FROM rows
)
SELECT count(*) FILTER (WHERE t IS NOT NULL AND map3_winner = t) AS k,
       count(*) FILTER (WHERE t IS NOT NULL)                     AS n,
       count(*) FILTER (WHERE t IS NULL)                         AS excluded_no_stronger_team
FROM roles;
```

Params: `2, 1`

On prototype data: 227/394 = 57.6% (reference and differential, checked)

### Q11: ...split by who won map 1

```cs2ql
series bo3
pov t = stronger
where score = 2-1
measure map[3].winner = t
group by map[1].winner = t
```

```sql
WITH rows AS (
    SELECT s.team_a_id, s.team_b_id, m1.winner_id AS map1_winner, m3.winner_id AS map3_winner,
           ra.rating_before AS rating_a, rb.rating_before AS rating_b
    FROM series s
    JOIN maps m1 ON m1.series_id = s.id AND m1.number = 1 AND m1.played
    JOIN maps m3 ON m3.series_id = s.id AND m3.number = 3 AND m3.played
    LEFT JOIN team_strength ra ON ra.series_id = s.id AND ra.team_id = s.team_a_id
    LEFT JOIN team_strength rb ON rb.series_id = s.id AND rb.team_id = s.team_b_id
    WHERE s.format = 'bo3'
      AND greatest(s.maps_a, s.maps_b) = $1
      AND least(s.maps_a, s.maps_b) = $2
),
roles AS (
    SELECT map1_winner, map3_winner,
           CASE WHEN rating_a > rating_b THEN team_a_id
                WHEN rating_b > rating_a THEN team_b_id END AS t
    FROM rows
)
SELECT map1_winner = t AS "map[1].winner = t",
       count(*) FILTER (WHERE t IS NOT NULL AND map3_winner = t) AS k,
       count(*) FILTER (WHERE t IS NOT NULL)                     AS n,
       count(*) FILTER (WHERE t IS NULL)                         AS excluded_no_stronger_team
FROM roles
GROUP BY 1
ORDER BY 1 DESC NULLS LAST;
```

Params: `2, 1`

On prototype data: true: 123/215 = 57.2%; false: 104/179 = 58.1% (reference and differential, checked)

### Q12: Map 2 winner wins the decider, given strength

In a 2-1 series the map 2 winner levelled the series. `control strength` adds the rate expected from ratings. Here that's the average chance that t wins one map against that opponent.

```cs2ql
series bo3
pov t = map[2].winner
where score = 2-1
measure map[3].winner = t
control strength
```

```sql
WITH rows AS (
    SELECT s.id, m2.winner_id AS t, m3.winner_id AS map3_winner,
           CASE WHEN m2.winner_id = s.team_a_id THEN s.team_b_id ELSE s.team_a_id END AS opponent
    FROM series s
    JOIN maps m2 ON m2.series_id = s.id AND m2.number = 2 AND m2.played
    JOIN maps m3 ON m3.series_id = s.id AND m3.number = 3 AND m3.played
    WHERE s.format = 'bo3'
      AND greatest(s.maps_a, s.maps_b) = $1
      AND least(s.maps_a, s.maps_b) = $2
),
rated AS (
    SELECT r.t, r.map3_winner,
           1 / (1 + power(10, (ro.rating_before - rt.rating_before) / 400.0)) AS p
    FROM rows r
    LEFT JOIN team_strength rt ON rt.series_id = r.id AND rt.team_id = r.t
    LEFT JOIN team_strength ro ON ro.series_id = r.id AND ro.team_id = r.opponent
)
SELECT count(*) FILTER (WHERE p IS NOT NULL AND map3_winner = t) AS k,
       count(*) FILTER (WHERE p IS NOT NULL)                     AS n,
       avg(p)                                                    AS expected,
       count(*) FILTER (WHERE p IS NULL)                         AS excluded_no_rating
FROM rated;
```

Params: `2, 1`

On prototype data: 196/394 = 49.7%, expected 0.498 (reference and differential, checked)

### Q13: Teams on a 3+ series win streak

`streak(t)` is t's run coming into this series: positive for wins, negative for losses, 0 with no history. It's a gaps-and-islands problem: within a run of equal results, `team_seq` minus the position among equal results stays constant.

```cs2ql
series
pov t = any
where streak(t) >= 3
measure winner = t
control strength
```

```sql
WITH runs AS (
    SELECT ts.*,
           ts.team_seq - row_number() OVER (PARTITION BY ts.team_id, ts.won ORDER BY ts.team_seq) AS run_id
    FROM team_series ts
),
streaks AS (
    SELECT r.*,
           CASE WHEN r.won THEN 1 ELSE -1 END
             * row_number() OVER (PARTITION BY r.team_id, r.won, r.run_id ORDER BY r.team_seq) AS streak_after
    FROM runs r
),
team_rows AS (
    SELECT st.series_id, st.team_id AS t, st.opponent_id, st.format, st.won,
           coalesce(lag(st.streak_after) OVER (PARTITION BY st.team_id ORDER BY st.team_seq), 0) AS streak
    FROM streaks st
),
rated AS (
    SELECT tr.*, 1 / (1 + power(10, (ro.rating_before - rt.rating_before) / 400.0)) AS p
    FROM team_rows tr
    LEFT JOIN team_strength rt ON rt.series_id = tr.series_id AND rt.team_id = tr.t
    LEFT JOIN team_strength ro ON ro.series_id = tr.series_id AND ro.team_id = tr.opponent_id
)
SELECT count(*) FILTER (WHERE p IS NOT NULL AND won) AS k,
       count(*) FILTER (WHERE p IS NOT NULL)          AS n,
       avg(CASE format WHEN 'bo1' THEN p
                       WHEN 'bo3' THEN p * p * (3 - 2 * p)
                       WHEN 'bo5' THEN p ^ 3 * (10 - 15 * p + 6 * p * p) END) AS expected,
       count(*) FILTER (WHERE p IS NULL) AS excluded_no_rating
FROM rated
WHERE streak >= $1;
```

Params: `3`

On prototype data: 152/246 = 61.8%, expected 0.510 (differential, checked)

### Q14: Next series after a reverse sweep

```cs2ql
series
pov t = any
where prev(t).maps ~ "LWW"
measure winner = t
control strength
```

```sql
WITH history AS (
    SELECT ts.series_id, ts.team_id AS t, ts.opponent_id, ts.format, ts.won,
           lag(ts.series_id) OVER w AS prev_series_id,
           lag(ts.map_seq)   OVER w AS prev_map_seq
    FROM team_series ts
    WINDOW w AS (PARTITION BY ts.team_id ORDER BY ts.team_seq)
),
rated AS (
    SELECT h.*, 1 / (1 + power(10, (ro.rating_before - rt.rating_before) / 400.0)) AS p
    FROM history h
    LEFT JOIN team_strength rt ON rt.series_id = h.series_id AND rt.team_id = h.t
    LEFT JOIN team_strength ro ON ro.series_id = h.series_id AND ro.team_id = h.opponent_id
)
SELECT count(*) FILTER (WHERE p IS NOT NULL AND won) AS k,
       count(*) FILTER (WHERE p IS NOT NULL)          AS n,
       avg(CASE format WHEN 'bo1' THEN p
                       WHEN 'bo3' THEN p * p * (3 - 2 * p)
                       WHEN 'bo5' THEN p ^ 3 * (10 - 15 * p + 6 * p * p) END) AS expected,
       count(*) FILTER (WHERE p IS NULL) AS excluded_no_rating,
       (SELECT count(*) FROM history WHERE prev_series_id IS NULL) AS excluded_no_previous_series
FROM rated
WHERE prev_map_seq ~ $1;
```

Params: `'^(LWW)$'`

On prototype data: 92/186 = 49.5%, expected 0.495 (excluded, no previous series: 185) (differential, checked)

### Q15: Teams that won at most 1 of their last 5

`series(t, n)` is t's last n results before this series, oldest first. Patterns must match the whole window. Rows with fewer than n earlier series are excluded and counted.

```cs2ql
series
pov t = any
where series(t, 5) ~ "L*W?L*"
measure winner = t
```

```sql
WITH history AS (
    SELECT ts.series_id, ts.team_id AS t, ts.won,
           string_agg(CASE WHEN ts.won THEN 'W' ELSE 'L' END, '') OVER last_5 AS last_5,
           count(*) OVER last_5 AS last_5_len
    FROM team_series ts
    WINDOW last_5 AS (PARTITION BY ts.team_id ORDER BY ts.team_seq ROWS BETWEEN 5 PRECEDING AND 1 PRECEDING)
)
SELECT count(*) FILTER (WHERE last_5_len = 5 AND last_5 ~ $1 AND won) AS k,
       count(*) FILTER (WHERE last_5_len = 5 AND last_5 ~ $1)         AS n,
       count(*) FILTER (WHERE last_5_len < 5)                         AS excluded_short_history
FROM history;
```

Params: `'^(L*W?L*)$'`

On prototype data: 100/200 = 50.0% (excluded, short history: 608) (differential, checked)

### Q16: Map 1 winner in BO5s

The coin-flip baseline is 11/16 = 68.75%: after taking map 1, a team needs 2 of the next 4 coin flips.

```cs2ql
series bo5
measure winner = map[1].winner
```

```sql
SELECT count(*) FILTER (WHERE s.winner_id = m1.winner_id) AS k,
       count(*) AS n
FROM series s
JOIN maps m1 ON m1.series_id = s.id AND m1.number = 1 AND m1.played
WHERE s.format = 'bo5';
```

Params: none

On prototype data: 11/16 = 68.8% (differential, checked)

### Q17: Overtime rate by map

In MR12, a map that goes past 24 rounds went to overtime.

```cs2ql
maps
measure overtime
group by name
```

```sql
SELECT m.map_name AS name,
       count(*) FILTER (WHERE m.score_a + m.score_b > 24)                     AS k,
       count(*) FILTER (WHERE m.score_a IS NOT NULL AND m.score_b IS NOT NULL) AS n,
       count(*) FILTER (WHERE m.score_a IS NULL OR m.score_b IS NULL)          AS excluded_no_rounds
FROM maps m
WHERE m.played
GROUP BY m.map_name
ORDER BY m.map_name;
```

Params: none

On prototype data: Ancient: 0/0 (excluded, no rounds: 352); Anubis: 0/0 (excluded, no rounds: 154); Dust2: 0/0 (excluded, no rounds: 358); Inferno: 0/0 (excluded, no rounds: 351); Mirage: 0/0 (excluded, no rounds: 431); Nuke: 0/0 (excluded, no rounds: 374); Overpass: 0/0 (excluded, no rounds: 112); Train: 0/0 (excluded, no rounds: 220) (runs only, checked)

### Q18: Spirit's first ban

```cs2ql
series
pov t = Spirit
measure count
group by first_ban(t)
```

```sql
WITH rows AS (
    SELECT (SELECT v.map_name
              FROM veto_steps v
             WHERE v.series_id = s.id AND v.team_id = $1 AND v.action = 'ban'
             ORDER BY v.step
             LIMIT 1) AS first_ban
    FROM series s
    WHERE $1 IN (s.team_a_id, s.team_b_id)
)
SELECT first_ban AS "first_ban(t)", count(*) AS n
FROM rows
GROUP BY first_ban
ORDER BY n DESC, first_ban;
```

Params: `team(Spirit)`

On prototype data: excluded (key missing): n = 26 (no bans in this source) (runs only, checked)

### Q19: Decider map and how often it's played

`decider_map` is the map left after the veto, whether or not it was played.

```cs2ql
series bo3
measure maps_played = 3
group by decider_map
```

```sql
WITH rows AS (
    SELECT s.maps_a + s.maps_b AS maps_played,
           (SELECT m.map_name FROM maps m WHERE m.series_id = s.id AND m.is_decider) AS decider_map
    FROM series s
    WHERE s.format = 'bo3'
)
SELECT decider_map,
       count(*) FILTER (WHERE maps_played = $1) AS k,
       count(*) AS n
FROM rows
GROUP BY decider_map
ORDER BY n DESC, decider_map;
```

Params: `3`

On prototype data: excluded (key missing): 0/510 = 0.0%; Nuke: 76/76 = 100.0%; Mirage: 73/73 = 100.0%; Ancient: 69/69 = 100.0%; Inferno: 63/63 = 100.0%; Dust2: 41/41 = 100.0%; Train: 29/29 = 100.0%; Anubis: 26/26 = 100.0%; Overpass: 17/17 = 100.0% (runs only, checked)

### Q20: Maps played per series, by format

```cs2ql
series
measure avg maps_played
group by format
```

```sql
SELECT s.format,
       round(avg(s.maps_a + s.maps_b), 4) AS mean,
       count(*) AS n
FROM series s
GROUP BY s.format
ORDER BY s.format;
```

Params: none

On prototype data: bo1: 1.00 maps (n = 87), bo3: 2.44 maps (n = 904), bo5: 3.94 maps (n = 16) (differential, checked)

---

## Queries that must fail or warn

Errors stop compilation and carry line and column. Warnings appear on the result. Codes are defined in `docs/language.md`.

| # | Query | Outcome |
|---|---|---|
| G01 | `series bo3 measure map[3].winner = winner` | **E303** at `map[3]`: a BO3 has a map 3 only when it goes 2-1. Add `where score = 2-1`. |
| G02 | `series bo3 pov t = any measure winner = t` | **W101**: with `pov t = any` and nothing in `where` about `t`, the rate is 50% by construction. |
| G03 | `series bo1 pov t = map[1].picker measure winner = t` | **E304** at `map[1].picker`: map 1 of a BO1 is the decider, which nobody picks. |
| G04 | `maps where picker = Vitality measure winner = Vitality` on a dataset without picks | **E501** at `picker`: this dataset has no map picks. |
| G05 | `series where teams = {Vitality, Spirt} measure winner = Vitality` | **E102** at `Spirt`: unknown team. Did you mean Spirit? |
| G06 | `series bo3 measure winner = t` | **E104** at `t`: `t` isn't bound. Add `pov t = ...`. |
| G07 | `series bo3 where score = 3-1 measure count` | **E305** at `3-1`: a BO3 can't end 3-1. |
| G08 | `series bo3 measure count control strength` | **E401** at `control strength`: it needs a measure about a team winning. |
| G09 | `maps measure winner = Vitality` | **W109**: Vitality doesn't have to play in these rows. Add `where Vitality in teams`. |
| G10 | `series bo3 pov t = any where maps(t) ~ "LWX" measure count` | **E204** at `"LWX"`: patterns use only `W`, `L` and the operators `. * + ? \| ( ) {m,n}`. |
| G11 | `series pov t = any where series(t) ~ "WWW" measure winner = t` | **E307** at `series(t)`: history patterns need a window, for example `series(t, 3)`. |
| G12 | `maps bo3 measure winner = picker` | **E304** at `picker`: deciders have no picker. Add `where not decider`. |
| G13 | `series bo3 measure count group by maps(t)` | **E104** at `t`, then **E403**: a W/L sequence can't be a group key. |
