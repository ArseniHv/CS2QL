# API

The HTTP API is a thin Spring Boot layer (`api` module) over `engine`, which the CLI uses too, so both return the same Result JSON (`docs/result-json.md`). The API itself compiles nothing and computes no statistics. In production it also serves the web app (`web/`) from the same origin.

## Endpoints

| Method and path | Body or parameters | Answer |
|---|---|---|
| `POST /api/query` | `{"query": "...", "dataset": "lp_..."}`. `dataset` is optional and defaults to the default version | 200 with a Result JSON. 422 with a Result JSON holding `errors` if the query doesn't compile. A successful run stores its permalink |
| `POST /api/check` | Same body | 200 with `{"errors": [...], "warnings": [...]}`. Compiles only and runs no SQL. The editor calls it as the user types |
| `GET /api/r/{hash}/{version}` | | The stored query, run again on its own version. 404 if no query is stored under that link |
| `GET /api/r/{hash}/{version}/rows` | `offset` (default 0), `limit` (1 to 100, default 25) | One page of the matches behind the number, newest first (see "Evidence rows") |
| `GET /api/examples` | | The clickable examples (`api/src/main/resources/examples.json`) |
| `GET /api/datasets` | | The versions, which one is the default, and each one's coverage and sources |
| `GET /api/teams` | `q` (1 to 40 characters), `dataset` (optional) | Up to 8 teams whose name or alias contains `q`: exact matches first, then prefixes, then the rest, each by series played. For the question builder's autocomplete. Shares the checks' rate limit |
| `GET /api/catalog` | `dataset` (optional) | The version's maps, tiers, formats and date range, for the question builder |

A result's `permalink` is `/r/<hash>/<version>`. The web app opens that path, and the API serves it under `/api`. `<hash>` is the SHA-256 of the canonical query, so different layouts of one query share a link.

## Permalinks

A permalink stores the query text and the dataset version (`cs2ql_app.permalinks`), not the answer. Opening it runs the query again. The same normalised query on the same version gives the same answer, byte for byte apart from `computed_at` (`docs/verification.md`). A link keeps its version after a newer version is promoted. Only queries that compiled and ran are stored.

## Evidence rows

```json
{
  "cs2ql": "1", "dataset": "lp_9ca9818f5795", "query_hash": "sha256:...", "available": true,
  "total": 43727, "offset": 0, "limit": 25,
  "rows": [
    { "series_id": 64210, "team": null, "map": null, "hit": true, "value": null,
      "series": { "date": "2026-11-17", "event": "...", "tier": "C", "lan": false, "format": "bo3",
                  "team_a": "...", "team_b": "...", "maps_a": 1, "maps_b": 2, "winner": "...",
                  "maps": [ { "number": 1, "name": "Ancient", "played": true, "winner": "...",
                              "rounds_a": 5, "rounds_b": 13 } ] } }
  ]
}
```

The rows are the per-row query's rows (`evidence.rows.sql`), so they're exactly the ones the rate or the average counted. `team` is the pov team, `map` the map number at maps grain, `hit` the measure of a rate and `value` the measure of an average. A `count` has no per-row query, so `available` is false and `rows` is empty.

## Limits

These keep one visitor from harming the service. Each can be set in `application.properties` or through an environment variable.

| Limit | Default | Answer when hit |
|---|---|---|
| Query length | 2,000 characters | 413 `query_too_long` |
| Statement timeout, per SQL statement | 10 s | 504 `timeout` |
| Queries running at once | 4, then up to 5 s of waiting | 503 `busy` |
| Queries per client (run, permalink, rows) | 30 a minute, bursts of 10 | 429 `rate_limited` with `Retry-After` |
| Checks per client | 120 a minute | 429 |
| Request body | 64 KB (Tomcat and Caddy) | 413 |

The client is the remote address. Behind Caddy, it's the forwarded address (`CS2QL_FORWARD_HEADERS=native`). Results are cached by query text and version, 256 at a time. A version never changes, so a cached result is never stale.

**Database role.** The API connects as `cs2ql_api`, never as the owner (`db/ApiAccess`). The role can SELECT every dataset version and SELECT and INSERT permalinks. It can't change data, can't create tables, has its own 20 s statement timeout and allows at most 20 connections. Queries also run in read-only transactions with the 10 s timeout. User values are always bind parameters. `ingest migrate` creates the role when `CS2QL_API_DB_PASSWORD` is set, and every load grants the new version to it.

## Usage counts

`UsageCounter` counts each query run (`POST /api/query`) and each permalink view (`GET /api/r/...`) into `cs2ql_app.usage_daily`: day, kind, dataset version, query hash (empty when the query didn't compile), whether it compiled, and a count. Checks, rows and examples aren't counted.

Distinct visitors per day go into `cs2ql_app.visitors_daily`. A visitor is an HMAC-SHA256 of the client address and user agent, under a random key that exists only in the API's memory and changes at midnight UTC. Only the count is written. The hashes are dropped with the key, so visits can't be linked across days, and no address can be recovered. A restart picks a new key, so someone seen before and after a restart counts twice: the visitor count is an upper bound. At most 200,000 visitors a day are remembered.

Nothing that identifies a person is stored: no IP addresses, user agents, cookies or query texts beyond the permalinks that already exist. Caddy keeps no access log (`deploy/Caddyfile` has no `log` directive). The web app's footer says so. A failed count is logged and dropped; it never fails the request.

Reading them, as the database owner:

```sql
SELECT day, sum(n) FILTER (WHERE kind = 'query') AS queries,
       sum(n) FILTER (WHERE kind = 'permalink') AS permalink_views
FROM cs2ql_app.usage_daily GROUP BY day ORDER BY day;
SELECT day, visitors FROM cs2ql_app.visitors_daily ORDER BY day;
```

## Errors

Refusals have one shape: `{"error": {"code": "rate_limited", "message": "Too many queries. Try again in 4 s."}}`. The codes are `empty_query`, `bad_request`, `query_too_long`, `no_dataset`, `no_permalink`, `bad_page`, `rate_limited`, `busy`, `timeout` and `internal`. A 500 says only "Something went wrong on the server". The cause goes to the server log.

## Running it locally

```bash
docker compose up -d
CS2QL_API_DB_PASSWORD=pick-a-local-password ./gradlew :ingest:run --args="migrate"
./gradlew :api:bootRun --args=--spring.datasource.password=pick-a-local-password
npm --prefix web run dev
```

Pass the password as an argument as shown. `bootRun` runs in the Gradle daemon's environment, which may not have the variable. The web app is on http://localhost:5173 and proxies `/api` to port 8080. Tests: `./gradlew :api:test` (PostgreSQL through Testcontainers) and `npm --prefix web test`.
