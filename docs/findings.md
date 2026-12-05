# What three years of CS2 series say about map 1, momentum and hot streaks

*Draft findings post. Every number was measured on dataset `lp_5786f7df2c0b` (Liquipedia, 64,503 series of every tier, 27 September 2023 to 18 November 2026) and can be rerun from its query. "Expected" means the rate pre-series Elo predicts when each map is played independently ([elo.md](elo.md)).*

## 1. Winning map 1 matters more than a coin flip, and more than Elo expects

```
series bo3
measure winner = map[1].winner
```

The map 1 winner wins **80.2%** of BO3s (35,127 of 43,778; 95% interval 79.9% to 80.6%).

The tempting comparison is 50%, but that's the wrong one. If every map were a coin flip, the map 1 winner would still win 75% of the time, because they need only one of the next two maps. So the real gap is about 5 points.

Is that gap just stronger teams winning map 1 more often? Add `control strength`, and pre-series Elo expects 77.1% in the 33,105 series where both teams have a rating. The observed rate is 79.5%. Splitting by the map 1 winner's rating gap shows where the difference comes from:

| Map 1 winner's Elo gap | Won the series | 95% interval | Elo expects |
|---|---:|---|---:|
| below −200 (big underdog) | 250 of 507 = 49.3% | 45.0% to 53.7% | 35.7% |
| −200 to −100 | 1,721 of 2,901 = 59.3% | 57.5% to 61.1% | 52.9% |
| −100 to −50 | 2,614 of 3,798 = 68.8% | 67.3% to 70.3% | 63.5% |
| −50 to 0 | 4,393 of 5,821 = 75.5% | 74.3% to 76.6% | 71.5% |
| 0 to 50 | 5,266 of 6,498 = 81.0% | 80.1% to 82.0% | 78.4% |
| 50 to 100 | 4,808 of 5,668 = 84.8% | 83.9% to 85.7% | 84.3% |
| 100 to 200 | 5,456 of 6,033 = 90.4% | 89.7% to 91.2% | 90.4% |
| 200 and above (big favourite) | 1,797 of 1,879 = 95.6% | 94.6% to 96.5% | 96.3% |

Favourites who win map 1 convert about as often as their rating predicts. **Underdogs who win map 1 convert far more often than their rating predicts**: a big underdog turns a map 1 win into a series win about half the time, when its pre-series rating says about a third.

This is consistent with map 1 telling you something the pre-series rating doesn't, such as form on the day, preparation, or a rating that lags behind a team's real level. It's also consistent with maps in a series not being independent, which the strength model assumes they are. This data can't tell those apart, and it says nothing about cause.

## 2. Once a series goes to a decider, map 1 stops mattering

```
series bo3 where score = 2-1
measure winner = map[1].winner
```

In BO3s that went 2-1, the map 1 winner won **49.4%** (8,448 of 17,099; 48.7% to 50.2%), consistent with a coin flip (p = 0.12). Whatever winning map 1 signals, it's gone by the time both teams have taken a map.

## 3. No sign of momentum into the decider

```
series bo3
pov t = map[2].winner
where score = 2-1
measure map[3].winner = t
control strength
```

The team that wins map 2 to force the decider wins the decider **50.4%** of the time (6,800 of 13,487; 49.6% to 51.3%), against 50.5% expected from strength (p = 0.80). There's no sign of momentum beyond strength.

## 4. Hot streaks: no sign of a hot hand

```
series
pov t = any
where streak(t) >= 3
measure winner = t
control strength
```

Teams that come into a series on a winning streak of three or more win **54.6%** of those series (8,009 of 14,664 rows; cluster bootstrap 54.0% to 55.3%), against 55.9% expected from strength. Hot teams win more because they're good teams, and the streak adds nothing on top. The small shortfall below expected is the strength model's known lean towards favourites (next section), not a cold-hand effect.

## 5. At the Majors, winning map 1 is worth only what the format gives

```
series bo3
where tier = S and (event contains "Major" or event = "PGL/2024/Copenhagen"
                    or event = "Intel Extreme Masters/2026/Cologne")
measure winner = map[1].winner
```

Across the five CS2 Majors in the data (Copenhagen 2024, Shanghai 2024, Austin 2025, Budapest 2025 and Cologne 2026; every stage of each Major, qualifiers excluded), the map 1 winner won **73.9%** of BO3s (164 of 222; 67.7% to 79.2%). That's consistent with the 75% coin-flip baseline (p = 0.70), and below the 80.2% across all tiers. With `score = 2-1` it's 43.7% (45 of 103; 34.5% to 53.3%, p = 0.24).

At the top level, where teams are closer in strength, there's no sign that map 1 decides more than the format already does. The sample is small, though: the interval still allows anything up to about 79%.

## The caveat that applies to all of this

Pre-series Elo treats the maps of a series as independent. That overstates favourites: the higher-rated team wins **64.6%** of BO3s (21,376 of 33,105), against 66.5% expected. CS2QL shows that as warning W111 on every series-result query under `control strength`. Treat a gap of about 2 points from the strength rate as no sign of a difference. The two underdog gaps in section 1 are 6 and 14 points, well beyond that, and neither interval includes the expected rate.

## Reproduce it

Every query above runs on the site, which shows the matches behind each number, the SQL, and a link pinned to this dataset version: https://cs2ql-454165512085.europe-west1.run.app. Data: Liquipedia contributors, CC BY-SA 3.0.
