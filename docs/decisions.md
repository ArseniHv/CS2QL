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
