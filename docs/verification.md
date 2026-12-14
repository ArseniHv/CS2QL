# Verification

How CS2QL checks that its numbers are right, what it measured, and what isn't covered. Every count here comes from a test run or the benchmark on 2026-11-19.

## The checks

| Check | What it compares | Where | In CI |
|---|---|---|---|
| Reference results | Ten numbers from the prototype CSV (`docs/reference-results.md`), through the Java loader and the compiler | `cli/PrototypeReferenceTest`, `ingest/ReferenceResultsTest` | No: they need the gitignored CSV, so run them locally |
| Differential tests | All 20 examples, compiled, against their hand-written SQL in `docs/examples.md` on seeded synthetic data: every group, every exclusion reason, and the strength baselines of Q05, Q12, Q13 and Q14 | `cli/DifferentialTest` | Yes |
| Property-based differential test | Generated datasets and generated queries against an independent Java evaluator (below) | `engine/PropertyTest` | Yes |
| Golden SQL | The SQL text of 31 queries, so any change to the generator shows up as a diff to review | `core/sql/GoldenSqlTest` | Yes |
| Semantic errors | Every documented error code; one query per error site in `Analyzer`, checking code, message and position | `core/check/AnalyzerTest`, `core/check/DiagnosticCoverageTest` | Yes |
| Determinism | Canonical form and hash under layout, comments, keyword case and team aliases; byte-identical JSON across runs, bootstrap included | `core/check/CanonicalPropertyTest`, `cli/DifferentialTest` | Yes |
| Statistics | Known values (R's `p.adjust`, the reference intervals) and properties of every interval and test | `stats/StatsTest`, `stats/StatsPropertyTest` | Yes |
| Outside sources | Liquipedia against Kaggle: 4,874 of 4,964 complete series joined, map winners differ in 3 | `ingest crosscheck-kaggle`, `docs/ingest.md` | No: it needs the Kaggle CSV |

## Property-based tests

jqwik 1.10.2 generates the inputs; when a property fails it shrinks them to a small counterexample.

**Compiler against an independent evaluator** (`engine/PropertyTest`). Each try generates a dataset of 1 to 45 series between 4 teams (random formats, map results, unplayed deciders listed or not, ratings with ties) and 1 to 4 queries from 10 families: map 1 winner, maps played, `count`, `avg`, `maps(t) ~ pattern`, `series(t, n) ~ pattern`, `streak(t)` above or below a threshold, `pov t = map[1].winner`, `pov t = stronger` and a named team, with optional format, date and score filters and `group by format`. Patterns are random strings from the pattern grammar. The dataset goes through the real loader into PostgreSQL 18 (Testcontainers), and the result of every query must equal what the evaluator gives:

- n, k and the mean; every group; the total of excluded rows; the first and last date
- the interval method (Wilson for one row per series, cluster bootstrap for `pov t = any`), and an interval that contains the rate
- the coin-flip baseline, which the evaluator computes by enumerating every map sequence of the format, conditioned on the row's filters, with a role taken from results held fixed
- W102, W103 and W107, exactly when their thresholds say

The evaluator is written from `docs/language.md`, not from the compiler: history by date (each series gets its own day), patterns with `java.util.regex` instead of PostgreSQL's regex engine, and Kleene logic for `where`. CI runs 60 tries with a fixed seed. Seeds 7 and 99 were also run at 150 tries each, so 360 datasets and about 900 queries agreed. As a check that the test can fail, making the evaluator match patterns anywhere in the sequence fails it, and jqwik shrinks the failure to a single row.

**Determinism** (`core/check/CanonicalPropertyTest`, 300 tries each). On generated valid queries, the canonical form is a fixed point, and extra spaces, newlines, tabs, comments, keyword case and team aliases (`vit`, `"Team Vitality"`) never change the canonical form or the hash.

**Statistics** (`stats/StatsPropertyTest`). Wilson intervals stay in [0, 1], contain the rate, are symmetric in wins and losses, and narrow with more rows. Binomial p-values are probabilities, symmetric, and 1 at the mode. The Poisson-binomial path agrees with the binomial for equal rows, two independent ways to the same number. Benjamini-Hochberg never lowers a p-value, keeps their order, and ignores input order. The bootstrap is deterministic, and its interval lies between the most extreme cluster rates. The fast bounded draw (below) gives exactly the JDK's draws.

### What the property tests found

- **`streak(t) <= -2` was a syntax error.** The spec says `streak(t)` is negative for losing runs, but the grammar had no negative numbers. Integer literals now take a sign (`docs/decisions.md`).
- **The evaluator was wrong once.** It counted tied-rating rows as excluded even when `where` had filtered them out. The compiler, like Q10's hand-written SQL, counts only rows that `where` keeps. The evaluator was fixed, not the compiler.

## Coverage of semantic errors

JaCoCo (`./gradlew :core:jacocoTestReport`, report in `core/build/reports/jacoco`) showed that 30 of the roughly 70 places where `Analyzer` reports an error had no test. `DiagnosticCoverageTest` now has one query for each: it must give exactly one error, with the expected code, a message from that site and a position inside the query. Now no error site is untested. Coverage of `core` without the generated parser: 90.0% of lines and 77.5% of branches; `Analyzer` alone 93.5% and 78.6%.

`DiagnosticCoverageTest` also reads the code table in `docs/language.md` and fails if any documented code isn't checked by name in some test. The one exception is **W106** (a capability covering only part of the date range): it's documented, but nothing gives it, since no v1 dataset declares partial capabilities.

## Performance

Measured on 2026-11-19 on `lp_9ca9818f5795` (64,451 series, 126,338 played maps): AMD Ryzen 5 7535HS (6 cores, 12 threads), 15 GB RAM, Windows 11, PostgreSQL 18 in Docker 29.9.2, Java 21.0.8. Run it with

```bash
./gradlew :cli:bench --args="--runs 20 --explain build/plans"
```

`Bench` runs 18 queries: the 15 examples that work on Liquipedia data (Q03, Q07, Q08, Q09 and Q18 need picks) and three extra shapes. **Compile time** is parse, analysis, plan and SQL, timed 1,000 times per query after 300 warm-up rounds. **Query time** is `QueryRunner.run` end to end after 2 warm-up runs, 20 runs each: the counts query, the per-row query, the baseline model and the bootstrap. It doesn't include JVM start-up or connecting.

| | p50 | p95 | max |
|---|---:|---:|---:|
| Compile, all 18 queries | 81 µs | 205 µs | |
| Query, all 18 queries, before Milestone 6 (5 runs each) | 749 ms | 3,730 ms | 4,286 ms |
| Query, all 18 queries, now (20 runs each) | 671 ms | 2,427 ms | 2,888 ms |

| Query | n | p50 (ms) | p95 (ms) | SQL before (ms) | SQL now (ms) |
|---|---:|---:|---:|---:|---:|
| Q01 | 10,454 | 225 | 242 | 118 | 113 |
| Q02 | 43,727 | 560 | 610 | 310 | 305 |
| Q04 | 8,643 | 364 | 451 | 669 | 392 |
| Q05 | 20,584 | 1,426 | 1,719 | 2,088 | 997 |
| Q06 | 19 | 27 | 32 | 14 | 13 |
| Q10 | 13,438 | 480 | 581 | 367 | 353 |
| Q11 | 13,438 | 580 | 665 | 462 | 444 |
| Q12 | 13,438 | 655 | 716 | 519 | 448 |
| Q13 | 14,622 | 1,449 | 1,676 | 2,421 | 1,517 |
| Q14 | 7,079 | 1,207 | 1,281 | 4,580 | 1,244 |
| Q15 | 18,394 | 1,529 | 1,622 | 2,215 | 1,444 |
| Q16 | 375 | 32 | 39 | 17 | 15 |
| Q17 | 126,338 | 2,599 | 2,741 | 964 | 795 |
| Q19 | 43,727 | 675 | 724 | 738 | 440 |
| Q20 | 64,451 | 1,142 | 1,208 | 45 | 44 |
| X1 `pov t = stronger`, `control strength` | 32,996 | 753 | 822 | 473 | 465 |
| X2 `streak(t) <= -3`, by format | 13,431 | 1,086 | 1,174 | 1,880 | 1,141 |
| X3 tier S/A LAN, by tier | 2,423 | 95 | 107 | 79 | 69 |

"SQL" is the `Execution Time` of `EXPLAIN (ANALYZE, BUFFERS)` for the counts query plus the per-row query. Instrumentation makes it slower than the real run, so it's only for comparing plans.

### What changed, and why

1. **`team_series` is materialised** (migration V2). Every history query (`prev`, `series(t, n)`, `streak`) rebuilt the view: 128,902 correlated lookups for `map_seq`, then a sort for the window, 0.8 to 1 s each time, and twice in Q14. Now it's computed once when a version is loaded. Q14's SQL went from 4.6 s to 1.2 s.
2. **One index, `team_series (team_id, team_seq)`.** The history window now reads it in order (`Index Scan using team_series_team_seq`, no sort) in Q05, Q13, Q14, Q15 and X2. An index on `(series_id, team_id)` was tried, and no plan used it, so it was dropped. No other index was added: the other plans scan `series` once because they read most of it, and `team_strength` lookups use its primary key.
3. **JIT off** (`SET LOCAL jit = off`). In Q02, Q04 and Q19, PostgreSQL spent about 140 ms compiling the plan, more than it saved.
4. **The bootstrap.** JFR profiling of Q17 put about 80% of the CPU samples in `ClusterBootstrap.interval`: 2,000 resamples over up to 64,451 series, for the totals and again for each group. The remainder in each draw now uses a precomputed inverse instead of a division (1.65 s to about 0.9 to 1.5 s for 64k clusters in isolation), and the totals and groups run in parallel. Each draw is the same as before, so no number changed. JSON from `main` and from this branch is identical, apart from `computed_at`, for five bootstrap queries on the full dataset.

### Where the time goes now

Q17 and Q20 spend under 0.8 s in SQL but 1 to 2.6 s in total. The rest is the cluster bootstrap over all 64k series. The next step, if the web app needs it, is to resample groups of identical clusters with multinomial counts. That's statistically the same bootstrap and much faster, but it changes every bootstrap interval, so it needs a decision. Second: `maps(t)` still uses a correlated subquery over `maps` (Q04, 0.4 s) where it could read `team_series.map_seq`. That would change the golden SQL.

## Load test

Measured on 2026-12-02 on `lp_5786f7df2c0b`, locally. The production API image ran at 2 CPUs with 1 GB, PostgreSQL 18 ran at 1 CPU, and there was no proxy, roughly the Cloud Run + Neon setup the live site runs on. The rate limits were raised for the test, since every virtual user comes from one address. Same laptop as above. Run it with

```bash
./gradlew :cli:loadtest --args="--url http://localhost:18080 --users 1,4,8,16,32 --seconds 20"
```

`LoadTest` sends `POST /api/query` from N virtual users at once for 20 s per step, **with no pause between requests**, so N users stand for many more real visitors, who read results between queries. The mix:
- half are the site's 10 examples, answered from the result cache after their first run;
- 35% are a light query with a random start date, so it misses the cache;
- 15% are a heavy one: a history query with `control strength` and a cluster bootstrap, also with a random date.

Seeds are fixed, so a rerun sends the same requests.

| Users | Requests | Per second | p50 (ms) | p95 (ms) | p99 (ms) | Max (ms) | 200 | 503 busy |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 1 | 28 | 1.4 | 582 | 2,137 | 4,133 | 4,133 | 28 | 0 |
| 4 | 61 | 2.9 | 1,071 | 4,094 | 4,201 | 4,201 | 61 | 0 |
| 8 | 101 | 4.2 | 80 | 5,789 | 7,084 | 7,686 | 101 | 0 |
| 16 | 144 | 5.6 | 75 | 7,997 | 8,962 | 9,303 | 127 | 17 |
| 32 | 310 | 12.0 | 88 | 6,191 | 8,701 | 9,357 | 236 | 74 |

What it shows:
- **Up to 8 back-to-back users, nothing fails.** Cached examples answer in about 80 ms. Queries the cache hasn't seen take seconds, and the heavy ones dominate the tail.
- **From 16 users, the 4-query limit refuses work.** Requests that wait 5 s for a slot get 503 "busy": 12% at 16 users, 24% at 32. That's the limit working as designed (`docs/api.md`, "Limits"): it keeps the server responsive instead of letting queries pile up.
- **The database CPU is the bottleneck for new queries.** The p50 at 1 and 4 users (0.6 to 1.1 s) comes from queries that miss the cache.

### On the live site

Measured on 2026-12-05 against https://cs2ql-454165512085.europe-west1.run.app: Cloud Run in `europe-west1` (2 CPUs, 1 GiB, one instance at most) and Neon Free in Frankfurt. The same tool and mix ran from the author's laptop in Poland, with the live rate limits raised for those few minutes and restored afterwards.

| Users | Requests | Per second | p50 (ms) | p95 (ms) | p99 (ms) | Max (ms) | 200 | 503 busy |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 1 | 19 | 0.9 | 919 | 5,162 | 5,162 | 5,162 | 19 | 0 |
| 4 | 55 | 2.5 | 1,424 | 3,441 | 3,575 | 3,575 | 55 | 0 |
| 8 | 108 | 4.9 | 1,262 | 3,732 | 4,820 | 5,031 | 108 | 0 |
| 16 | 146 | 5.7 | 1,971 | 6,058 | 7,476 | 8,020 | 143 | 3 |
| 32 | 176 | 6.7 | 3,172 | 9,115 | 9,633 | 11,058 | 174 | 2 |

What it shows:
- **Up to 8 back-to-back users, nothing fails,** and from 16 only 5 of 322 requests got "busy". That's fewer than locally, because each request takes longer, so fewer are in flight at once.
- **Even cached answers take about a second.** Every request still writes to Neon (the permalink and the usage count) over the network, and Neon's smallest compute is a fraction of a CPU. Locally a cached answer took 80 ms.
- **Throughput is about 5 to 7 requests a second,** set by the database: Neon's free compute is the bottleneck, not Cloud Run.
- **Cold starts.** After 15 minutes without traffic, Cloud Run stops the instance. Measured on 2026-12-05 after 15.5 minutes idle: the API process started in 2.5 s (Spring 1.94 s, with the class-data archive and Cloud Run's start-up CPU boost), the first page load took 3.2 s against 0.2 s warm, and the first database call took 1.3 s, including Neon waking up. So the first visitor after a quiet spell waits about 3 s for the page.

The 504 test queries are in the live usage counts for 2026-12-05, from one visitor; subtract them when quoting usage. The limit and the wait are left as they are until real traffic shows a need.

## Security checks

Run on 2026-12-05 against the live site, plus a review of the code and the whole git history. Every check is non-destructive.

| Check | Result |
|---|---|
| SQL injection through text, team names and the `dataset` field | Text is a bind parameter and runs as plain text; a quoted team name is an unknown team (422); any schema name other than a dataset version is refused (404) |
| Dataset and permalink paths (`../`, encoded slashes, bad hashes) | 400 or 404, with no file access or server version in the response |
| Regular expressions in patterns | Restricted to `W`, `L` and regex operators. A nested pattern ran in 0.8 s, oversized repeats are compile errors, and every statement has a 10 s timeout |
| Query length, body size, nesting | Queries over 2,000 characters get 413. Bodies over 64 KB get 413 **before** they're read (`RequestSizeFilter`, added after this review: the API used to read the whole body first, and Cloud Run accepts up to 32 MB). 900 nested parentheses compile fine |
| Rate limiting | Holds at 30 queries a minute per client. Faked `X-Forwarded-For` and `Forwarded` headers, with private or public addresses, don't create new buckets: the API trusts only the platform's proxy |
| Headers | CSP, `X-Frame-Options: DENY`, `nosniff`, a referrer policy, and HSTS on HTTPS. No CORS headers, so other sites can't read responses. Plain HTTP redirects to HTTPS |
| Errors and hidden paths | No stack traces or messages in errors. `/actuator`, `/.git/config`, `/WEB-INF`, `application.properties` and the like all return 404 |
| Methods and malformed input | PUT and TRACE are refused, malformed JSON gets 400, the wrong content type gets 415 |
| Database role | The API connects as a role that can read datasets and add permalinks and usage counts, and nothing else (`ApiAccessTest`). The database owner's password never leaves the author's machine; the API's password is in Google Secret Manager |
| Writes that can fail | A failed permalink save no longer fails the query (changed after this review), so a full or read-only database can't take every query down |
| Front end | No raw HTML anywhere in the web app; React escapes all text |
| Dependencies | `npm audit` finds no known vulnerabilities, including the test tools (Vitest was upgraded to 4.1.12 for that). The container runs as an unprivileged user |
| Git history | No secrets, keys, `.env` files, dumps or data files in any commit. The only passwords are test and placeholder values |

Not covered: an automated scan of the Java dependencies against the CVE database, and load from many networks at once.

## Known limits

- **The evaluator shares the spec with the compiler.** If `docs/language.md` is ambiguous, both can agree on the wrong reading. The hand-written SQL and the reference results are the other checks.
- **Generated data is simpler than real data:** four teams, no rounds, no picks or vetoes, one event, one series per day. Veto fields, rounds, maps grain and `control strength` baselines are covered by the differential tests, not the property tests.
- **Same-day ordering isn't tested by properties,** since generated series each get their own day. Real data breaks ties by start time and source order.
- **Strength baselines** are checked against hand-written SQL on synthetic data, not by an independent model, and they inherit the independent-maps gap (W111).
- **Reference and Kaggle checks need local files**, so CI doesn't run them.
- **Benchmarks are from one laptop** with a warm database cache. The live load test above ran from one machine, so it tests the server, not many networks at once.
