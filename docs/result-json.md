# Result JSON, v1

The CLI and the API return the same JSON. This page is the contract. Milestone 5 filled in the statistics: `ci`, `baseline` and `strength_strata`.

## Rules

- **Determinism:** the same query hash and dataset version give the same JSON, byte for byte, apart from `computed_at`.
- **Rounding:** every rate, interval bound, baseline and mean is rounded half-even to 4 decimal places and written as a JSON number. Counts are integers.
- **Absent values:** a value that doesn't apply is `null`, never left out. A `count` measure has `"rate": null`, for example.
- **Versioning:** `"cs2ql"` is the contract version. Adding a field doesn't change it. Removing or renaming one does.

## Success

```json
{
  "cs2ql": "1",
  "query": {
    "text": "series bo3 where score = 2-1 and date >= 2025-03-01\nmeasure winner = map[1].winner",
    "canonical": "series bo3\nwhere score = 2-1 and date >= 2025-03-01\nmeasure winner = map[1].winner",
    "hash": "sha256:<64 hex digits>"
  },
  "dataset": {
    "version": "prototype-2025-09",
    "date_range": { "from": "2025-03-25", "to": "2025-09-12" },
    "sources": [ { "name": "bo3.gg via lc-leonardo/cs2-match-prediction", "licence": "research and tests only" } ]
  },
  "grain": "series",
  "rows_independent": true,
  "measure": { "kind": "rate", "text": "winner = map[1].winner" },
  "result": {
    "n": 394,
    "k": 198,
    "rate": 0.5025,
    "mean": null,
    "ci": { "level": 0.95, "low": 0.4534, "high": 0.5516, "method": "wilson" },
    "baseline": {
      "coin_flip": 0.5,
      "strength": null,
      "p_value": 0.9598,
      "verdict": "consistent with the coin-flip baseline of 50.0%"
    },
    "strength_strata": null
  },
  "groups": [],
  "excluded": [],
  "warnings": [
    { "code": "W110", "message": "History starts at the start of the dataset (2025-03-25).", "line": null, "column": null }
  ],
  "evidence": {
    "sql": "SELECT count(*) FILTER (WHERE s.winner_id = m1.winner_id) AS k, ...",
    "params": [2, 1, "2025-03-01"],
    "rows": { "count": 394, "url": "/r/<hash>/<dataset version>/rows", "sql": "WITH base AS (...) SELECT * FROM filtered ORDER BY series_id" }
  },
  "permalink": "/r/<hash>/<dataset version>",
  "computed_at": "2026-11-17T12:00:00Z"
}
```

The JSON above shows its shape, not real output: the W110 warning only appears for queries that use history functions. The numbers in `result` are the reference result for example Q01, and the CLI reproduces them on the prototype (`PrototypeReferenceTest`): Wilson interval with z = 1.96, and an exact two-sided binomial test against 50%.

A bootstrap interval looks like this:

```json
"ci": { "level": 0.95, "low": 0.5392, "high": 0.5527, "method": "cluster_bootstrap", "resamples": 2000, "seed": "51ab088f1ca0afa4" }
```

With `control strength`, `strength_strata` splits the rows by the measured team's Elo gap over its opponent:

```json
"strength_strata": [ { "elo_gap": { "from": 0, "to": 50 }, "n": 12281, "k": 6666, "rate": 0.5428, "expected": 0.552 } ]
```

## Fields

| Field | Type | Meaning |
|---|---|---|
| `query.text` | string | The query as typed |
| `query.canonical` | string | Canonical form, which the hash is computed from (see `docs/language.md`) |
| `query.hash` | string | `sha256:` and 64 hex digits |
| `dataset.version` | string | Dataset version id |
| `dataset.date_range` | object | First and last series date in the data the query used. Every result shows it |
| `dataset.sources` | array | Each source's name and licence, for credits |
| `grain` | `"series"` or `"maps"` | |
| `rows_independent` | bool | `false` with `pov t = any` or at maps grain, so intervals use a cluster bootstrap |
| `measure.kind` | `"rate"`, `"count"` or `"avg"` | |
| `result.n` | int | Eligible rows |
| `result.k` | int or null | Rows where the condition holds. Rates only |
| `result.rate` | number or null | k / n |
| `result.mean` | number or null | `avg` only |
| `result.ci` | object or null | `level`, `low`, `high`, and `method`: `"wilson"` (a rate over independent rows) or `"cluster_bootstrap"` (rows that aren't independent, and every `avg`). Bootstrap results also give `resamples` and `seed`, the seed as 16 hex digits. `null` for `count` and when n = 0 |
| `result.baseline` | object or null | Present for rates. `null` for `count` and `avg`, which have no baseline in v1 |
| `result.baseline.coin_flip` | number or null | Model rate with every map a coin flip. `null` when the measure doesn't depend on this series' map results, or the model can't evaluate the query; the verdict says which |
| `result.baseline.strength` | number or null | Model rate from Elo, with `control strength` only |
| `result.baseline.p_value` | number or null | Two-sided test against the strength baseline if present, otherwise the coin-flip baseline. In grouped results, Benjamini-Hochberg-adjusted |
| `result.baseline.verdict` | string | Plain-language reading. "consistent with ..." at p ≥ 0.05, otherwise "higher (or lower) than ...; chance alone rarely gives a gap this large", or "no baseline: ..." with the reason. Under W111 (a series result with `control strength`), a gap smaller than the strength rate's known error of about 2 points reads "no clear sign of a difference ...", whatever the p-value, and other strength verdicts end with the W111 caveat. Never causal words |
| `result.strength_strata` | array or null | With `control strength`: rows by the measured team's Elo gap, `elo_gap.from` (inclusive) to `elo_gap.to` (exclusive, `null` is open), with `n`, `k`, `rate` and the strength-expected rate `expected`. `expected` holds the measured team at the row's real one: in `winner = map[1].winner` it's that team's chance after winning map 1. Rows where the measured team isn't in the series are left out |
| `groups` | array | One entry per group, each with a `key` object (`{"lan": true}`) and its own `n`, `k`, `rate`, `mean`, `ci`, `baseline` and `strength_strata`. The excluded group has `"key": null`, and its p-value isn't adjusted or counted in the adjustment |
| `excluded` | array | `{"reason": "no previous series", "rows": 159}`, one entry per reason. Never left out when rows were dropped |
| `warnings` | array | `code`, `message`, `hint`, `line` and `column`. `hint` is `null` when there's nothing to suggest. `line` and `column` are `null` when no part of the query is at fault |
| `evidence.sql`, `evidence.params` | string, array | The generated SQL as shown to users, and its parameters in order |
| `evidence.rows` | object | How many matches are behind the number, where to list them, and `sql`: the per-row query the statistics were computed from (`null` for `count`) |
| `permalink` | string | Stable link built from the hash and dataset version |
| `computed_at` | string | UTC time. The only field that isn't deterministic |

## Errors

A query that doesn't compile returns no result, only errors:

```json
{
  "cs2ql": "1",
  "query": { "text": "series bo3 measure map[3].winner = winner", "canonical": null, "hash": null },
  "errors": [
    {
      "code": "E303",
      "message": "map[3] isn't guaranteed to exist: a BO3 has a third map only when it goes 2-1.",
      "hint": "Add `where score = 2-1`.",
      "line": 1, "column": 20, "end_line": 1, "end_column": 26
    }
  ],
  "warnings": []
}
```

Lines and columns start at 1. `end_column` is exclusive.
