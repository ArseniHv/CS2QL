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
| Run | `cli.QueryRunner` (JDBC) | `cli.Result`, then text or JSON |

`core` never touches the database. The CLI reads a version's capabilities, teams, aliases, maps and tiers into a `SimpleCatalog`, and semantic analysis resolves names against it.

### Name resolution
A bare name is the `pov` variable, then a field or keyword, then a value of the type the other side of the comparison expects:
- `name = Mirage` reads Mirage as a map.
- `winner = vit` reads vit as a team alias.
- `tier = s` reads s as the tier S.

Unknown teams get up to three "did you mean" suggestions. An alias shared by several teams is an error that lists them, never a guess. An unknown short lower-case name such as `t` is E104 (not bound), not E102.

### What Milestone 3 runs
Every query in the language parses and gets full semantic analysis, so all of the errors in `docs/examples.md` (G01 to G13) are reported. Planning and SQL cover filters, `rate`, `count`, `avg`, one or two group keys, `map[n]` fields, `teams`, scores, sets and both grains.

These stop at planning with **E901**, a temporary code:
- `pov` roles and team functions (`maps(t)`, `prev(t)`, `streak(t)` and the rest), patterns and `veto[k]`: Milestone 4.
- `control strength`: Milestone 5.

### SQL shape
One CTE per stage, named after the stage:

| Stage | What it holds |
|---|---|
| `base` | One row per series or played map, with only the columns the query uses, and joins only for the maps and events it uses |
| `filtered` | The `where` clause |
| `measured` | The measure, computed group keys, and an `excluded` reason |
| Final `SELECT` | `k`, `n`, `mean`, a count per exclusion reason, and the date range |

User values are bind parameters, and the same value reuses its number. Formats and `true`/`false` are written into the SQL.

Missing data is never dropped silently:
- **`where`:** a row whose `where` result is unknown because a value is missing (SQL's NULL, such as an event without a LAN flag) is excluded and counted under that value's reason.
- **Measure:** a row with any missing measure value is excluded and counted.
- **Group key:** a missing key is its own group, reported with `"key": null`.

The text and JSON both report exclusions, and W105 says so. `core/src/test/resources/golden/` has the generated SQL for each example.

## Results in Milestone 3
`n`, `k`, `rate`, `mean`, groups, exclusions, warnings, the date range, the canonical form and hash, the SQL and the permalink. `ci` and `baseline` stay `null` until Milestone 5.

| Warning | When |
|---|---|
| W101, W109 | At compile time |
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
| `GoldenSqlTest` | core | Generated SQL for 7 examples and 4 extra cases. Accept changes with `gradlew.bat :core:test -PupdateGolden=true`, then review the diff |
| `DifferentialTest` | cli | Q01, Q02, Q06, Q16, Q17, Q19 and Q20, compiled and run, match their hand-written SQL on a seeded synthetic dataset (Testcontainers, runs in CI). Also the JSON contract, determinism and exit codes |
| `PrototypeReferenceTest` | cli | Q01 gives 198/394 and Q02 708/904 from the CLI on the prototype; Q17 and Q19 give E501. Local only, since the CSV can't be committed |
