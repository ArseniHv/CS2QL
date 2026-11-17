# Result JSON, v1

The CLI and the API return the same JSON. This page is the contract. Milestone 5 fills in the statistics, but the shape is fixed now, so the CLI, API and web app can be built against it. Until then, `ci` and `baseline` are `null` in every result and group.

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
      "verdict": "consistent with the coin-flip baseline"
    }
  },
  "groups": [],
  "excluded": [],
  "warnings": [
    { "code": "W110", "message": "History starts at the start of the dataset (2025-03-25).", "line": null, "column": null }
  ],
  "evidence": {
    "sql": "SELECT count(*) FILTER (WHERE s.winner_id = m1.winner_id) AS k, ...",
    "params": [2, 1, "2025-03-01"],
    "rows": { "count": 394, "url": "/r/<hash>/<dataset version>/rows" }
  },
  "permalink": "/r/<hash>/<dataset version>",
  "computed_at": "2026-11-17T12:00:00Z"
}
```

The JSON above shows its shape, not real output: the W110 warning only appears for queries that use history functions. The numbers in `result` are the reference result for example Q01: Wilson interval with z = 1.96, and an exact two-sided binomial test against 50%.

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
| `result.ci` | object or null | `level`, `low`, `high`, and `method`: `"wilson"` or `"cluster_bootstrap"`. Bootstrap results also give `resamples` and `seed` |
| `result.baseline.coin_flip` | number or null | Model rate with every map a coin flip. `null` when the measure doesn't depend on this series' map results |
| `result.baseline.strength` | number or null | Model rate from Elo, with `control strength` only |
| `result.baseline.p_value` | number or null | Two-sided test against the strength baseline if present, otherwise the coin-flip baseline. In grouped results, Benjamini-Hochberg-adjusted |
| `result.baseline.verdict` | string | Plain-language reading. It uses "consistent with" or "no sign of", never causal words |
| `groups` | array | One entry per group, each with a `key` object (`{"lan": true}`) and its own `n`, `k`, `rate`, `mean`, `ci` and `baseline`. The excluded group has `"key": null` |
| `excluded` | array | `{"reason": "no previous series", "rows": 159}`, one entry per reason. Never left out when rows were dropped |
| `warnings` | array | `code`, `message`, `hint`, `line` and `column`. `hint` is `null` when there's nothing to suggest. `line` and `column` are `null` when no part of the query is at fault |
| `evidence.sql`, `evidence.params` | string, array | The generated SQL as shown to users, and its parameters in order |
| `evidence.rows` | object | How many matches are behind the number, and where to list them |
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
