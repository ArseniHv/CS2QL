# CS2QL

*Formerly VetoQL.*

A typed query language for professional Counter-Strike 2 series statistics. Every answer is reproducible, shows the matches behind it, and says whether the number is actually surprising.

> **Status:** in development. The [v1 language spec](docs/language.md) is frozen, with [20 checked examples](docs/examples.md). Liquipedia data loads into PostgreSQL as versioned datasets ([ingest](docs/ingest.md)). The [compiler and CLI](docs/compiler.md) run the whole v1 language: filters, roles, patterns, history and vetoes. Every rate comes with a 95% confidence interval, a coin-flip baseline (and a strength baseline with `control strength`), a p-value and a plain-language verdict. Correctness is checked by differential and property-based tests against independent evaluators, with measured query times ([verification](docs/verification.md)). A Spring Boot [API](docs/api.md) and a React web app run queries from a shareable link, with the matches behind each number and the generated SQL. They aren't deployed yet ([deploy plan](docs/deploy.md)). A monthly refresh builds new dataset versions from Liquipedia revisions ([ingest](docs/ingest.md#monthly-refresh)). See [PLAN.md](PLAN.md).

## What it will do

```
series bo3 where score = 2-1 and date >= 2025-03-01
measure winner = map[1].winner
control strength
```

- **Deterministic:** the same query on the same dataset version always gives the same answer.
- **Series-aware:** map order, team roles (`map[1].picker`), win/loss patterns (`maps(t) ~ "LWW"`) and vetoes.
- **Honest statistics:** sample size, 95% confidence interval, the right baseline, strength control and warnings on every result.
- **Evidence:** the matches behind each number, the generated SQL and a permanent link.

## Prior art

CS2QL builds on ideas from:

- **SDQL**, a query language for traditional sports statistics, with previous-game references such as `p:W`.
- **SportSQL**, an academic natural-language-to-SQL system for the Premier League.
- **HLTV Brain**, HLTV's AI assistant for CS statistics.
- **csdb.gg, bo3.gg and other CS2 stats sites**, which cover head-to-head records, vetoes and match data.

## Data and credits

- Match and map results: [Liquipedia](https://liquipedia.net/counterstrike/Main_Page) contributors, CC BY-SA 3.0, through its public API.
- Cross-check: [Counter-Strike Pro Matches](https://www.kaggle.com/datasets/ektarr/counter-strike-pro-matches) by Maxim (Kaggle `ektarr`), CC BY-SA 4.0. The uploader says the data was collected from [cybersport.ru](https://cybersport.ru/).
- Prototype map picks (research and tests only): [lc-leonardo/cs2-match-prediction](https://github.com/lc-leonardo/cs2-match-prediction), data from bo3.gg.

Raw data isn't committed. See [data/README.md](data/README.md) for how to get it. Derived data stays under its source's licence. If you hold rights to any of this data and want it removed, open an issue.

CS2QL is a non-commercial project. It has no betting features and isn't affiliated with any of the sites above.

## Licence

Code: [MIT](LICENSE). Data keeps its own licence (see above).
