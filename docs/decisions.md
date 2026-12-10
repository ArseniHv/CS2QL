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

## 2026-11-17: Java ingest design for Liquipedia
- **Shared cache.** The Java client builds cache keys exactly like the Python research client: Python-style URL encoding, then SHA-256 of the sorted query, with the API URL prefixed for other wikis. Both share `data/liquipedia_cache/`, and a test pins Python's keys. Re-runs and `--offline` runs make no requests. Rejected: a separate Java cache, which would refetch everything.
- **Match identity.** A match is its container id (`{{Matchlist|id=...}}` or `{{Bracket|id=...}}`) plus its key (`R1M1`, or `M3` for the third match in a list). Matches outside any container get the page title and position.
- **Format** comes from the number of map slots: 1, 3 or 5. Two-slot matches are rejected as unclear, because a BO2 and a BO3 2-0 without its decider look the same. Every other failure is rejected with a named reason and counted: forfeits, 1v1s, unresolved teams, no date, impossible or undecided series, maps after the series was decided, and duplicates.
- **Time.** Zone abbreviations come from Liquipedia's own `Module:Timezone/Data`, so `CST` means China, as on the wiki. `played_on` is the UTC date when the start time is known. Teams resolve by the date as written, which is what the wiki's templates use.
- **Teams.** `teams.name` is the Liquipedia page title, the identity. Codes, display names and the title become aliases with date ranges.
- **Dataset versions.** The hash is SHA-256 over canonical rows in canonical order, and the schema is named `lp_` plus 12 hex digits of it. Loading the same content again is recognised and skipped. Different content can never overwrite an existing schema. Series ids follow canonical order: date, then start time with unknown times last, then event, then source id.
- **JSON:** Jackson 3.2.4, the newest release at least two weeks old.

## 2026-11-17: Dataset scope: CS2 era, competitive map pool, no default maps
- **Era:** series before CS2's release (27 September 2023) are rejected (755). They were played on CS:GO, and `Category:CS2 Tournaments` includes some earlier events.
- **Map pool:** played maps must be in the CS2-era competitive pool: Ancient, Anubis, Cache, Dust2, Inferno, Mirage, Nuke, Overpass, Train and Vertigo. Series on aim, fun or showmatch maps are rejected (15). Map names are canonicalised, so `Dust 2` and `Dust II` both become `Dust2`.
- **Fake maps:** a played map named `Default` is a map advantage or default win, not a real map, so the series is rejected (184). Counting it would have corrupted every `map[1]` statistic for those series.

Rejected:
- Keeping CS:GO-era series under a flag, which can't be done in v1's language anyway.
- Stripping default maps and treating them as advantages, which would need format rules the language doesn't have.

## 2026-11-17: Never iterate Set.of or Map.of where order reaches output
`Set.of` and `Map.of` iteration order changes between JVM runs. `MatchParser` walked container types from a `Set.of`, so match order on a page, and with it which copy of a duplicate was kept, could vary between runs. A test caught it. Fixed collections are now `List.of` or sorted maps, and output order is document order. The dataset hash is verified by running twice.

## 2026-11-17: Strength is one hidden Elo rating per team, tuned on early data and tested on later data
The author's choices:
- Strength stays hidden. It's a statistical control for `control strength`, `stronger`/`weaker` and `elo(t)`, never a ranking.
- One overall rating per team. Per-map ratings would mostly measure who picked the map.

Design:
- **Per map:** ratings predict map wins, matching the baseline model. Updates are applied after each series, from strictly earlier series only.
- **Start:** by the tier of a team's first event. New teams get double K for 20 maps. Ratings built on fewer than 10 maps count as missing.

Settings (K 16, new-team factor 2, tier spread 150) are the best of 144 by log loss on 2024-03 to 2025-08. On 2025-09 onward the log loss is 0.6478, against 0.6931 for a coin flip, and maps are calibrated within about 1 point from 10% to 90%.

Rejected:
- Glicko: its uncertainty tracking isn't needed while a provisional rule exists, and it's harder to explain.
- Per-map ratings, as above.
- Tuning on the test window.

Known gap: BO3 series chances from p²(3 − 2p) overstate the favourite by about 2 points (66.5% expected, 64.5% observed), because maps aren't independent. Milestone 5 must correct or flag this. Details: `docs/elo.md`.

## 2026-11-17: The reference check runs on the Java-loaded prototype, locally only
The prototype CSV goes through the same Java loader as Liquipedia (`PrototypeIngest`, the reference rules, picks into `maps` and `veto_steps`, rank as strength). `ReferenceResultsTest` runs the hand-written SQL straight from `docs/examples.md`, so the docs and the check can't drift apart. The CSV is bo3.gg data and can't be committed, so the test skips itself where the file is missing, which includes CI. Rejected:
- Committing the CSV or an extract: that would redistribute data we have no right to share.
- Keeping the check only in the Python runner: the point is that the product's own ingest reproduces the numbers.

## 2026-11-17: Two parsing rules found by the Kaggle cross-check
- **`finished` values:** a map is played when `finished` is `true`, `t`, `yes`, `y` or `1` (as Liquipedia reads it), or a near-typo of `true` that starts with `t` (`ture` 52 times, `trrue`, `teue`). Before this, 84 maps were read as unplayed and their series wrongly rejected.
- **Forfeited or overturned maps:** a played map scored `W`/`FF`/`L`/`DQ` is forfeited or overturned. 124 such maps still have round halves, which show the server result, not the awarded one, as in Heroic vs NIP at ESL Pro League S20. The series is rejected with its own reason. Before this, 50 accepted series had a forfeited or overturned map and possibly a wrong map winner.

Rejected: handling overturned maps as a map win for the awarded team, which is right in principle but needs format rules v1 doesn't have.

## 2026-11-17: Kaggle stays a cross-check; Milestone 2 closes with two items moved
The cross-check joins 98.2% of Kaggle's complete series to Liquipedia without team names. Map winners agree in 99.94% of joined series. Map order disagrees in 2.6%, and every provably wrong order (25) is Kaggle's. So Kaggle won't be merged into the dataset: it would add only 0.5% of series, from a source with known order errors and unclear provenance.

Two items move:
- Incremental updates go to Milestone 7, where a deployed site needs them.
- Banned maps by elimination go to Milestone 4, since they need map-pool history.

## 2026-11-17: Original example (b) moves from Milestone 3 to Milestone 4
Milestone 3's done-criterion asked for original (b), which is Q03, `pov t = map[1].picker`. Roles are Milestone 4's subject, so Milestone 3 would have had to build half of them. Milestone 3 now ends on Q01 (198/394) and Q02 (708/904) from the CLI, with differential tests for the seven examples that need no roles, patterns, history or strength: Q01, Q02, Q06, Q16, Q17, Q19 and Q20. The E501 capability check moves into Milestone 3, since semantic analysis is where it lives and Q17 and Q19 need it on the prototype. "Did you mean" suggestions were listed as optional, but E102 already requires them.

## 2026-11-17: Monthly refresh builds a new version from a revision snapshot
New data comes from a monthly `refresh` command (Milestone 7, can be pulled forward):
- a live listing with `lastrevid`
- fetches of only new and changed revisions, by revision id
- a full offline rebuild, a change report, and an explicit `promote`

Old pages must be re-read: 84% of match pages from events that ended at least four months earlier were edited more than 30 days later. Most edits are maintenance, but there are also moves, renames and fixes.

Rejected:
- **A date-window pull:** the API lists by category, not date, and it would miss edits to old pages.
- **Editing a loaded version in place:** it breaks permalinks and determinism.
- **Automatic promotion:** a site-wide template change can break the parser, so a person reads the report first.

## 2026-11-17: Compiler structure for Milestone 3
- **Grammar:** separate lexer and parser grammars, with grammar files at the source root and the Java package set by the Gradle task. Package folders broke ANTLR's lookup of the lexer's tokens file. Keywords such as `maps`, `series` and `winner` are tokens, but the parser's `ident` rule accepts them as names, so `maps(t)`, `series.winner` and `format = bo3` work.
- **`group by`:** the parser accepts any number of keys, so that more than two gives E404 at the third key instead of a bare syntax error.
- **Catalog:** `core` sees a dataset only through a `Catalog` interface. The CLI fills a `SimpleCatalog` from the database.
- **Runner location:** the JDBC runner, Result JSON and text output live in `cli` for now. They move to a shared module when the API needs them (Milestone 7).
- Rejected: straight AST-to-SQL. The plan stage is where column pruning and join elimination happen, and where Milestones 4 and 5 add roles and statistics.

## 2026-11-17: Name resolution details the spec leaves open
- **Expected type:** a bare name or string takes its type from the other side of a comparison or `in`. With no context, a name is a team and a string is text.
- **Unknown names:** a short lower-case name (one or two characters) that isn't a team is E104 (not bound). Longer names are E102, with up to three suggestions by edit distance.
- **Ambiguous aliases:** an alias shared by several teams is E102 listing the candidates, never a guess. A canonical name beats an alias.
- **Data values:**
  - Maps resolve against the maps in the dataset.
  - An unknown tier label is E201 with the dataset's tiers, since the spec has no code for it.
- **No cascades:** an expression that already has an error produces no further errors. A name compared with it isn't resolved.
- **Picker checks:** when a dataset lacks picks, `picker` gives E501 only, without E304 or E306 as well.

## 2026-11-17: Missing data in SQL: three-valued `where`, strict measures
- **`where`:** if the result is unknown because a value is missing (SQL's NULL), the row is excluded and counted under that value's reason. If the clause is false anyway, as in `lan and year = 2020` for a 2025 series, the row is simply filtered.
- **Measure:** a row with any missing measure value is excluded, even when SQL could decide the expression without it. Counting only rows where `overtime or lan` happens to be decidable would bias the rate.
- **Group key:** a missing key forms its own group.

## 2026-11-17: E901 is a temporary "not supported yet" error
Milestone 3 checks the whole language but plans only part of it. Roles, team functions, patterns, `veto[k]` and `control strength` stop at planning with E901, which names the milestone that adds them. E901 isn't part of the v1 spec, and it goes away when Milestone 5 is done.

## 2026-11-17: Result JSON in Milestone 3
`ci` and `baseline` are `null` until Milestone 5. Warnings carry a `hint`, like errors do; adding a field keeps the contract at version 1. Numbers are rounded half-even to 4 places and written without an exponent.

## 2026-11-17: Roles, team functions and history in SQL (Milestone 4)
- **Roles:** `pov t = role` is a lateral join, `pov(t)`, with two rows for `any` and one otherwise. Every team function then reads `pov.t`. Rejected: a separate `roles` CTE, since team functions computed in `base` would need a second pass.
- **Undefined roles:** a row whose role is missing in the data (unknown picker, tied or missing ratings) is excluded and counted first. As everywhere else, only rows the known part of `where` keeps are counted (Q10's hand-written SQL).
- **Q11's hand-written SQL was wrong:** it counted tied-rating rows in a `NULL` group instead of excluding them, unlike Q10. It now excludes them. The prototype numbers (123/215, 104/179) don't change, since no prototype ranks tie.
- **A team that isn't in the series:** its functions (`opponent`, `score`, `maps`, `picks`) are missing, with the reason "team not in series", never guessed from the other slot.
- **Patterns:** `string_agg` plus PostgreSQL regex, the planned default. The pattern grammar makes binding safe.
- **History:** one `history` CTE over `team_series` in every format, joined once per team expression. `streak(t)` uses gaps-and-islands. History is any previous series (the planned default), not same event or same opponent.
- **Sets:** `picks(t)` and `bans(t)` are arrays, so `in` is `= ANY` and `=` is containment both ways.
- **Banned maps by elimination are not done:** they need a dated map-pool table, which no source gives. Left for later.

## 2026-11-19: Statistics (Milestone 5)
- **Own implementations in a `stats` module**, the planned default: Wilson, the cluster bootstrap, exact tests and Benjamini-Hochberg are each a few lines and tested against known values. Rejected: Apache Commons Math, which would hide the formulas the project wants to show.
- **A second, per-row query.** The SQL users see stays the counts query, unchanged (no golden file moved). For a rate or an average the compiler also emits a per-row query with the same CTEs plus model columns (`model_*`) and baseline inputs (`bx1`, ...). It's in `evidence.rows.sql`. The runner checks that it returns exactly `n` rows.
- **Baselines are computed in Java, not SQL.** `core/model/ScenarioModel` enumerates the format's map-result sequences per row and evaluates the outcome-dependent parts of `measure`, `where` and the keys; fixed parts come from the per-row query. It also re-evaluates every row's measure on its real results, and a disagreement with the SQL withdraws the baseline. Rejected: a scenario cross join in SQL, which would make "Show SQL" unreadable.
- **What's held fixed per row:** everything that doesn't read map results, plus outcome-dependent group keys and a `pov` role taken from results (Q12's baseline is that map 2 winner's chance, matching the hand-written `expected`). Rounds are treated as fixed: the model has no rounds. Queries the model can't evaluate (a history function of a role from results, a fixed set or score compared with results) get no baseline, with the reason in the verdict.
- **p-values:** exact two-sided (sum of outcomes no more likely, as R's `binom.test`) for independent rows: binomial when the row probabilities are equal, Poisson-binomial up to 20,000 rows, normal with continuity correction above. For clustered rows, a cluster-robust score test, deterministic with no resampling.
- **Bootstrap:** 2,000 percentile resamples over series, with `SplittableRandom`, whose algorithm is fixed by its specification. The seed is the first 64 bits of SHA-256(`hash:version`), group i adds `:i`, and the JSON writes it as 16 hex digits, since JavaScript can't hold a 64-bit integer exactly.
- **Strength control:** the strength-expected rate plus strata by the measured team's Elo gap (cut at ±50, ±100, ±200), the planned default. Rejected: logistic regression, harder to explain.
- **The independent-maps gap for series results is warned about, not corrected** (W111, new). Correcting it would mean fitting a constant on the same data. The verdict also names it. Map-level measures don't have the bias.
- **`control strength` excludes rows with a missing rating ("no rating"), not tied ones.** Tied Elo just gives p = 1/2, which is well defined. This narrows the frozen spec's "missing or tied" for `control strength` only; `stronger` and `weaker` still exclude ties.
- **Small-sample threshold:** warn below 30 (the planned default); the verdict is still given.
- **Verdict wording:** "consistent with the coin-flip baseline of 75.0%" at p ≥ 0.05, otherwise "higher (or lower) than ...; chance alone rarely gives a gap this large (p = ...)". Never causal.
- **E901 is gone.** Shapes semantic analysis rules out now throw an internal error in the planner instead.

## 2026-11-19: Verification (Milestone 6)
- **Negative integer literals (a v1 language change).** `streak(t)` is negative for losing runs, but the grammar had no sign, so `streak(t) <= -2` was a syntax error. A property test found it. Integer literals now take an optional `-`; nothing that parsed before changes meaning. Rejected: a `losing_streak(t)` function, a second name for one idea.
- **Property tests with jqwik and an independent evaluator**, the planned default. jqwik generates datasets and queries; a Java evaluator written from `docs/language.md` (not from the compiler) gives the expected rows, groups, exclusions and coin-flip baselines. Rejected: hand-made edge-case databases only; the differential tests already cover the 20 examples.
- **Fixed property seeds in CI**, so a red build is reproducible. Other seeds are run by hand when the language changes (`docs/verification.md`).
- **`team_series` is materialised** (V2): a view rebuilt in every history query cost 0.8 to 1 s each time. The view stays as `team_series_live`; the loader refreshes the materialised view, and `ingest migrate` upgrades loaded versions. One index, `(team_id, team_seq)`, which the history window reads in order; `(series_id, team_id)` was tried and no plan used it.
- **JIT off per query** (`SET LOCAL jit = off`): it spent about 140 ms compiling in the largest plans and never paid back on 64k series.
- **The bootstrap stays exact.** Profiling showed the cluster bootstrap is most of a query's time. The draw now computes the remainder with a precomputed inverse instead of a division, and the totals and groups run in parallel, each with its own seed. Every draw is identical to before (a property test compares it with the JDK's), so results didn't move. Rejected for now: multinomial resampling of identical clusters, which would be much faster but changes every bootstrap interval.
- **Benchmarks are timed runs, not JMH.** Compile time is about 0.1 ms (p95 0.2 ms), three orders of magnitude below query time, so a JMH harness wouldn't change a decision. `./gradlew :cli:bench` warms up, then reports p50 and p95.
- **W106 is documented but not implemented**, since no v1 dataset has a capability that covers only part of its range. The coverage test lists it as the one exception.

## 2026-11-19: API, web app and refresh (Milestone 7)
- **`engine` module.** The runner, statistics, Result JSON and text report moved from `cli` to `engine`, as the Milestone 3 entry planned, so the CLI and the API share one code path and one JSON writer. Rejected: the API calling the CLI, or a copy of the runner in `api`.
- **Permalinks store the query and the version, not the answer.** Determinism makes a rerun give the same JSON. Storing answers would keep old numbers after a bug fix, and the link would no longer show what the code computes. The cost is a rerun on a cache miss (0.7 s p50). Results are cached by text and version in memory, 256 at a time.
- **A separate database role for the API**, `cs2ql_api`: SELECT on datasets, SELECT and INSERT on `cs2ql_app.permalinks`, with a role-level 20 s timeout and 20 connections. On top of that, each query runs in a read-only transaction with a 10 s timeout. Rejected: the owner role with read-only transactions alone, since one code bug could then write or drop data.
- **Rate limiting in memory, per client address**, with token buckets: 30 queries a minute (bursts of 10) and 120 compile-only checks a minute. One instance serves everything, so no Redis is needed. Rejected: Bucket4j, a dependency for about 60 lines.
- **Compile errors are HTTP 422 with a Result JSON body.** It's the same body the CLI prints, and the web app shows its errors. Refusals (limits, unknown links) use a small `{"error": {...}}` shape.
- **Evidence through the per-row query.** The match list reads the rows the statistics were computed from (`evidence.rows.sql`), so it can't disagree with the number. `count` has no per-row query, so it has no match list. Rejected for now: a separate row query for counts.
- **Inline errors from the compiler, not a JavaScript grammar.** The editor sends the text to `POST /api/check` half a second after typing stops. There's one grammar, in `core`. The editor's highlighting is only a keyword list.
- **Web stack:** React 19.3, Vite 7.3, TypeScript 5.9, Vitest 3.2 and CodeMirror 6, each pinned exactly and released at least two weeks earlier. Rejected: the newer majors Vite 8, TypeScript 7 and Vitest 5, which are less proven for no gain here. The production jar serves the built app (`-PwebDist`), so there's one origin and no CORS.
- **Hosting: one VPS with Docker Compose** (the deploy guide, kept outside the repository), with Caddy for HTTPS. Not deployed yet; it needs the author's account and domain. The managed-platform option was rejected on cost.
- **Refresh snapshot.** Pages are stored by revision id (`data/liquipedia_revisions/<wiki>/<revid>.json`). Each version gets a manifest of pages, revisions, events with categories, and the move log (`data/liquipedia_snapshots/<version>.json`), so it rebuilds offline. The legacy `liquipedia` command and its per-batch cache stay for the Milestone 2 versions. Only pages owned by a finished CS2 event go into a snapshot: the hidden match category holds 19,619 pages, mostly CS:GO-era.
- **Page moves map titles, oldest first. A move back cancels the earlier move.** They're applied to team titles from cached expansions and to the page part of loose match ids in the change report.
- **Default version = the most recent `promoted_at`** (migration V3), falling back to the newest Liquipedia version. Rolling back is promoting the old version again, so every promotion is recorded. Rejected: a boolean flag, which needs clearing in other schemas and loses the history.
- **The refresh stops above 1% changed or removed series** and exits with code 3, unless `--accept-changes` is given. Added series don't count toward the 1%.

## 2026-11-19: First full refresh
- **Team renames need the wiki's redirects, not only the move log.** The first live refresh stopped at 5.54% changed series. Almost all of them came from 29 team titles that the move log renamed. Liquipedia redirected 24 of those titles (FURIA Esports to FURIA, Heroic to HEROIC, Complexity Gaming to Complexity). Two were live team pages again after editors had moved the old page aside, such as Metizport, moved to "HrZJoVo" in February 2024. Three no longer existed, because their pages had moved into archive titles. Now the move log only finds candidates. A team title is renamed only when one `redirects=1` request shows the wiki redirects it today. The answers go into the snapshot (`teamRedirects`), so a rebuild stays offline. A snapshot without them won't rebuild offline. Rejected: the move log alone, which wrongly merged or renamed five teams, and checking every team title (about 160 requests a month).
- **Renames don't count toward the stop.** The change report compares each old series twice: as stored, and with the team and event renames applied. A series that matches only after renaming is listed as "renamed only", with a count per rename, and stays out of the 1% share. Renaming is what the refresh is for; the stop is meant to catch parser breakage.

## 2026-11-19: Milestone 8
- **Strength strata hold the measured team fixed.** In `series bo3 measure winner = map[1].winner control strength`, rows are split by the map 1 winner's Elo gap, but each stratum's expected rate averaged over both possible map 1 winners. The expected rates came out U-shaped: an underdog by over 200 that had won map 1 was expected to convert 84.2%, when its chance is 1 − (1 − p)², or 35.7%. Now `ScenarioModel.conditionalOnMeasuredTeam` also holds the measured team at its real value, as `conditional` already does for a `pov` role from results. The overall strength baseline is unchanged, since it's the right null for the whole rate. Strata for a fixed measured team (`pov t = any`, `stronger`, a named team) don't change. Rejected: dropping strata for these measures, which hides a real pattern.
- **`pg_restore --no-acl` in the deploy.** A dataset dump carries grants to `cs2ql_api`, and that role doesn't exist on a new server until `ingest migrate` runs, so a plain restore printed 12 errors and exited with 1. `migrate` grants every version anyway.
- **Host: Oracle Cloud Always Free (author, 2026-11-22).** One Arm instance, `VM.Standard.A1.Flex` with 2 OCPUs and 12 GB, the whole Always Free allowance, running `compose.prod.yaml` unchanged, with the account upgraded to Pay As You Go and a €1 budget alert. The name is a free `is-a.dev` subdomain, with sslip.io for testing. Rejected:
  - Render: the free database expires and the service sleeps, which breaks permalinks.
  - Koyeb: needs a card, and its free database gets 5 compute-hours a month.
  - Fly.io: no free tier.
  - Google's e2-micro: 1 GB of RAM.
  - AWS: the free plan ends after 6 months.
  - Student-pack credits: they run out.

  The Hetzner CX23 (about €6 a month, x86, rehearsed) is the fallback if Oracle's capacity, idle reclamation or account checks get in the way. Moving is the same dump, restore, migrate and promote.
- **Usage counts without personal data.** Counts per day of queries and permalink views, by dataset version and query hash, plus distinct visitors per day as an HMAC of address and user agent under a key that changes daily and is never stored (`docs/api.md`, "Usage counts"). The CV numbers need users and queries, and the project's line is no tracking. Rejected: an analytics service (a third party sees every visitor, and the site would need a cookie banner); storing IP addresses or long-lived hashes (personal data under the GDPR for no gain); counting nothing (no real numbers for the CV). The visitor count is an upper bound, since a restart picks a new key.
- **Link previews get the site's address at build time.** Open Graph images need absolute URLs, so `index.html` says `__PUBLIC_URL__`, and the Vite build fills it in from `CS2QL_PUBLIC_URL`, which `compose.prod.yaml` sets from `CS2QL_DOMAIN`. A domain change needs `up -d --build`. Rejected: rewriting the HTML in Spring at request time, which adds request-time code for a value that changes once.
- **Verdicts within the W111 bias.** Under `control strength`, a series result's expected rate is itself off by about 2 points (W111: 64.5% observed against 66.5% expected for the higher-rated team). On 64k series, gaps smaller than that still reach p < 0.0001, so the verdict printed "lower than expected; chance alone rarely gives a gap this large" before the caveat. A reader takes that as a finding: the hot-streak (1.2 points) and fatigue (1.1 points) queries, compared against HLTV Brain (`research/launch/brain-comparison.md`). Now a gap under 2 points reads "no clear sign of a difference ... within that rate's known error", and keeps the p-value with a note that it assumes an exact strength rate. Larger gaps keep the old wording plus the caveat. The band is symmetric, though the measured error leans towards favourites: a simplification until Milestone 10 models the dependence between maps. Rejected: dropping the p-value, which hides information; widening the interval, which mixes model error into sampling error with no principled size.
- **Fallback host: Cloud Run + Neon (author, 2026-12-02).** Oracle's Milan region had no Arm capacity on two tries. Cloud Run runs the same API image, scales to zero and gives a stable HTTPS address; Neon's Free plan runs PostgreSQL with no card. The price is a card on Google, cold starts, a smaller database and 1 GB of storage (the deploy guide, kept outside the repository). Rejected:
  - Vercel: its function runtimes have no Java, and its Container runtime is in beta.
  - Render's free tier: 0.1 CPU, and a database deleted after 30 days.
  - Hetzner: stays the paid fallback, with no code changes.
- **The API sets its own security headers.** `SecurityHeadersFilter` sends the same CSP, frame, `nosniff` and referrer headers as Caddy, and HSTS on HTTPS requests, so a platform without Caddy serves them too. Caddy's values replace them where it runs, and they're identical. Rejected: per-platform header configuration, which can drift from the Caddyfile.
- **A class-data archive in the API image.** A training start during the image build (`spring.context.exit=onRefresh`, no database needed) records the loaded classes, and the image starts with `-XX:SharedArchiveFile`. Measured locally at 2 CPUs, the process started in 2.3 to 2.6 s instead of 4.1 to 4.4 s (three runs each), and at 1 CPU in 4.6 s instead of 9.2 s. It matters for scale-to-zero hosting. Rejected for now: a GraalVM native image, which would start faster but needs reflection configuration for Jackson, JDBC and Spring.
- **API role setup without superuser rights.** `ApiAccess.ensureRole` ran `ALTER ROLE ... NOSUPERUSER` unconditionally. Since PostgreSQL 16 only a superuser may touch that attribute, and a managed database's owner (Neon's `neondb_owner`) isn't one, so `migrate` failed. Found by a local stand-in with a non-superuser owner. Now only powers that are actually set are removed, and a role that is a superuser gives a clear error. Tested in `ApiAccessTest`.
- **Load test in Java, not k6.** `LoadTest` (`./gradlew :cli:loadtest`) uses the JDK's HTTP client and virtual threads, with fixed seeds and the site's own examples. It needs no download, and it lives next to `Bench`. Rejected: k6, a separate tool to install, and its scripts would duplicate the query mix.
- **Deployed on Cloud Run + Neon (2026-12-05).** Oracle's Milan region had no Arm capacity on three tries, so CS2QL runs on the fallback: Cloud Run in `europe-west1` (2 CPUs, 1 GiB, 0 to 1 instances, request-based billing) and Neon Free in Frankfurt, at https://cs2ql-454165512085.europe-west1.run.app. Billing guards: an alerts-only budget of zł 5 on all services, and a spend cap of zł 40 on Cloud Run, which pauses the service if it's reached. The `run.app` address is stable while the service exists. A custom domain can be mapped later; links posted with the `run.app` address keep working as long as the service exists.
- **Bodies are measured before they're read.** `RequestSizeFilter` refuses bodies over 64 KB (413) and bodies without a length (411) before the controller reads anything. The controller reads a body whole into a string, and Cloud Run accepts up to 32 MB, so a few large requests at once could have run the 1 GB container out of memory. Caddy already capped bodies on the Compose path. Found by the security review (`docs/verification.md`, "Security checks").
- **A failed permalink save doesn't fail the query.** Every successful query stores its permalink, so a full or read-only database (Neon's 1 GB, or many unique queries from many addresses) would have turned every query into a 500. Now the answer stands, the failure is logged, and only that share link is missing.
- **Vitest 4.1.12, not 3.2 (supersedes the web stack entry's test runner).** `npm audit` flagged critical advisories in Vitest 3.2's worker pool (`tinypool`) and its mocker. They affect only the test runner, never visitors, but a public repository would show them as critical. Vitest 4.1.12 fixes both, supports Vite 7 and is older than two weeks. The author had chosen Vitest 5, but npm 11.5.1 crashes resolving the peer dependencies of both Vitest 4 and 5 (`edgesOut`, in npm's peer resolver), so 4.1.12 was installed once with `--legacy-peer-deps`. A plain `npm ci` works on the resulting lockfile, so CI and Docker need no flag. Retry Vitest 5 with a newer npm.
- **Author-only documents stay out of the repository (author, 2026-12-05).** `PLAN.md` (the milestone plan, written to the author), the step-by-step deploy guide and the forum post drafts are kept locally and excluded from git. The README says how the site runs, and `compose.prod.yaml` and `deploy/` stay for anyone self-hosting. Rejected: keeping them public, since they're instructions for one person.
- **A question builder before English input (author, 2026-12-07).** After using the site, the author found writing a first query too hard for a visitor who knows HLTV but not the language. The site now has 12 fill-in-the-blank questions (team search ranked by series played, map, format, tier, number and date pickers) that show the query they become before running it, plus a short guide to the building blocks with runnable examples. Every template's default query is checked to compile and run on the live dataset. Chosen over pulling Milestone 11 (English input) forward: that needs an LLM provider, per-question costs, a spending cap, a privacy notice and an accuracy test set, which is weeks of work and a cost risk during a launch spike. English input stays Milestone 11 and can sit on top of the same compiler. Rejected: a full visual query builder, which hides the language that is the project's point; the builder always shows the query.

- **The guide gets ways to combine pieces, a word list and a "not yet" list, not more templates.** 60 questions an HLTV reader might ask were run on `lp_5786f7df2c0b`: 8 are templates as they stand and 15 need an edit the guide already shows. 27 more compile and run, but use something the builder and guide never mentioned (`score(t)`, `opponent(t)`, `elo(t)`, `prev(t).score`, a negative `streak(t)`, `margin`, `rounds(t)`, `decider_map`, `between`, `group by t`, `lan` or two keys). The last 10 can't be asked, and only the two about picks and bans said why (E501); the rest gave syntax errors or read a word as a team (`stage`, `player`). So the guide now shows four combined questions, the words grouped by series, map and team, and what v1 can't answer, with the alternative where one exists. Rejected: more templates, since each adds a button and still covers one idea.
- **Errors say when something isn't in the language.** In the 60-question check, 8 of the 10 out-of-scope questions got a bare syntax error ("unexpected `order`") or were read as a team ("Unknown team `stage`", and `player` even suggested the team Players). `core/OutOfScope` maps the words and tokens visitors try (arithmetic, a second measure, ordering, players, rounds, stages, rankings, odds, last meetings, "win rate") to a one-line hint with the alternative where one exists. The parser and the analyzer both use it. A bare unknown word in that list is E101 (unknown field), since it's never meant as a team; quoted names stay E102. Rejected: new error codes for each case, which the frozen spec would need to list; hints carry the explanation without changing what an error is.
- **The result card leads with plain words; the statistics move to a details line (author, 2026-12-08).** Visitors who know HLTV but not statistics met "Coin-flip baseline", "95% interval (Wilson)" and "p-value" with no explanation, and the facts line rounded p to 3 places while the verdict used 4, so `< 0.001` and `p < 0.0001` sat side by side. The comparison is now "If maps were coin flips" or "What ratings expect", and the bar labels it. The interval is "Likely range". The verdict gets a bold headline ("Clearly higher than chance would give", "No clear difference from what ratings expect"), read from the engine's sentence, which stays underneath. The method, the p-value (4 places, as in the verdict) and row independence sit in one muted line that links to "How to read a result". Rows are called series, maps or team results. Group tables say "higher", "lower" or "no clear difference", with the adjusted p-value on hover. Display only: the Result JSON, the engine's verdicts and every number are unchanged. Rejected: hiding the statistics behind a toggle. The baseline is the number that turns "80%" into "5 points above chance", so it stays in view.
- **A named team's record isn't judged against a coin flip on the card (2026-12-08).** A walk-through as a forum visitor found that "MOUZ in 2026" led with "Clearly higher than chance would give", which is true for any good team and makes the tool look naive. When the pov is one named team and there's no strength baseline, the card names the record and offers "Compare with what ratings expect", which reruns the query with `control strength`. The engine's verdict and the JSON are unchanged. The builder now opens with the questions other stats sites can't answer (a team against its ratings, against higher-rated opponents, after losing map 1), with plain records and head-to-heads after them. Rejected: making `control strength` the default in the language, which would change frozen v1 semantics and every permalink.
