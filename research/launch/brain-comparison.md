# CS2QL compared with HLTV Brain (2026-11-23)

The author asked HLTV Brain (HLTV's AI assistant, open to logged-in users) ten questions, plus one re-asked question, and timed each answer by hand. CS2QL ran the same questions on `lp_5786f7df2c0b` (Liquipedia, all tiers, 2023-09-27 to 2026-11-18). CS2QL times are wall-clock CLI runs on the author's laptop, Java start-up included. The web app's warm median is about 0.7 s (`docs/verification.md`).

Brain works on HLTV's data and CS2QL on Liquipedia's, so sample sizes differ. Where the questions are the same, the rates should agree.

## Results

| # | Question | HLTV Brain | CS2QL | Verdict |
|---|---|---|---|---|
| 1 | Map 1 winner wins the BO3 (CS2) | 79.46% (20,711 of 26,065). No baseline. ~50 s | 80.24% (35,127 of 43,778), CI 79.86% to 80.61%, coin flip 75%, p < 0.0001. 3.0 s | Rates agree. Brain doesn't mention that the format alone gives 75% |
| 2 | Map 1 winner in 2-1s | 48.85% (12,721 of 26,043), 2012 to 2026, because the question didn't say CS2. ~75 s | 49.41% (8,448 of 17,099), CI 48.66% to 50.16%, p = 0.12 against 50%. 2.6 s | Agree. Brain gives no test against 50% |
| 3 | Map 2 winner wins map 3, given strength | 51.27% overall; ranked subset 50.99% against 50.42% expected from rank: "a very small edge". 2012 to 2026. ~160 s | 50.42% (6,800 of 13,487) against 50.52% expected from Elo, p = 0.80: consistent with strength. 3.0 s | Same picture. Brain's "edge" is about 1.6 standard errors (p ≈ 0.1, our estimate), so it isn't evidence |
| 4 | Stronger team wins a BO3, against what ratings predict | Better HLTV rank wins 62.64% (13,145 of 20,986). An Elo built on the spot from 436 series scored worse than a coin flip (log loss 0.6942 against 0.693). ~130 s | Higher Elo wins 64.57% (21,376 of 33,105) against 66.50% expected (W111). The Elo is tuned out of sample (log loss 0.6478 against 0.6931). 3.3 s | Brain didn't produce a usable expected rate |
| 5 | Hot streak (3+ series wins), given strength | 57.94% over 28,401 cases, 2012 to 2026. Controlling for HLTV rank: odds ratio 1.239, p < 1e-10, "Yes". ~150 s | 54.62% (8,009 of 14,664), cluster bootstrap 53.96% to 55.32%, against 55.86% expected from Elo: no sign of a hot hand. 3.8 s | **Conflict**, see 5b and the notes |
| 5b | Same, CS2 only, asked to count clusters properly | Descriptive only: 56.22% with a streak against 50.98% without (ranked teams). "No complete rank-adjusted model or p-value was obtained", so no conclusion. ~170 s | As in 5 | Brain's first answer doesn't hold up on CS2 data. Re-asked, it gives no adjusted answer |
| 6 | After a loss within 3 days, against strength | 50.6% (7,745 of 15,295); ranked subset 50.0%. "Does not establish" against strength. ~150 s | 50.31% (10,384 of 20,642), cluster CI 49.82% to 50.83%, against 49.17% expected. The verdict says "higher than expected (p < 0.0001)", then adds the W111 caveat | Rates agree. Brain doesn't test against strength. Our verdict wording overstates a gap that's within the known bias (see actions) |
| 7 | Vitality against Spirit, all series | 7-3, the same 10 series on the same dates, 18-8 in maps. ~15 s | 7 of 10, the same 10 dates, CI 39.7% to 89.2%: consistent with 50% | **Exact match** |
| 8 | Vitality's win rate per map since 2025 | Dust2 66/79, Inferno 56/72, Mirage 49/71, Nuke 42/61, Anubis 16/30, Overpass 22/27, Train 15/22, Cache 9/13, Ancient 2/3. ~22 s | Identical on all nine maps, each with an interval (Ancient's 2 of 3 runs from 0% to 100%) | **Exact match** |
| 9 | Overtime share overall and by map (CS2) | 11.68% (8,075 of 69,159). "Cache has the highest": 13.52% (176 of 1,302). ~45 s | 11.56% (14,625 of 126,466). Highest: Vertigo 12.76% and Cache 12.73%, with overlapping intervals (Cache 11.2% to 14.4%) | Overall rates agree. Brain names a single "highest" map; the intervals don't support one |
| 10 | Map 1 winner at the five CS2 Majors | 83 of 118 (70.3%; Wilson 61.6% to 77.8%, our calculation). No baseline. ~75 s | 164 of 222 (73.9%), CI 67.7% to 79.2%, coin flip 75%, p = 0.70 | Both consistent with 75%. The counts differ by scope: Liquipedia's Major pages hold every stage (Opening Stage or Stages 1 and 2 included), while Brain counted fewer stages |

## What this shows

- **The data agrees.** The head-to-head (question 7) and Vitality's per-map record (question 8) match HLTV exactly, map by map. Headline rates (questions 1, 2, 6 and 9) agree within about a point across different coverage. That's an independent check of the Liquipedia ingest.
- **Speed:** Brain took 15 to 170 s per answer (about 75 s typical). CS2QL took 2.6 to 3.8 s from the CLI, and about 0.7 s warm in the web app.
- **Baselines:** Brain gave no coin-flip baseline in questions 1, 2 and 10, and no interval anywhere. In question 9 it named a "highest" map that the uncertainty doesn't support.
- **Strength control:** Brain's answers with a strength control were unstable. Question 4's on-the-spot Elo lost to a coin flip. Question 5 claimed a significant hot hand (p < 1e-10) on 2012 to 2026 data. Re-asked on CS2 data with clusters counted properly (5b), it couldn't produce an adjusted answer at all. CS2QL gives the same adjusted answer every time, from a fixed, documented model.
- **The control decides the hot-hand result.** HLTV's rank updates slowly, so a team on a streak is usually better than its rank says, and the streak picks up that lag. CS2QL's Elo updates after every map, from earlier series only, so it already holds that form, and the streak adds nothing. This is worth a section in the findings post.
- **Credit to Brain:** it labels its analyses "Our read, not a record", states its filters and coverage, declines to claim what it can't establish (5b, 6), and gives match lists with links. Questions 7 and 8 were fast and exact.

## Actions for CS2QL

1. **Done:** the Major finding said "main events only", which misdescribes Liquipedia's scope (every stage, qualifiers excluded). Fixed in `docs/findings.md` and `research/launch/posts.md`.
2. **Proposed:** when W111 applies and the gap between observed and expected is smaller than the model's known bias (about 2 points), the verdict should lead with "within the strength model's known bias: no clear sign of a difference", and keep the p-value. Today questions 5 and 6 print "lower/higher than expected; chance alone rarely gives a gap this large" before the caveat. A reader can take that as a finding, and these are exactly the fatigue and hot-hand questions people will ask on launch day. It needs a `docs/decisions.md` entry. Milestone 10 is the real fix.
3. **For the findings post:** the agreement in questions 7 and 8, and the hot-hand contrast (control by rank against control by Elo). Quote Brain's numbers with attribution, and don't frame it as "better than HLTV".
4. **No data fix needed:** every gap is explained by coverage or definitions.
