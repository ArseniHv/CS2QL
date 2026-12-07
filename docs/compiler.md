# Compiler and CLI

How a CS2QL query becomes SQL and a result, and how to run one. The language itself is in `docs/language.md`, and the output contract is in `docs/result-json.md`.

## Running a query

Docker must be running, with a dataset version loaded (`docs/ingest.md`). Build the command once, then run it.

In Git Bash, such as VS Code's terminal on Windows (forward slashes, `./gradlew`, no `.bat`):

```bash
./gradlew :cli:installDist
cli/build/install/cs2ql/bin/cs2ql --list-datasets
cli/build/install/cs2ql/bin/cs2ql -e "series bo3 measure winner = map[1].winner"
cli/build/install/cs2ql/bin/cs2ql -d prototype_738eb0d2f77d --show-sql query.cs2ql
cli/build/install/cs2ql/bin/cs2ql --json -e "maps measure overtime group by name"
```

In PowerShell or cmd:

```powershell
gradlew.bat :cli:installDist
cli\build\install\cs2ql\bin\cs2ql.bat -e "series bo3 measure winner = map[1].winner"
```

| Option | Effect |
|---|---|
| `-e QUERY` | The query text. Queries with quoted names (`"Natus Vincere"`) are easier to keep in a `.cs2ql` file, since the shell handles quotes differently |
| `FILE` or `-` | Read the query from a file, or from standard input |
| `-d VERSION` | Dataset version. The default is the newest Liquipedia version |
| `--json` | Print the Result JSON instead of text |
| `--show-sql` | Print the generated SQL and its parameters after the result |
| `--list-datasets` | List the loaded versions and mark the default |

The database settings are the ingest's: `CS2QL_DB_URL`, `CS2QL_DB_USER`, `CS2QL_DB_PASSWORD`. Exit codes:
- 0: a result.
- 1: the query has errors. They're printed with position, a marker under the problem, and a hint.
- 2: a usage or database problem.

## Pipeline

| Stage | Code (`core`, package `io.github.arsenihv.cs2ql.core`) | Output |
|---|---|---|
| Parse | `parse.QueryParser`, grammars in `core/src/main/antlr` | AST (`ast`), or E001 with what was expected |
| Semantic analysis | `check.Analyzer` against a `check.Catalog` | Typed tree (`check.TExpr`), canonical form and hash, or errors |
| Plan | `plan.Planner` | `plan.Plan`: scan, columns, filter, measure, keys, parameters |
| SQL | `sql.SqlGenerator` | `sql.CompiledSql`: shown SQL with `$n`, executable SQL with `?` |
| Run | `engine.QueryRunner` (JDBC) | `engine.Result`, then text or JSON (shared by the CLI and the API) |

`core` never touches the database. The CLI reads a version's capabilities, teams, aliases, maps and tiers into a `SimpleCatalog`, and semantic analysis resolves names against it.

### Name resolution
A bare name is the `pov` variable, then a field or keyword, then a value of the type the other side of the comparison expects:
- `name = Mirage` reads Mirage as a map.
- `winner = vit` reads vit as a team alias.
- `tier = s` reads s as the tier S.

Unknown teams get up to three "did you mean" suggestions. An alias shared by several teams is an error that lists them, never a guess. An unknown short lower-case name such as `t` is E104 (not bound), not E102.

Things visitors try that v1 doesn't have get a hint that says so and what to ask instead (`core/OutOfScope`): arithmetic (`elo(t) - elo(...)`, `2 - 1`), a second measure after a comma, ordering words (`order by`, `top`), and words for players, rounds, event stages, rankings, odds and last meetings. A bare word of that kind that isn't a team, such as `stage`, is E101 (unknown field) rather than E102. Only hints change: codes and positions stay as before.

### What runs
Every query in the language parses and gets full semantic analysis, so all of the errors in `docs/examples.md` (G01 to G13) are reported. Planning and SQL cover filters, `rate`, `count`, `avg`, one or two group keys, `map[n]` fields, `teams`, scores, sets, both grains, every `pov` role, every team function, patterns, history and `veto[k]` (Milestone 4).

Every valid v1 query plans. E901, the temporary code of Milestones 3 and 4, is gone.

### SQL shape
One CTE per stage, named after the stage:

| Stage | What it holds |
|---|---|
| `runs`, `streaks` | Only for `streak(t)`: gaps-and-islands over `team_series` |
| `history` | Only for history functions: each team's earlier series, from window functions over `team_series` in every format |
| `base` | One row per series or played map (two with `pov t = any`), with only the columns the query uses, and joins only for the maps, events, ratings and history it uses |
| `filtered` | The `where` clause |
| `measured` | The measure, computed group keys, and an `excluded` reason |
| Final `SELECT` | `k`, `n`, `mean`, a count per exclusion reason, and the date range |

User values are bind parameters, and the same value reuses its number. Formats, veto actions, `true`/`false`, map and veto indexes and history window sizes are written into the SQL.

**Roles.** `pov t = role` becomes a lateral join in `base`: `CROSS JOIN LATERAL (VALUES (s.team_a_id), (s.team_b_id)) AS pov(t)` for `any`, and `VALUES (<team>)` for every other role, so team functions read the team as `pov.t`. `stronger` and `weaker` compare the two `team_strength` ratings; a team role adds `$n IN (s.team_a_id, s.team_b_id)`. A role the data can leave undefined (unknown picker, tied or missing ratings) is excluded and counted first, whatever else the row has.

**Team functions.** Each is one `base` column, named after the function and its team (`maps_t`, `opponent_t`, `elo_opponent_t`). A function of a team that isn't in the series is missing, never guessed: `opponent(t)` is `CASE t WHEN team_a THEN team_b WHEN team_b THEN team_a END`. `score(t)` and `prev(t).score` are ordered pairs, so `score(t) = 1-2` binds 1 then 2. `picks(t)` and `bans(t)` are arrays: `Mirage in picks(t)` is `$1 = ANY(picks_t)`, and set equality is `a @> b AND b @> a`.

**Patterns.** The compiler's pattern grammar accepts only `W L . | ( ) * + ? {m,n}`, so the pattern is bound as `^(pattern)$` and matched with `~`. It's never written into the SQL.

**History.** `history` has one row per team and series, with `lag(...) OVER w` for `prev(t)` and `days_since`, and `string_agg(...)` and `count(*)` over a frame of the n preceding series for `series(t, n)`. `base` joins it once per team expression (`h1`, `h2`). A row with no previous series, or fewer than n, is excluded and counted. `streak(t)` is the signed length of the run before this series, by gaps-and-islands: within a run of equal results, `team_seq` minus the position among equal results is constant.

Missing data is never dropped silently:
- **`where`:** a row whose `where` result is unknown because a value is missing (SQL's NULL, such as an event without a LAN flag) is excluded and counted under that value's reason.
- **Measure:** a row with any missing measure value is excluded and counted.
- **Group key:** a missing key is its own group, reported with `"key": null`.

The text and JSON both report exclusions, and W105 says so. `core/src/test/resources/golden/` has the generated SQL for each example.

## Results
`n`, `k`, `rate`, `mean`, groups, exclusions, warnings, the date range, the canonical form and hash, the SQL and the permalink. Since Milestone 5 it also has `ci`, `baseline` and `strength_strata` (see "Statistics" below).

| Warning | When |
|---|---|
| W101, W109, W110 | At compile time |
| W102 | Fewer than 30 rows |
| W103 | A group has fewer than 30 rows |
| W105 | Rows were excluded |
| W107 | The rows cover less than 90 days |

## Tests

| Test | Module | What it checks |
|---|---|---|
| `QueryParserTest` | core | All 20 examples and 13 must-fail queries parse; positions; syntax errors |
| `AnalyzerTest` | core | G01 to G13 give their codes with no extra errors; guards, names, types, capabilities, warnings |
| `CanonicalTest` | core | Layout, case, comments and aliases don't change the hash |
| `PlannerTest` | core | Every example plans (E901 is gone since Milestone 5). W110, bound patterns, one history join per team |
| `GoldenSqlTest` | core | Generated SQL for the 16 examples without `control strength` and 11 extra cases (X05 to X08 are Q05, Q12, Q13 and Q14 without it). Accept changes with `./gradlew :core:test -PupdateGolden=true`, then review the diff |
| `DifferentialTest` | cli | All 20 examples, compiled and run, match their hand-written SQL on a seeded synthetic dataset, group by group and exclusion reason by reason (Testcontainers, runs in CI). Q05, Q12, Q13 and Q14 run without `control strength`, since every synthetic team is rated. Also the JSON contract, determinism and exit codes |
| `DiagnosticCoverageTest` | core | One query per error site in `Analyzer` (code, message, position), and every code in the `docs/language.md` table is tested somewhere |
| `CanonicalPropertyTest` | core | jqwik: the canonical form is a fixed point, and layout, comments, case and aliases never change the hash |
| `StatsPropertyTest` | stats | jqwik: interval, p-value, Benjamini-Hochberg and bootstrap properties; the fast bounded draw equals the JDK's |
| `PropertyTest` | engine | jqwik: generated datasets and queries, run through the loader and PostgreSQL, against an independent evaluator (`docs/verification.md`) |
| `PrototypeReferenceTest` | cli | Q01 gives 198/394, Q02 708/904 and Q03 74/466 from the CLI on the prototype, and 17 examples match their hand-written SQL there; Q05 (Elo), Q17, Q18 and Q19 give E501. Local only, since the CSV can't be committed |

Benchmarks and query plans: `./gradlew :cli:bench --args="--explain build/plans"` (`docs/verification.md`).

## Statistics (Milestone 5)

For a rate or an average the generator emits a second query, the **per-row query** (`CompiledSql.rows`, shown as `evidence.rows.sql`). It has the same CTEs as the counts query, but `base` adds the model columns (`model_team_a`, `model_team_b`, `model_format`, `model_seq`, the played maps' winners as an `A`/`B` string, `model_map` at maps grain, and `model_elo_a`/`model_elo_b` with `control strength`), and `measured` adds the baseline model's inputs (`bx1`, ...). It returns every included row, ordered by series. The runner runs both queries in one read-only transaction and checks that the per-row query has exactly `n` rows.

- `core/model/ScenarioModel` decides which parts of `measure`, `where` and the keys depend on this series' map results. The fixed parts inside those become inputs. Per row it enumerates the format's map sequences (2, 6 or 20) and gives P(measure | where, keys, role), with team A winning each map with probability 1/2 or from Elo. Planning an input must not add a column, join or parameter to the counts query; the planner checks this.
- `stats` has no dependencies: `Wilson`, `ClusterBootstrap`, `Significance` (exact binomial and Poisson-binomial tests, the cluster-robust score test), `BenjaminiHochberg`, `Seeds` and `Normal`.
- `engine/Statistics` puts them together per result and group, and writes the verdict. W104, W108 and W111 come from here.

```bash
cli/build/install/cs2ql/bin/cs2ql -e "series bo3 pov t = map[2].winner where score = 2-1 measure map[3].winner = t control strength"
```

