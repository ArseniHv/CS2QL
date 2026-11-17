# Data source options

Checked 2026-11-17. This compares the three main candidates, says what CS2QL looks like if bo3.gg isn't available, and lists every other source looked at. Evidence for the Kaggle and Liquipedia findings is in `research/milestone0_data_check.md`.

## Summary

**Update 2026-11-17:** the author dropped bo3.gg, so the "If bo3.gg says no" plan below is now the plan.

- **Liquipedia should be the main results source whatever bo3.gg says.** It's the only candidate that combines correct map order, a clear licence and free access. A coverage pilot at the start of Milestone 2 has to confirm it covers enough.
- **Team-level picks and bans have exactly one realistic free source: bo3.gg, with permission.** Nothing else found is free, recent and safe to publish from.
- **Without bo3.gg, CS2QL keeps 15 of its 20 example questions.** The 5 it loses are about who picked or banned a map. Those queries would fail with an honest "not in this dataset" error.

## The three main sources

| | Kaggle `ektarr` v9 | Liquipedia MediaWiki API | bo3.gg (with permission) |
|---|---|---|---|
| **Origin** | cybersport.ru, via a reverse-engineered private API | Wiki edited by people | bo3.gg's own data, undocumented API |
| **Access** | Download now | Free, no key, at most 1 request per 2 seconds | Only with written permission. `robots.txt` disallows `/api/` |
| **Licence** | CC BY-SA 4.0 label, but the uploader may not hold the rights | CC BY-SA 3.0, attribute Liquipedia | Unknown until they answer |
| **Coverage** | Oct 2023 to Oct 2026, all tiers. 11,394 matches, but only 5,026 with all maps (4,049 valid BO3s) | All tiers, ongoing. **Not yet measured** | Unknown. The prototype covers top-50 teams for 6 months |
| **Map order** | About 98% right. 1.5% of 2-1s are impossible, about 1.7% silently swapped | Right in 10 of 10 disputed series | Agreed with Liquipedia in 7 of 7 |
| **Map winners** | Right (345/345 vs bo3.gg, 15/15 by hand) | Right in the sample | Right |
| **Round scores** | Yes | Yes, per half and overtime, plus starting sides | Likely (API has match details) |
| **Who picked each map** | No | No | **Yes** |
| **Bans and veto order** | No | No: `mapveto` is on none of the `Match:` pages and on only 4 old league pages in the main namespace | **Yes** |
| **Unplayed decider** | No | Yes (146 of 146 sampled) | Yes |
| **LAN / tier / event dates** | Tier only (1, 2, 3) | Yes, all three | Not checked |
| **Players** | Lineups and per-map stats | Lineups | Yes |
| **Updates** | Weekly by the uploader, in batches whose format changes | Live, edited continuously | Live |
| **Work for CS2QL** | Small: CSV, plus the cleaning rules already written | Medium: wikitext parser, team-code resolution, polite bulk pull | Small to medium: JSON API, joined to series by date, teams and maps |
| **Main risks** | Provenance; map-order errors; half the maps missing; meaning of columns changes between batches | Coverage of lower tiers unknown; wiki layouts vary by event; human typos | No answer or a no; API changes; permission could be withdrawn |

**In short:**
- **Kaggle** is a cross-check now, not a foundation. Its unique asset is player stats, which v1 doesn't use.
- **Liquipedia** is the foundation.
- **bo3.gg** is the only way to get who picked and banned what.

## If bo3.gg says no, or never answers

The plan doesn't change shape, it just loses one layer:

1. **Results:** Liquipedia is primary, and Kaggle is a cross-check with a disagreement report.
2. **Vetoes without teams:** Liquipedia gives played maps, play order, the decider (even when unplayed) and the banned maps by elimination. That last one is still to be built and tested.
3. **Who picked or banned:** the public datasets lack the `picks`, `bans` and `veto_order` capabilities. Queries that need them fail with E501.
4. **Development and tests:** the prototype CSV keeps the 904 BO3s with picks for reference tests (Q03, Q07, Q08, Q09), never for public results.

Examples from `docs/examples.md` that a Liquipedia-only dataset can answer:

| Works (15) | Fails with E501 (5) |
|---|---|
| Q01, Q02, Q04, Q06, Q15, Q16, Q20 (results and order) | Q03, Q07, Q08, Q09 (who picked) |
| Q10, Q11 (stronger team, needs Elo from Milestone 2) | Q18 (bans) |
| Q05, Q12, Q13, Q14 (`control strength`, needs Elo) | |
| Q17 (round scores), Q19 (unplayed deciders, Liquipedia only) | |

The pitch survives: series-aware queries, honest statistics and evidence all still work. "Vetoes as first-class data" shrinks to map-level facts (which maps, in what order, which was the decider, which were banned). Team-level veto analysis, such as "Spirit's first ban", becomes a documented gap rather than a fake.

## Ways to get team-level vetoes without bo3.gg

| Option | Verdict |
|---|---|
| Follow up with bo3.gg once, about two weeks after the first email, through a second channel if they have one | **Do it.** Cheap, and it's the best data |
| Contribute veto data to Liquipedia by hand for top events. Its match template already supports `mapveto`, but editors don't fill it in. The data would then be CC BY-SA and safe to use | Possible later and slow. A good community contribution, but not a plan for v1 |
| Ask HLTV for permission for a non-commercial project | Unlikely to work. Asking is fine; scraping isn't |
| esportsodds Pro, $299 a month, with public display only while subscribed | Rejected on cost |
| HLTV-derived datasets on Kaggle (below) | Research and cross-checks only, never public results |

## Other sources looked at

| Source | What it has | Verdict |
|---|---|---|
| Liquipedia `Match:` pages (namespace 130) | Per-match pages exist, but `mapveto` appears on none of them | No vetoes. Checked 2026-11-17 |
| Kaggle [`griffindesroches/cs2-hltv-professional-match-statistics-dataset`](https://www.kaggle.com/datasets/griffindesroches/cs2-hltv-professional-match-statistics-dataset) | 7,033 matches, May 2024 to Oct 2025, "map veto details", 116 columns. Labelled CC0, sourced from `hltv.org/results`. One-off snapshot (Nov 2025). The same author has a round-by-round dataset (Dec 2025) | **Research only.** It's scraped HLTV data, and a CC0 label from a scraper doesn't grant rights the scraper doesn't hold. Could cross-check bo3.gg vetoes if that permission comes through |
| PandaScore | The free plan has schedules and match-level results. Per-map data needs the Historical plan, from €400 per game per month. Veto data isn't documented | Rejected: costly, and no confirmed vetoes |
| FACEIT Data API | Free with a key. No documented veto fields, and it only covers FACEIT-run competitions | Rejected for vetoes (unverified; low value) |
| Valve `counter-strike_regional_standings` | Official ranking model, plus a 2023 sample of match data (42 MB). The repo has no licence | Not a veto source. Useful as a reference when designing the Elo model in Milestone 2 |
| GRID | Its site lists commercial, custom-priced plans only | Rejected (checked 2026-11-06) |
| Cito API | Has a veto endpoint, but the free tier only covers 30 days and the data isn't rights-cleared | Rejected (2026-11-06) |
| CounterQuant (Hugging Face) | Datasets gone (401) | Unavailable (2026-11-05) |
| csdb.gg, hyprcs/cs2-veto | Veto tools built on PandaScore or public records, with no export | Not sources |
| HLTV | Has everything | Hard rule: no scraping |
