# CS2QL

A typed query language for professional Counter-Strike 2 series statistics. You write a short query, and CS2QL compiles it to PostgreSQL. The answer comes with its sample size, a 95% confidence interval, the right baseline, a plain-language verdict, the matches behind the number and the SQL that produced it.

**Try it:** https://cs2ql-454165512085.europe-west1.run.app

![CS2QL running a query on the live site: the map 1 winner wins 80.2% of BO3s against a 75% coin-flip baseline, and in series that go to a decider the figure drops to 49.4%, consistent with a coin flip. Then the matches behind the number and the generated SQL.](docs/media/demo.gif)

```
series bo3
measure winner = map[1].winner
```

```
dataset   lp_46f22765d82a, rows from 2023-09-27 to 2026-12-06
result    35508 of 44267 = 80.21%
95% CI    79.84% to 80.58% (wilson)
baseline  coin flip 75.00%, p = 0
verdict   higher than the coin-flip baseline of 75.0%; chance alone rarely gives a gap this large (p < 0.0001)
```

The baseline is 75%, not 50%. Even if every map were a coin flip, the map 1 winner would need only one of the next two maps. Most stat sites never show that, so "80% of map 1 winners win the series" sounds more impressive than it is.

## What it does

- **Deterministic.** The same query on the same dataset version always gives the same answer, bootstrap intervals included. Every result names its dataset version, and every share link pins it.
- **Series-aware.** Map order (`map[1].winner`), roles (`pov t = stronger`, `pov t = map[2].winner`), win/loss patterns (`maps(t) ~ "LWW"`), history (`series(t, 5)`, `streak(t)`, `prev(t)`) and played, unplayed and decider maps.
- **Honest statistics.** Every rate has N, a 95% interval (Wilson, or a cluster bootstrap over series when rows aren't independent), a coin-flip baseline worked out from the format, and with `control strength` an expected rate from pre-series Elo. Many groups get a Benjamini-Hochberg correction. Rows with missing data are counted and reported, never silently dropped. Verdicts say "consistent with" or "no sign of" and never claim causes.
- **Evidence.** The list of matches behind each number, both generated SQL queries with their parameters, the canonical form of the query, and a permanent link.

A few more queries, on Liquipedia data from September 2023 to December 2026:

| Question | Query | Result |
|---|---|---|
| Once a BO3 goes to a decider, does winning map 1 still matter? | `series bo3 where score = 2-1 measure winner = map[1].winner` | 49.4% (8,535 of 17,294), consistent with a coin flip (p = 0.09) |
| Does the map 2 winner carry momentum into the decider? | `series bo3 pov t = map[2].winner where score = 2-1 measure map[3].winner = t control strength` | 50.5% against 50.6% expected from Elo (p = 0.87): no sign of momentum |
| Do teams on a 3+ win streak win more than their strength says? | `series pov t = any where streak(t) >= 3 measure winner = t control strength` | 54.6% against 55.9% expected: no sign of a hot hand |

### Question templates

Replace `X` and `Y` with teams (names or aliases, such as `Vitality` or `vit`), `M` with a map, `N` with a number, `D` with a date such as `2025-01-01`, and `E` with part of an event name. Line breaks are optional.

| You want to know | Query |
|---|---|
| How often a team wins, against what its ratings expect | `series pov t = X where date >= D measure winner = t control strength` |
| A team against higher-rated opponents | `series pov t = X where elo(opponent(t)) > elo(t) measure winner = t control strength` |
| A team after losing map 1 | `series bo3 pov t = X where map[1].loser = t measure winner = t control strength` |
| A head-to-head record | `series where teams = {X, Y} measure winner = X` |
| A team on one map | `maps where X in teams and name = M measure winner = X` |
| A team's map pool | `maps where X in teams measure winner = X group by name` |
| Whether map 1 decides the series | `series boN measure winner = map[1].winner` |
| How often teams come back after losing map 1 | `series bo3 pov t = any where map[1].winner != t measure winner = t` |
| Reverse sweeps (lose map 1, win the next two) | `series bo3 pov t = any where maps(t) ~ "LWW" measure count` |
| Whether the favourite wins as often as expected | `series boN pov t = stronger measure winner = t control strength` |
| Momentum into the decider | `series bo3 pov t = map[2].winner where score = 2-1 measure map[3].winner = t control strength` |
| Form: teams that won their last N | `series pov t = any where series(t, N) ~ "W*" measure winner = t control strength` |
| Fatigue: a loss in the last N days | `series bo3 pov t = any where prev(t).lost and days_since(prev(t)) <= N measure winner = t control strength` |
| Streaks: N or more wins in a row | `series pov t = any where streak(t) >= N measure winner = t control strength` |
| Big events only | `series bo3 where tier in {S, A} and lan measure winner = map[1].winner` |
| One event series | `series where event contains "E" measure count` |
| How often a map goes to overtime | `maps measure overtime group by name` |
| How often a decider is played, by map | `series bo3 measure maps_played = 3 group by decider_map` |

With `series(t, N)`, the pattern must match the whole window: `"W*"` means every one of the last N was a win. Any measure about a team winning can take `control strength`, which adds the rate expected from pre-series Elo. Picks and bans (`map[1].picker`, `first_ban(t)`) exist in the language but no public dataset has them, so on Liquipedia data they give error E501 instead of an empty result.

More in [docs/examples.md](docs/examples.md) (20 checked questions) and the [language spec](docs/language.md). On the site, **Build a question** turns these templates into fill-in-the-blank questions with team search, and shows the query each one becomes, so you can learn the language by changing the blanks.

## How it works

```mermaid
flowchart LR
    subgraph ingest["ingest (offline)"]
        LP[Liquipedia API<br/>throttled, cached] --> P[wikitext parser<br/>team codes by date] --> SB[series builder<br/>named rejections] --> ELO[Elo from strictly<br/>earlier series]
    end
    ELO --> DB[(PostgreSQL<br/>one schema per<br/>dataset version)]
    subgraph core["core (no database)"]
        T[query text] --> AN[ANTLR parse] --> AST[AST<br/>sealed records] --> SEM[semantic analysis<br/>against a catalog] --> PL[logical plan] --> SQL[SQL + bind params]
    end
    SQL --> RUN[engine: JDBC runner]
    DB --> RUN
    RUN --> ST[statistics<br/>Wilson, bootstrap,<br/>baseline model]
    ST --> J[Result JSON]
    J --> CLI[cs2ql CLI]
    J --> API[Spring Boot API] --> WEB[React + CodeMirror]
```

- **Compiler** (`core`): an ANTLR 4 grammar, an AST of sealed interfaces and records, and semantic analysis that resolves team names and aliases, checks types and capabilities, and catches shape errors (`map[3]` in a 2-0) with line and column. Then a logical plan and readable SQL with one CTE per stage and every user value in a bind parameter. `core` never touches a database. See [docs/compiler.md](docs/compiler.md).
- **Baseline model** (`core/model`): for each row it enumerates the series' possible map sequences and gives P(measure | the query's conditions) under p = 1/2 or p from Elo. The runner re-evaluates every row's measure in the model. If the model and the SQL ever disagree, the baseline is withdrawn instead of shown.
- **Statistics** (`stats`, no dependencies): Wilson, a percentile cluster bootstrap with a seed from the query hash and dataset version, exact binomial and Poisson-binomial tests, and Benjamini-Hochberg.
- **Data** (`ingest`): a Liquipedia adapter (balanced-brace wikitext parsing, team codes resolved per date, forfeits and `Default` maps rejected with named reasons) and a monthly refresh that re-reads changed revisions and stops when many old series change. A dataset version is a content hash (`lp_<hash>`) and is never edited once loaded. See [docs/ingest.md](docs/ingest.md) and [docs/elo.md](docs/elo.md).
- **API and web** (`api`, `web`): thin Spring Boot endpoints over the same engine as the CLI, with rate limits, a restricted database role and permalinks, plus a React app with inline compiler errors. See [docs/api.md](docs/api.md).

How it's checked: differential tests against hand-written SQL, jqwik property tests against an independent evaluator on generated datasets, and golden SQL files, all on real PostgreSQL through Testcontainers. The [reference results](docs/reference-results.md) from the prototype dataset are checked on local builds only, because that CSV can't be committed. See [docs/verification.md](docs/verification.md). The [technical write-up](docs/writeup.md) covers the compiler design and the hardest SQL problem.

As an outside check, ten questions went to both CS2QL and HLTV's AI assistant, HLTV Brain ([comparison](research/launch/brain-comparison.md)). Vitality's head-to-head against Spirit and its per-map record since 2025 matched exactly, series for series and map for map, and the headline rates agreed within about a point, even though the two use different data sources. CS2QL answered in seconds, where Brain took 15 to 170 seconds.

## Running it locally

You need Java 21 and Docker. In Git Bash, or any POSIX shell:

```bash
docker compose up -d
./gradlew :ingest:run --args="liquipedia --offline"   # needs the Liquipedia cache, see docs/ingest.md
./gradlew :cli:installDist
cli/build/install/cs2ql/bin/cs2ql -e "series bo3 measure winner = map[1].winner"
./gradlew build                                        # all tests, needs Docker for Testcontainers
```

How it runs: the live site is the `api` image from the [Dockerfile](Dockerfile) on Google Cloud Run, with PostgreSQL on Neon, both on free tiers. [compose.prod.yaml](compose.prod.yaml) and [deploy/](deploy/) run the same stack on one small server, with Caddy for HTTPS.

## Prior art

CS2QL builds on ideas from:

- **SDQL**, a query language for traditional sports statistics, used mainly for betting research, with previous-game references such as `p:W`. CS2QL's `prev(t)` and `series(t, n)` play the same role.
- **SportSQL**, an academic natural-language-to-SQL system for Premier League data.
- **HLTV Brain**, HLTV's AI assistant for CS statistics on HLTV's own data.
- **csdb.gg, bo3.gg and other CS2 stats sites**, which cover head-to-head records, vetoes and match data far more broadly than CS2QL does.

CS2QL is narrower than those sites: series and map results only, with no rounds, players or live data. What it adds is a language for series-shaped questions and a statistical answer to each one.

## Data and credits

- Match and map results: [Liquipedia](https://liquipedia.net/counterstrike/Main_Page) contributors, CC BY-SA 3.0, through its public API at no more than one request every 2.5 seconds.
- Cross-check: [Counter-Strike Pro Matches](https://www.kaggle.com/datasets/ektarr/counter-strike-pro-matches) by Maxim (Kaggle `ektarr`), CC BY-SA 4.0. The uploader says the data was collected from [cybersport.ru](https://cybersport.ru/).
- Prototype map picks (research and tests only): [lc-leonardo/cs2-match-prediction](https://github.com/lc-leonardo/cs2-match-prediction), data from bo3.gg.

Raw data isn't committed. See [data/README.md](data/README.md) for how to get it. Derived data stays under its source's licence. If you hold rights to any of this data and want it removed, open an issue.

CS2QL is a non-commercial project. It has no betting features and isn't affiliated with any of the sites above. Team strength (Elo) is used only as a statistical control and is never shown as a ranking.

## Licence

Code: [MIT](LICENSE). Data keeps its own licence (see above).
