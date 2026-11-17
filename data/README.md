# data/

Everything in this folder except this file is gitignored. Never commit raw data or API keys.

## Expected files

| File | Source | Licence | Used for |
|---|---|---|---|
| `cs2_all_tiers_games.csv` | Kaggle [`ektarr/counter-strike-pro-matches`](https://www.kaggle.com/datasets/ektarr/counter-strike-pro-matches), v9 (updated 2026-10-31) | CC BY-SA 4.0, attribute "Maxim (ektarr)" and cybersport.ru | Series and map results |
| `cs2_tier1_games.csv`, `cs2_tier2_games.csv`, `cs2_tier3_games.csv` | Same Kaggle dataset | Same | Event tier. Together they split the all-tiers file exactly |
| `players.csv`, `teams.csv`, `tournaments.csv` | Same Kaggle dataset | Same | Lookups (`tournaments.csv` has one `tournament` column, not the documented id and name) |
| `liquipedia_cache/` | Created by `research/liquipedia_client.py` from Liquipedia's MediaWiki API | CC BY-SA 3.0, attribute Liquipedia | Cached API responses, so re-runs make no requests |
| `liquipedia_events.csv` | `research/m2/list_events.py` | Derived from Liquipedia, CC BY-SA 3.0 | One row per CS2 event: tier, LAN, status, match pages |
| `liquipedia_team_codes.csv`, `liquipedia_team_expansions.json` | `research/m2/team_codes.py` | Derived from Liquipedia, CC BY-SA 3.0 | Team code to team page and dated name |
| `map_picks_last6m_top50.csv` | [lc-leonardo/cs2-match-prediction](https://github.com/lc-leonardo/cs2-match-prediction) `Dataset/` (repo MIT, data from bo3.gg) | Prototype and tests only | `docs/reference-results.md` |

## Getting the Kaggle files

Download the dataset from the Kaggle page above (a free Kaggle account is needed) and unzip the CSVs into this folder. With the Kaggle CLI and an API token set up:

```powershell
kaggle datasets download ektarr/counter-strike-pro-matches -p data --unzip
```

The dataset updates weekly, so record the version you used. Milestone 0 used v9.

## Getting the prototype CSV

```powershell
curl.exe -L -o data/map_picks_last6m_top50.csv https://raw.githubusercontent.com/lc-leonardo/cs2-match-prediction/main/Dataset/map_picks_last6m_top50.csv
```
