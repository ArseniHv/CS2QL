# CS2QL language, v1

**Status: frozen on 2026-11-17.** Any change to v1 needs an entry in `docs/decisions.md`.

CS2QL asks questions about professional CS2 series and answers them with a rate, a sample size, a confidence interval, a baseline and the matches behind the number. Examples with their SQL, checked on real data, are in `docs/examples.md`. The schema they target is `db/src/main/resources/db/migration/V1__schema.sql`. Files use the extension `.cs2ql`.

## Principles

1. **Same query and dataset, same answer.** Results depend only on the query text and the dataset version (see "Determinism").
2. **Series are first-class.** Map order, team roles, W/L patterns and vetoes are built in, not left to joins.
3. **Undefined values are never silently dropped.** If a value can be undefined because of a series' shape, the query fails to compile. If it's undefined because the data has a gap, the row is excluded and counted.
4. **The dataset says what it knows.** A query that needs data the dataset doesn't have fails with a clear error.

## A query at a glance

```cs2ql
series bo3                      # grain and optional format
pov t = map[1].picker           # bind a team role per row (optional)
where map[1].winner != t        # filter (optional)
measure winner = t              # what to measure: a condition, count or avg
group by lan                    # split the result (optional)
control strength                # add the strength-expected rate (optional)
```

The clauses always come in this order. Only the grain and `measure` are required. Keywords are case-insensitive and written in lower case.

## Lexical structure

| Token | Form | Examples |
|---|---|---|
| Comment | `#` to end of line | `# map 1 only` |
| Integer | digits, optionally after `-` | `3`, `20`, `-2` |
| Date | `YYYY-MM-DD` | `2025-03-01` |
| Score | digit `-` digit, no spaces | `2-1`, `3-0` |
| String | double-quoted, `\"` escapes a quote | `"LWW"`, `"Natus Vincere"` |
| Name | letters, digits and `_`, with at least one letter | `t`, `Vitality`, `9z`, `3DMAX`, `Dust2` |
| Symbols | `= != < <= > >= ~ ( ) [ ] { } , .` | |

The lexer takes the longest match, so `2025-03-01` is a date, `2-1` a score and `9z` a name. There's no arithmetic in v1, so `-` only appears inside dates and scores, or as the sign of an integer (`streak(t) <= -2`; added 2026-11-19, see `docs/decisions.md`).

**Team names** are names or strings. A team whose name has spaces or punctuation, or is all digits, needs quotes: `"Natus Vincere"`, `"Virtus.pro"`, `"500"`. Lookup is case-insensitive and goes through the dataset's alias table, so `NaVi` can resolve to Natus Vincere.

**Map names** are names resolved against the dataset's map list: `Mirage`, `Dust2` (also `"Dust II"`), `Cache`.

**Name resolution order** when a bare name could mean several things: the `pov` variable, then a field or keyword, then a map name where a map is expected, then a team name. A team whose name collides with a field must be quoted.

## Grammar

```ebnf
query      = grain [pov] [where] measure [group_by] [control] ;
grain      = ("series" | "maps") [format] ;
format     = "bo1" | "bo3" | "bo5" ;
pov        = "pov" NAME "=" role ;
role       = "any" | "winner" | "loser" | "stronger" | "weaker" | "picker"
           | map_ref "." ("winner" | "loser" | "picker")
           | team ;
where      = "where" expr ;
measure    = "measure" ("count" | "avg" expr | expr) ;
group_by   = "group" "by" expr ["," expr] ;
control    = "control" "strength" ;

expr       = and_expr {"or" and_expr} ;
and_expr   = not_expr {"and" not_expr} ;
not_expr   = "not" not_expr | predicate ;
predicate  = value [ compare_op value
                   | "in" value
                   | "~" STRING
                   | "contains" STRING
                   | "between" value "and" value ] ;
compare_op = "=" | "!=" | "<" | "<=" | ">" | ">=" ;
value      = literal | set | call | path | "(" expr ")" ;
path       = NAME {"." NAME} | map_ref ["." NAME] | veto_ref "." NAME ;
map_ref    = "map" "[" INTEGER "]" ;
veto_ref   = "veto" "[" INTEGER "]" ;
call       = NAME "(" [expr {"," expr}] ")" ["." NAME] ;
set        = "{" value {"," value} "}" ;
literal    = [ "-" ] INTEGER | DATE | SCORE | STRING | "true" | "false" ;
team       = NAME | STRING ;
```

The ANTLR grammar in Milestone 3 must accept exactly this language.

## Grain and rows

The grain says what one row is.

| Grain | One row is | Rows independent? |
|---|---|---|
| `series` | one series | yes |
| `series` with `pov t = any` | one series and one of its two teams, so two rows per series | no |
| `maps` | one played map | no, maps of one series are related |
| `maps` with `pov t = any` | one played map and one of its teams | no |

An optional format after the grain keeps only series of that format: `series bo3`, `maps bo5`.

When rows aren't independent, confidence intervals use a cluster bootstrap over series, and the result says so (W104).

## Types

| Type | Values | Operators |
|---|---|---|
| Bool | `true`, `false`, conditions | `and`, `or`, `not`, `=`, `!=` |
| Int | integers | `= != < <= > >=`, `between` |
| Date | dates | `= != < <= > >=`, `between` |
| Score | `2-1`, `3-0`, ... | `=`, `!=`, `in` |
| Format | `bo1`, `bo3`, `bo5` | `=`, `!=`, `in` |
| Team | resolved team names | `=`, `!=`, `in` |
| Map | resolved map names | `=`, `!=`, `in` |
| Tier | labels the dataset defines | `=`, `!=`, `in` |
| Text | event names | `=`, `!=`, `contains "text"` (case-insensitive) |
| Seq | a W/L sequence | `~` only |
| Set of T | `{A, B}`, `teams`, `bans(t)` | `=` (same members), `in` (right side) |

Comparing values of different types is error E201. Using an operator a type doesn't have is E202.

## Fields

### Series grain

| Field | Type | Meaning | Needs |
|---|---|---|---|
| `date` | Date | Day the series was played | |
| `year` | Int | Year of `date` | |
| `format` | Format | | |
| `score` | Score | **Unordered**: winner's maps, then loser's. `2-1` matches either team winning 2-1 | |
| `maps_played` | Int | Played maps | |
| `winner`, `loser` | Team | | |
| `teams` | Set of Team | The two teams | |
| `event` | Text | Event name | `events` |
| `tier` | Tier | Event tier | `tier` |
| `lan` | Bool | Event played on LAN | `lan` |
| `decider_map` | Map | Map left after the veto, played or not | `unplayed_maps` |
| `map[n]` | map | The n-th **played** map, 1-based play order (not veto step) | |
| `veto[k]` | veto step | The k-th veto step | `veto_order` |

### Map fields

These work as `map[n].field` at series grain, and as plain `field` at maps grain.

| Field | Type | Meaning | Needs |
|---|---|---|---|
| `name` | Map | | |
| `number` | Int | Play order, from 1 | |
| `winner`, `loser` | Team | | |
| `picker` | Team | Team that picked the map. Undefined on deciders | `picks` |
| `decider` | Bool | This map is the decider: map 1 of a BO1, map 3 of a BO3, map 5 of a BO5 | |
| `margin` | Int | Round difference | `rounds` |
| `overtime` | Bool | More than 24 rounds played (MR12) | `rounds` |
| `rounds(t)` | Int | Rounds won by `t` | `rounds` |

At maps grain, the parent series' fields are available as `series.field` (`series.winner`, `series.score`). `date`, `year`, `format`, `event`, `tier`, `lan` and `teams` also work without the prefix, since a map and its series share them.

### Team functions

`t` is any team expression, usually the `pov` variable.

| Function | Type | Meaning | Needs |
|---|---|---|---|
| `score(t)` | Score | **Ordered**, from t's side. `score(t) = 1-2` means t lost 1-2 | |
| `opponent(t)` | Team | The other team | |
| `maps(t)` | Seq | t's W/L on the played maps, in order. A reverse sweep is `"LWW"` | |
| `prev(t)` | previous series | t's previous series in any format | |
| `days_since(prev(t))` | Int | Days between that series and this one | |
| `series(t, n)` | Seq | t's last n results before this series, in any format, oldest first. `n` is 1 to 20 | |
| `streak(t)` | Int | t's run coming in, counting every format: `+3` means three wins in a row, `-2` two losses, `0` no history | |
| `elo(t)` | Int | t's Elo before this series | `elo` |
| `picks(t)`, `bans(t)` | Set of Map | Maps t picked or banned in this series | `picks`, `bans` |
| `first_ban(t)` | Map | t's first ban | `bans` |

A previous series has the fields `won`, `lost`, `date`, `format`, `opponent`, `score` (from t's side) and `maps` (t's W/L sequence). A veto step has `action` (`pick`, `ban` or `decider`), `team` and `map`.

History is strictly chronological: series are ordered by date, then by the dataset's tie-break order, and every format counts. A BO1 loss is part of a team's form. A team's history starts at the start of the dataset, and results say so (W110). On a dataset without match times, such as the prototype, the W110 message also says that same-day series follow a fixed tie-break order, not real start times.

## Roles

`pov t = role` binds `t` to one team per row. Every role must name exactly one team in every row it keeps.

| Role | Grain | `t` is | Undefined when |
|---|---|---|---|
| `any` | both | each team in turn: two rows per series or map | never |
| `winner`, `loser` | both | the series winner or loser; at maps grain, the map's | never |
| `map[n].winner`, `map[n].loser` | series | that map's winner or loser | map n not guaranteed: E303 |
| `map[n].picker` | series | the team that picked map n | map n is the decider: E304. Picker unknown: excluded |
| `picker` | maps | the team that picked this map | deciders not ruled out: E304 |
| `stronger`, `weaker` | both | higher or lower rating before the series | equal or missing ratings: excluded |
| a team, e.g. `Vitality` | both | that team, in the rows where it plays | never |

Two more checks apply to roles:
- **W101:** `pov t = any` plus `measure winner = t` (or `loser`) gives exactly 50% when nothing in `where` mentions `t`.
- **W109:** a team literal in `measure`, such as `measure winner = Vitality`, warns unless `where` or `pov` requires that team to play.

## Patterns

`seq ~ "pattern"` is true when the **whole** sequence matches. `maps(t) ~ "WW"` matches only a 2-0, never the end of a 2-1.

| Syntax | Meaning |
|---|---|
| `W`, `L` | a win, a loss |
| `.` | either |
| `ab` | `a` then `b` |
| `a\|b` | `a` or `b` |
| `( )` | grouping |
| `*`, `+`, `?` | zero or more, one or more, optional |
| `{m}`, `{m,}`, `{m,n}` | exactly m, at least m, between m and n |

The compiler parses patterns with its own grammar and rejects anything else (E204), so a pattern is always safe to bind. It's sent as the parameter `^(pattern)$` to PostgreSQL's `~` operator.

History patterns need a window: `series(t, 5) ~ "L*W?L*"`. An unbounded `series(t) ~ ...` is E307, because matching a team's entire history is rarely what anyone means, and it's costly. For the common case, current streaks, use `streak(t)`.

## Measures

| Form | Result | Interval |
|---|---|---|
| `measure <condition>` | rate: k of n rows | Wilson for independent rows; cluster bootstrap otherwise |
| `measure count` | n rows | none |
| `measure avg <Int expression>` | mean | cluster bootstrap over series |

`group by` takes one or two expressions of type Bool, Int, Format, Map, Team, Tier or Score. A W/L sequence or a set can't be a key (E403). Rows whose key is undefined go into a separate group of excluded rows, which is reported. Groups with fewer than 30 rows get W103. With more than one group, p-values against the baseline are adjusted with Benjamini-Hochberg (W108).

`control strength` needs a measure about a team winning: `winner = X`, `map[n].winner = X`, or at maps grain `winner = X`, where `X` is a team expression. Anything else is E401. It needs the `elo` capability.

## Undefined values

There are two cases, and each has its own rule.

**1. Undefined because of the series' shape: compile error.** These are visible in the query text, and silently conditioning on them would change the question.

| Expression | Exists when | Guards that make it exist |
|---|---|---|
| `map[n]` | n ≤ maps played | Always: n ≤ 1 (BO1), n ≤ 2 (BO3), n ≤ 3 (BO5). More with `score = 2-1` (BO3, n ≤ 3), `score = 3-1` (BO5, n ≤ 4), `score = 3-2` (BO5, n ≤ 5), `score in {...}`, `maps_played = k`, `maps_played >= k` |
| `map[n].picker` | map n isn't the decider | BO3: n ≤ 2. BO5: n ≤ 4. Never in a BO1. Without a format in the grain: E306 |
| `picker` at maps grain | the map isn't the decider | `not decider`, or `number <= 2` with BO3, `number <= 4` with BO5 |

A guard counts only as a top-level `and` term of `where`, not inside `or` or `not`. Asking for a map that can't exist for the format, such as `map[4]` in a BO3, is E302.

**2. Undefined because the data has a gap: excluded and counted.** These depend on the data, not the query.

- `prev(t)` and `days_since(prev(t))` when t has no earlier series in the dataset.
- `series(t, n)` when t has fewer than n earlier series.
- `stronger` and `weaker` when a rating is missing or tied, and `control strength` when a rating is missing (a tie just gives p = 1/2).
- A field whose capability exists, but which is missing for some rows, such as an unknown picker.

Each reason is reported with its row count in `excluded` (W105). An excluded row is never counted as false.

## Baselines

Every rate comes with a baseline, from a simple model: **each map is won independently, and team t wins a map with probability p.**

- **Coin flip:** p = 1/2 for every map.
- **Strength** (`control strength`): p = 1 / (1 + 10^((elo(opponent) − elo(t)) / 400)), from ratings before the series.

For each row, the compiler enumerates the possible map-result sequences of the format. That's at most 32, for a BO5. It then computes P(measure | the parts of `where` that depend on this series' map results), and the baseline is the average over eligible rows. Conditions that don't depend on this series' results stay fixed per row: dates, teams, history, picks and ratings.

Checks against `docs/examples.md`:

| Query | Model result |
|---|---|
| Map 1 winner wins a BO3 (Q02) | 3/4 under coin flip |
| ...given the series went 2-1 (Q01) | 1/2 under coin flip |
| Map 1 winner wins a BO5 (Q16) | 11/16 under coin flip |
| A BO3 needs a decider | 1/2 under coin flip |
| Team t wins a BO3 (Q05, Q13) | p²(3 − 2p) under strength |
| Map 2 winner wins the decider of a 2-1 (Q12) | p under strength |

Besides the fixed conditions, two things are held at the row's real values: group keys that depend on map results (`group by score` gives 1 for 2-0 and 1/2 for 2-1 in Q02), and a `pov` role taken from results (in Q12, t is this series' map 2 winner, so the strength baseline is that team's chance of winning a map). Round scores are treated as fixed, since the model has no rounds.

The p-value is two-sided, against the strength rate with `control strength`, otherwise against the coin flip. For independent rows it's exact (Poisson-binomial over the rows' model probabilities); otherwise it's a cluster-robust score test over series.

If the measure doesn't depend on the current series' map results, such as `measure prev(t).won`, there's no baseline, and the result says so. The same goes for the few shapes the model can't evaluate, such as a history function of a role taken from results. `count` and `avg` have no baseline in v1.

## Capabilities

A dataset version declares what it has. A query that uses a field needing a missing capability fails with E501. A capability that covers only part of the dataset's date range gives W106.

| Capability | Enables | Prototype CSV | Kaggle v9 | Liquipedia (planned) |
|---|---|---|---|---|
| `results` | series, `score`, `winner`, `map[n].winner` | yes | yes | yes |
| `map_order` | `map[n]` | yes | yes (about 98% right) | yes |
| `rounds` | `margin`, `overtime`, `rounds(t)` | no | yes | yes |
| `picks` | `picker`, `map[n].picker`, `picks(t)` | yes | no | no |
| `bans` | `bans(t)`, `first_ban(t)` | no | no | no |
| `veto_order` | `veto[k]` | no | no | no |
| `unplayed_maps` | `decider_map` | no | no | yes |
| `strength` | `stronger`, `weaker` | rank | Elo (Milestone 2) | Elo (Milestone 2) |
| `elo` | `control strength`, `elo(t)` | no | Elo (Milestone 2) | Elo (Milestone 2) |
| `events` | `event` | no | yes | yes |
| `tier` | `tier` | no | yes (1, 2, 3) | yes (S, A, B, C) |
| `lan` | `lan` | no | no | yes |

`decider` (Bool) and `maps_played` come from the format and results, so every dataset has them.

## Determinism

- **Canonical form:**
  - Comments are removed.
  - Keywords are written in lower case, with one clause per line and single spaces.
  - Team and map names are replaced by their canonical names, and numbers have no leading zeros.
  - Patterns stay as written.
- **Query hash:** SHA-256 of the canonical form in UTF-8. Two queries that differ only in layout, case or team alias have the same hash.
- **Result identity:** the query hash plus the dataset version. A permalink stores both.
- **Bootstrap:** 2,000 percentile resamples over series, recorded in the result. The seed is the first 64 bits of SHA-256(`query hash + ":" + dataset version`), where the query hash is written as in the result (`sha256:...`). Group i, counted from 1, appends `":" + i`.
- **Numbers in results:** rates, intervals and baselines are rounded half-even to 4 decimal places.

## Errors and warnings

Every error and warning has a code, a line and column, and where possible a hint. The compiler reports all the errors it finds, not only the first.

| Code | Meaning |
|---|---|
| E001 | Syntax error: unexpected token, with what was expected |
| E101 | Unknown field |
| E102 | Unknown team, with "did you mean" suggestions |
| E103 | Unknown map |
| E104 | Variable isn't bound (no matching `pov`) |
| E105 | Name already in use: a `pov` variable can't shadow a field |
| E201 | Type mismatch |
| E202 | Operator not defined for this type |
| E204 | Invalid pattern |
| E205 | Set mixes types |
| E301 | Field not available at this grain |
| E302 | Map index out of range for the format |
| E303 | `map[n]` isn't guaranteed to exist: add a guard |
| E304 | Undefined for this structure: picker of a decider |
| E305 | Score impossible for the format |
| E306 | A format is needed: say `bo3` or `bo5` in the grain |
| E307 | History pattern needs a window, or the window is outside 1 to 20 |
| E401 | `control strength` needs a measure about a team winning |
| E402 | `avg` needs an Int expression |
| E403 | This type can't be a group key |
| E404 | More than two group keys |
| E501 | Dataset lacks a capability the query needs |
| W101 | Result is 50% by construction |
| W102 | Small sample: n below 30 |
| W103 | A group has fewer than 30 rows |
| W104 | Rows aren't independent, so the interval uses a cluster bootstrap |
| W105 | Rows excluded, with reasons and counts |
| W106 | A capability covers only part of the date range |
| W107 | Date range shorter than 90 days |
| W108 | Several groups, so p-values are adjusted with Benjamini-Hochberg |
| W109 | A team in `measure` isn't required to play |
| W110 | History starts at the start of the dataset. Without match times, same-day order is a fixed tie-break |
| W111 | The strength rate for a series result treats maps as independent, which overstates favourites by about 2 points (added in Milestone 5). A gap smaller than that reads "no clear sign of a difference" in the verdict (Milestone 8) |

`docs/examples.md` lists queries that must trigger these.

## Compiling to SQL

- **Pipeline:** text, then ANTLR parse tree, then AST, then semantic analysis, then logical plan, then PostgreSQL SQL plus bind parameters.
- **Parameters:** values the user typed are bind parameters: dates, numbers, scores, team ids, map names and patterns. Values from closed sets are inlined, because they're part of the query's shape: format, veto actions, `W`/`L` and history window sizes.
- **Shown vs executed SQL:** the generated SQL is shown with numbered parameters (`$1`). It's executed through JDBC with `?`, repeating a value wherever its number repeats.
- **Readability:** one CTE per stage (base rows, roles, filters, measure), with names that match the query. Exclusion counts are computed next to the result, never dropped.
- **No `MATCH_RECOGNIZE`:** PostgreSQL 18.7 doesn't support it (checked 2026-11-17). Patterns use regular expressions over W/L strings. History uses window functions; streaks use gaps-and-islands.

## Out of scope for v1

- Arithmetic, user-defined functions and macros (`let`), subqueries, and several measures in one query.
- Ordering, limits and top-N lists, such as "teams with the best decider record".
- More than two group keys, and comparing two queries in one result.
- Player-, round- and economy-level data: players, sides, pistol rounds, clutches, money.
- Live data, predictions, odds and anything for betting.
- Natural-language input (backlog: an LLM may write queries, never numbers).
- History windows beyond 20 series, and unbounded history patterns.
- Baselines for `count` and `avg`, and user-defined baselines.
- BO2 and other formats.
- Writing or editing data.

## Settled at the freeze

1. **Event names:** `event contains "text"` (case-insensitive) only. There are no patterns on text.
2. **History across formats:** `prev(t)`, `series(t, n)` and `streak(t)` count every format.
3. **Same-day order:** there's no separate warning. W110 says when a dataset has no match times.
