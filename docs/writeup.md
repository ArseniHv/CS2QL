# How CS2QL turns a question into an honest number

A technical write-up of the compiler and the hardest SQL in it. The language is specified in [language.md](language.md), the compiler is described in [compiler.md](compiler.md), and the checks are in [verification.md](verification.md). Every number here was measured on dataset `lp_5786f7df2c0b` (Liquipedia, 64,503 series from September 2023 to November 2026) or comes from those documents.

## The problem

Questions about CS2 series sound simple and are easy to get wrong:

> Does the team that wins map 1 go on to win the BO3?

In SQL it's a join and a `count(*) FILTER`. The answer, 80.2%, sounds like a strong effect, but a coin flip gives 75%, because the map 1 winner needs only one of the next two maps. The useful answer is "80.2% against a baseline of 75%", with an interval and the matches behind it. The SQL can't give that. It has no idea what the baseline is.

So CS2QL is a small language that knows the shape of a series. It compiles each query twice over: into SQL for the observed rate, and into a probability model for the expected one.

```
series bo3
pov t = map[2].winner
where score = 2-1
measure map[3].winner = t
control strength
```

This reads: in BO3s that went 2-1, does the map 2 winner also win the decider, compared with what pre-series Elo expects? The answer is 6,800 of 13,487, or 50.4%, against 50.5% expected (p = 0.80). There's no sign of momentum.

## The pipeline

```
text -> ANTLR parse tree -> AST -> semantic analysis -> logical plan -> SQL + bind params -> JDBC -> statistics -> Result JSON
```

Each stage is a pure function except the last two. `core` has no database dependency at all, and the CLI and the API share one `engine`.

### Parsing: ANTLR, with keywords that are also names

The grammar is split into a lexer and a parser grammar (`core/src/main/antlr`). The annoying part of a domain language is that its keywords collide with the data: `maps` is a grain and also a function (`maps(t)`), and `any` and `winner` are keywords that a team could plausibly be called. The parser accepts keywords in name positions and leaves the meaning to semantic analysis, which has the context to decide. Parse errors become E001 with line, column and the expected tokens. They never surface as ANTLR's own messages.

### The AST: sealed interfaces and records

The AST and the typed tree are sealed interfaces with records as their cases. Every later stage is a `switch` with pattern matching over them, and the Java compiler rejects a switch that misses a case. Adding a node type such as `veto[k]` in Milestone 4 turned into a list of compile errors, each one a place that needed a decision. That was the single most useful design choice in the compiler.

### Semantic analysis against a catalog

The analyser resolves names, checks types and capabilities, and normalises the query. It needs to know which teams, aliases and maps exist and what the dataset supports, but `core` has no database. So the analyser takes a `Catalog` interface, and the CLI and API fill it from the dataset version over JDBC. Tests use in-memory catalogs.

A bare name is resolved by the type the other side of the comparison expects: in `name = Mirage` it's a map, and in `winner = vit` it's a team alias. An alias shared by several teams is an error that lists them, never a guess. Unknown names get up to three "did you mean" suggestions.

The rule that shaped the language most is about **undefined values**:

- **Shape problems are compile errors.** `map[3].winner` doesn't exist in a 2-0, and a decider has no picker. Without a guard, `series bo3 measure map[3].winner = map[1].winner` is E303 at the position of `map[3]`. With `where score = 2-1`, the analyser proves the guard and compiles it.
- **Data gaps are runtime exclusions, always counted.** A missing rating or a first series with no previous series excludes the row, and the result says how many rows were excluded and why (W105).

Rows never disappear silently. That's the difference between a number you can check and one you have to trust.

### Canonical form and determinism

The analyser prints the typed tree back as a canonical query: fixed layout, keyword case and aliases replaced by team identities. Its SHA-256 is the query hash. The hash plus the dataset version names the result. It's the permalink, the API cache key and, through `SHA-256(hash:version)`, the bootstrap seed. A property test checks that whitespace, comments, keyword case and aliases never change the hash, and that the canonical form is a fixed point.

### From plan to SQL

The planner turns the typed tree into a logical plan: which rows to scan, which columns and joins are needed, the filter, the measure and the group keys. The SQL generator renders that as one CTE per stage, `base`, `filtered` and `measured`, then an aggregate. It includes only the columns and joins the query uses, so the SQL a user sees through "Show SQL" is close to what a person would write. Every literal goes into a bind parameter. The shown SQL uses `$1` and the executed SQL uses `?`, and both come from the same plan.

Missing data follows SQL's three-valued logic deliberately. A `NULL` in `where` drops the row, but the drop is counted as an exclusion with a reason. A `NULL` measure is excluded rather than counted as false. A `NULL` group key becomes the "missing" group, which is reported apart and never as a real group.

## The hardest SQL: history without leakage

History functions ask about a team's past: `prev(t).lost`, `series(t, 5)` (the last five results), and `streak(t)` (the current run, negative for losses). For example:

```
series
pov t = any
where streak(t) >= 3
measure winner = t
control strength
```

That's "teams on a 3+ series win streak": 8,009 of 14,664 rows, 54.6%, against 55.9% expected from Elo.

Three things make this hard:

1. **"History" means strictly before this series.** The streak a team brings into a series must not include that series' result, or every winner looks hot.
2. **Each team has its own timeline, across all formats.** One series is two rows of history, one per team.
3. **Ties in time are real.** Liquipedia doesn't record start times for some matches, and Kaggle rows of one match share a timestamp, so order can't rely on timestamps alone.

The data model handles the timeline once. `team_series` has one row per team per series, with `team_seq`, the team's history order. Series on the same date are ordered by a deterministic tie-break, using start times where Liquipedia has them. Since V2 it's a materialised view with a single index on `(team_id, team_seq)`.

The streak is a gaps-and-islands query. This is the SQL the compiler generates (golden file `X07_q13_streak.sql`):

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
history AS (
    SELECT ts.series_id,
           ts.team_id,
           coalesce(lag(ts.streak_after) OVER w, 0) AS streak
    FROM streaks ts
    WINDOW w AS (PARTITION BY ts.team_id ORDER BY ts.team_seq)
),
...
```

- `runs`: within one team, subtracting the row number among wins (or among losses) from the overall sequence number gives a value that stays constant along an unbroken run. That's the island id.
- `streaks`: numbering rows inside each island gives the streak length after each series, signed by win or loss.
- `history`: `lag` shifts it by one series, so each series sees the streak from before it. This one line is the leakage guard, and a property test against an independent Java evaluator checks it on generated datasets.

The rest of the query joins `history` once per team role (`pov(t)` is a lateral `VALUES` over the two teams) and filters on `streak_t >= $1`.

PostgreSQL 18 has no `MATCH_RECOGNIZE`, so sequence patterns use a different trick. `maps(t) ~ "LWW"` matches a regular expression over the team's W/L string, bound as the parameter `^(LWW)$`. A pattern always matches the whole sequence. A mutation test that made patterns match anywhere was caught by the property tests and shrunk to a single row.

The cost was measurable. Before the materialised view, Q14 (the next series after a reverse sweep) took 4.6 s of SQL. With the view and its one index it takes 1.2 s. The second index I'd guessed at, `(series_id, team_id)`, appeared in no plan and was dropped. Across 18 benchmark queries, the end-to-end time is 671 ms at p50 and 2,427 ms at p95 ([verification.md](verification.md), measured on one laptop).

## The other hard problem: two queries that must agree

The SQL gives the observed count. The expected rate needs a model. For each row, `ScenarioModel` enumerates every possible map sequence of the format (6 for a BO3, 20 for a BO5). It keeps the sequences that satisfy the query's `where` and outcome-dependent keys, and returns P(measure) with every map a coin flip, or with p from pre-series Elo. Values that don't depend on results, such as dates, ratings or an event name, are computed by a second, per-row SQL query and handed to the model as inputs.

That means two queries and a model all describe the same rows, so they can drift apart. The runner checks that the counts query and the per-row query see the same number of rows. The model also re-evaluates every row's measure on its real map results. If anything disagrees, the baseline is withdrawn and the verdict says so. The tests forbid that state, so a modelling bug fails CI rather than shipping as a wrong baseline.

Conditioning is subtle. A `pov` role taken from results, such as `pov t = map[2].winner`, must be held at the row's real team in the model. Otherwise `control strength` averages over whoever might have won map 2, and the expected rate collapses to 1/2. A test caught exactly that bug before it shipped. The same mistake turned up again during the launch in the Elo-gap strata of `winner = map[1].winner`: the strata grouped rows by the map 1 winner's rating gap but averaged over both possible map 1 winners. The fix holds the measured team fixed too (see [decisions.md](decisions.md), Milestone 8).

## Statistics in brief

- Independent rows get a Wilson interval. `pov t = any` (two rows per series) and maps grain get a percentile cluster bootstrap over series: 2,000 resamples with a seed from the query, reproducible draw for draw.
- Coin-flip and Elo baselines come from the model. P-values come from exact binomial or Poisson-binomial tests, and a cluster-robust score test for clustered rows. Many groups get a Benjamini-Hochberg correction.
- Elo uses strictly earlier series only, and it's tuned on one period and tested on a later one: log loss 0.6478 against 0.6931 for a coin flip ([elo.md](elo.md)).
- One known limit is reported, not hidden. The model treats maps within a series as independent, but they aren't. The higher-rated team wins 64.6% of BO3s, against 66.5% expected. W111 says so on every series-result query under `control strength`.

## How it's tested

- **Golden SQL:** one file per example. Any change in the generator shows up as a reviewable diff.
- **Differential tests:** all 20 examples against their hand-written SQL on seeded synthetic data, group by group and exclusion reason by reason, on real PostgreSQL through Testcontainers.
- **Property tests (jqwik):** random datasets of 1 to 45 series and queries from 10 families, compared with an independent Java evaluator on n, k, groups, exclusions, intervals and baselines.
- **Reference results:** ten numbers from the prototype data that the product must reproduce exactly ([reference-results.md](reference-results.md)).
- **Error coverage:** one test per error site in the analyser, plus a check that every code in the spec is tested.

`./gradlew build` runs 305 tests across seven modules (2026-11-19): db 8, ingest 65, core 158, stats 21, engine 1, cli 48 and api 4.

## What I'd change

- **Model the dependence between maps.** A per-series form term would remove the W111 gap. It needs care to stay leakage-free.
- **A multinomial bootstrap** would be faster than resampling clusters one by one, but it would move every published interval, so it waits for a decision entry.
- **`maps(t)` could read `team_series.map_seq` directly** instead of rebuilding the W/L string per query. That changes the golden SQL.
