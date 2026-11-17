# Decisions

One short entry per real decision, newest last. Each says what was chosen, why, and what was rejected.

## 2026-11-05: Code licence is MIT
MIT is short, standard for portfolio projects and puts no burden on readers. Rejected Apache-2.0: its patent grant adds nothing for this project. Data licences stay separate (see README).

## 2026-11-05: Kaggle `ektarr` v9 is the bootstrap results source
It has format, map order (implied), round scores and lineups for about 4,000 valid BO3s across all tiers, and it reproduces the reference first-map numbers. It's good enough to build Milestones 1 to 3. It isn't final: it has no picks or vetoes, under half its matches have map rows, and its data was taken from cybersport.ru's private API, so its CC BY-SA 4.0 label may not cover everything. Keep ingest adapter-based so the primary source can change. Evidence: `research/milestone0_data_check.md`.

## 2026-11-05: Vetoes come from the LiquipediaDB API (pending a key)
**Superseded on 2026-11-06, see below.**
Vetoes are one of the four pillars, and Kaggle has none. LiquipediaDB has a clear licence (CC BY-SA 3.0, which can be adapted under 4.0) and is free to apply for. Rejected for now: CounterQuant (no longer public), esportsodds (paid, and its terms ban redistribution), and the prototype CSV (six months, top 50 only, picks without bans). If no key arrives before Milestone 4, veto queries fail with a "dataset lacks veto data" error rather than being faked.

## 2026-11-05: Map winner comes from round scores, never `team1_win`
From March 2026, `team1_win` on map rows holds the match winner, not the map winner (it disagrees with the rounds on 492 of 3,007 map rows). Before then it matches the rounds every time. Round scores are consistent across both periods.

## 2026-11-05: Map play order comes from `game_id`, checked by series logic
All maps of a match share one timestamp, so `game_id` is the only ordering signal. A 2-1 BO3 where one team wins maps 1 and 2 is impossible, so ingest rejects it and counts it (25 of 1,686). The order still needs the hand check in `research/hand_check.md`, since errors that keep a legal order can't be detected this way.

## 2026-11-05: Teams are identified by name, never `team_id`
`team_id` is new for almost every appearance (308 ids for B8 Esports). Resolve by case-folded name plus an alias table.

## 2026-11-05: Milestone 0 profiling is in Python, product ingest stays in Java
`research/` holds one-off analyses, and the prototype script was already Python. The repeatable ingest in Milestone 2 is Java, as planned, and must reproduce the same counts.

## 2026-11-06: Milestone 0 gate passes on Kaggle v9
Winners are right in 15/15 hand-checked matches and 345/345 against bo3.gg. Order is right in 12/12 hand-checked series and 339/345 against bo3.gg, on series that pass the logic check. All 3 flagged series were truly out of order, so rejecting them is right. The roughly 2% that slip through are a known limit. They could change `map[1]` facts, not winners.

## 2026-11-06: LiquipediaDB isn't the veto source
This replaces the 2026-11-05 plan, which rested on an assumption I hadn't checked. Liquipedia's CS wikitext has no veto fields: 0 of 13 sampled pages, 4 old pages wiki-wide. LiquipediaDB draws on the same wiki content, so a key is unlikely to add vetoes. Its Basic and Premium plans are also marked temporarily unavailable. No key is needed for what Liquipedia does offer.

## 2026-11-06: Liquipedia's MediaWiki API is the planned primary results source
In 10 disputed series, Liquipedia agreed with bo3.gg or the hand check every time, and with Kaggle never. It has a clear licence (CC BY-SA 3.0), needs no key, gives play order directly, and adds LAN status, tier and the unplayed map. Kaggle's data came from a private API, so its licence is less certain. Costs are a wikitext parser and team-code resolution. This depends on a coverage pilot at the start of Milestone 2. Kaggle stays as a cross-check, and for player stats if those are ever needed. Rejected: staying on Kaggle, because of its order errors, missing maps and provenance.

## 2026-11-06: No automated bo3.gg access without permission
bo3.gg is the only free source shown to have picks and bans, but its `robots.txt` disallows `/api/` and the site links no terms of use. The `cs2api` wrapper would work technically, and that's not a reason to use it. Ask first (`docs/bo3gg-data-request.md`). The prototype CSV stays research and tests only.

## 2026-11-06: Rejected paid veto sources
esportsodds has the data, but public display needs the $299 a month Pro plan and ends when the plan does. Standard ($99) has no public display. Cito is an aggregator with no rights-cleared feed, and its free tier reaches back only 30 days. Neither suits a non-commercial project. GRID's site now lists commercial plans only.

## 2026-11-06: Fallback if bo3.gg says no: veto facts without team attribution
Liquipedia gives played maps, order, decider and, by elimination, the banned set. `map[n].picker` and team-level bans then stay "not in this dataset" errors on the public site, so the language stays honest about what it knows. Rejected: inferring pickers, which would be inventing data.

## 2026-11-17: GitHub repo stays private until launch, commits use the noreply email
The author prefers to hide early work. The cost is that the repo link in the Liquipedia User-Agent and the bo3.gg request 404s for others, so the User-Agent also carries the author's profile URL. Commits use `229994688+ArseniHv@users.noreply.github.com`, so the personal email never enters a history that will become public. Rejected: public from day one (author's call), and the personal Gmail.

## 2026-11-17: One branch and one PR per milestone, merge commits, milestone tags
Each milestone gets a branch and a PR into `main`, merged with a merge commit and tagged `m0` to `m8`. PRs give GitHub Actions a place to run from Milestone 2 on, and they leave a readable record of each step for the portfolio. Rejected: committing straight to `main`, which mixes half-done work into the default branch. Also rejected: squash merges, which hide the step-by-step commits.

## 2026-11-17: CLAUDE.md is untracked and removed from history
`CLAUDE.md` holds working notes for the coding assistant, not project documentation, and the author doesn't want it published. It's gitignored and removed from all commits with `git filter-branch`, while the repo is private and only three commits long. Anything readers need moves to tracked docs; the reference results went to `docs/reference-results.md`. Rejected: leaving it in history, because it would become public at launch.

## 2026-11-17: Keyword-style syntax, `.vql` files, `#` comments
The query reads like the question (`series bo3 where ... measure ...`), it matches the original sketch, and it doesn't look like SQL, so nobody expects SQL semantics from it. Rejected: pipeline style, which is easier to generate but adds symbols without adding meaning; and SQL-like syntax, which invites people to write joins the language doesn't have. `#` comments can't clash with scores such as `2-1`, which `--` comments could.

## 2026-11-17: Undefined values: shape errors at compile time, data gaps excluded and counted
If a value is undefined because of a series' shape (`map[3]` in a 2-0, the picker of a decider), the query fails to compile unless a top-level `where` guard such as `score = 2-1` or `not decider` rules that case out. Silently conditioning on the shape would change the question. If a value is undefined because of a data gap (no previous series, missing rating, unknown picker), the row is excluded and the count is reported. This settles the Milestone 3 `map[n]` option. Rejected: implicit filtering with a warning (friendlier, but it hides selection), and SQL-style NULL semantics.

## 2026-11-17: History patterns need a window; streaks get a function
`series(t, n) ~ "..."` matches t's last n results (n from 1 to 20), and `streak(t)` gives the current run. Rejected: unbounded `series(t) ~ "W{5,}"` from the sketch. Matching against a team's whole history rarely means what users intend, it would need a different anchoring rule from `maps(t) ~`, and its SQL cost grows with history length. Patterns always match the whole sequence.

## 2026-11-17: One model for both baselines
Every rate's baseline comes from enumerating a format's map-result sequences under "each map is won independently with probability p". Coin flip uses p = 1/2, and `control strength` uses p from Elo. Both are conditioned on the parts of `where` that depend on the current series' results. This reproduces 75% (BO3 map 1 winner), 50% (given 2-1) and 68.75% (BO5), and the strength-expected rates in Q05 and Q12. Rejected: a hand-written table of baselines per query shape, which can't cover new queries.

## 2026-11-17: Strength is a dataset property, with separate `strength` and `elo` capabilities
`stronger`/`weaker` only need an ordering, while `control strength` and `elo(t)` need calibrated Elo. The prototype stores `-rank` as its rating, so `pov t = stronger` reproduces the reference rank results (227/394), while `control strength` is rejected on it. This removes the clash between "reference results must reproduce" and "use Elo in the product". Real datasets get Elo in Milestone 2.

## 2026-11-17: Bind user values, inline closed sets; show `$n`, execute `?`
Dates, numbers, scores, team ids, map names and patterns are bind parameters. Format, veto actions, `W`/`L` and history window sizes are inlined, because they shape the query, and PostgreSQL needs window frame sizes as constants. "Show SQL" uses numbered `$n` so readers can tell which value goes where. JDBC executes the same SQL with `?`, repeating values as needed.

## 2026-11-17: PostgreSQL 18 for development
The examples run on `postgres:18` (18.7), which has no `MATCH_RECOGNIZE`. So patterns use regular expressions over W/L strings, and history uses window functions (gaps-and-islands for streaks). Revisit if a later major version adds row pattern recognition.

## 2026-11-17: Maps-grain fields use the same names as `map[n]` fields
At maps grain the map's name is `name`, as in `map[1].name`, so the sketch's `group by map_name` became `group by name`. One name per concept is easier to learn and to compile.

## 2026-11-17: v1 language frozen
The author confirmed the 20 questions in `docs/examples.md` and the three open points:
- **Event names** get `contains` only, because event names need substring search, not W/L-style patterns.
- **History functions count every format,** because a BO1 loss is part of a team's form.
- **Same-day order** gets no extra warning: W110 notes when a dataset has no match times. A separate warning would fire on most prototype queries and teach users to ignore warnings.

Rejected: patterns on text, history per format, and a same-day warning.

## 2026-11-17: Liquipedia stays the main results source, whatever bo3.gg answers
bo3.gg would only add who picked and banned each map. The results layer has to come from Liquipedia either way, because it's the only free source with correct map order and a clear licence. If bo3.gg says no or doesn't answer, VetoQL ships map-level veto facts from Liquipedia, and team-level veto queries fail with E501. That keeps 15 of the 20 examples. Comparison: `research/source-options.md`.

## 2026-11-17: HLTV-derived third-party datasets are for research only
Datasets scraped from HLTV, such as the CC0-labelled `griffindesroches` Kaggle set with veto details, may be used to cross-check other sources, but never for public results. A scraper's licence label doesn't grant rights the scraper doesn't hold, and building on them would undercut the rule against scraping HLTV ourselves.

## 2026-11-17: bo3.gg dropped; team-level vetoes are out of v1's public data
The author doubts bo3.gg would agree, and it would only add 5 of the 20 example questions. So no request will be sent, and the draft is deleted. Public datasets get map-level veto facts from Liquipedia: played maps, play order, the decider and, once built, banned maps by elimination. `picks`, `bans` and `veto_order` stay in the language as capabilities, so `map[n].picker` and `first_ban(t)` fail with E501 on public data. They keep working on the prototype CSV, which still drives the reference tests. This supersedes the plan to ask bo3.gg.

## 2026-11-17: Project renamed from VetoQL to CS2QL
With bo3.gg dropped, public data has no team-level vetoes, so "VetoQL" promised something the product can't deliver. CS2QL says the domain at a glance, matches the data (CS2 only, from October 2023), echoes SDQL, and was free on GitHub, PyPI and npm when checked. Query files become `.cs2ql`, and the Result JSON version key becomes `"cs2ql"`. That's the only change to the frozen v1 spec: a rename, with no change in meaning. Rejected:
- CSQL: 197 GitHub repos, plus taken PyPI and npm names.
- DeciderQL: memorable, but needs explaining.
- SeriesQL: reads as time series to database people.
- Keeping VetoQL.

Earlier entries keep the old name as history.

## 2026-11-17: Liquipedia confirmed as the primary results source
The coverage pilot found all 54 sampled Kaggle BO3s on Liquipedia (95% CI 93.4-100%), evenly across tiers 1 to 3 and 2024 to 2026. Map order agreed in 51 of 53, and only one map's round score differed. Ingest will list Liquipedia's events by tier and date and fetch every subpage, rather than searching by event name: search found the right page for only 43 of 54. Kaggle stays as a cross-check. Details: `research/m2/coverage-pilot.md`.

## 2026-11-17: Ingest every CS2 tier, 50 pages per request
Liquipedia has 4,436 finished CS2 events (S 81, A 82, B 550, C 3,723), with 4,724 pages to fetch. At 50 pages per request, that's about 95 requests, roughly 4 minutes at one request every 2.5 seconds. Cost isn't a reason to cut tiers, so ingest S to C and record `tier` on every event. Queries filter with `tier` when they need to; v1 has no default tier filter. Updates compare `lastrevid` (50 pages per `prop=info` request) and refetch only changed pages. Events are found through `Category:CS2 Tournaments`, and match pages through the hidden `Category:Pages storing into original match table`, assigned to the event with the longest title prefix. Rejected: limiting to S+A+B to save time, which would save under 4 minutes and lose most of the events. Details: `research/m2/coverage-pilot.md`.

## 2026-11-17: A team is its Liquipedia page; codes resolve through template expansion
Matches name teams by codes (`tl`), and the code data isn't stored as readable wiki pages. So codes are resolved by `action=expandtemplates` on `{{Team|code|date}}`. The link target is the team's identity, and the display text is its name at that date. Calls are batched in POSTs, at most one every 30 seconds, and cached per code and date. Result: 8,348 of 8,348 codes resolve to 7,723 teams. Codes and display names become dated aliases. 56 codes switch team over time and are resolved per match date. Rejected: Kaggle's `team_id` (new for almost every appearance), and name-only matching, which can't tell rebrands from different teams.

## 2026-11-17: v1 loads BO1, BO3 and BO5 matches with played maps
The first full pull has 70,852 two-team finished matches. 66,675 have played maps (BO3 44,789, BO1 20,900, BO5 548, BO2 437), and 98.9% of those have a name and round score on every map. v1 loads BO1, BO3 and BO5 with at least one played map. Forfeits (4,012), BO2s, 1v1s, unparsable dates and duplicates are rejected and counted by reason, as the undefined-values rule requires. Rejected: loading forfeits as series with no maps. They'd need special cases in `score`, `maps_played` and every map-level query, for no analytical gain.

## 2026-11-17: Build setup
- **Gradle:** the 9.9.1 wrapper, with the wrapper jar and distribution checked against Gradle's published SHA-256 sums. Dependencies are pinned in `gradle/libs.versions.toml` to releases at least two weeks old.
- **Shared settings:** they live in the root `build.gradle.kts` (`subprojects`): Java 21, `-Xlint:all -Werror`, JUnit Platform, plus the configuration cache. Rejected for now: `buildSrc` convention plugins, which need the Kotlin DSL plugin and slow every build for a one-module project. Move to them when there are more than three modules.
- **Modules:** they're added when a milestone needs them. Only `db` exists so far, rather than empty placeholders for the whole planned layout.

## 2026-11-17: A `db` module owns the schema; one PostgreSQL schema per dataset version
The schema moved from `docs/schema.sql` to the Flyway migration `db/src/main/resources/db/migration/V1__schema.sql`, so there's a single source of truth. The M1 example runner reads it from there. `Migrations.migrate(url, user, password, schema)` applies migrations to one dataset version's schema, and only plain lower-case identifiers are accepted, since the name ends up in SQL. `db` is a module of its own because both `ingest` (loading) and `core`'s tests (golden and differential SQL in Milestone 3) need the schema. `core` will take it as a test dependency only, so its main code still depends on nothing project-specific. Applied migrations are never edited; changes go in V2, V3 and so on.

## 2026-11-17: JUnit 6 instead of JUnit 5
JUnit 6 is the current line (6.1.3), with the same Jupiter API, and JUnit 5 is in maintenance. Testcontainers 2.0.5 is used without its JUnit extension, so containers start in `@BeforeAll`, which keeps the two version lines independent. Rejected: pinning JUnit 5 only because the stack table said so.
