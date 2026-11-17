#!/usr/bin/env python3
"""Milestone 2 pilot: how much of the Kaggle data can Liquipedia's MediaWiki API cover?

Takes a fixed random sample of valid Kaggle BO3s, stratified by tier and year. For each one it looks up the
event on Liquipedia and searches the event page and its subpages for the same series. A series counts as found
when the date is within a day and every map has the same name and round score. That combination is specific
enough that team codes don't need resolving.

"Found" is a lower bound on coverage: a miss can mean Liquipedia lacks the series, or that this script didn't
find the right page. Misses are listed so they can be checked by hand.

Usage: python research/m2/liquipedia_coverage.py data/cs2_all_tiers_games.csv [--per-stratum 6]
Requests are throttled to one per 2.5 seconds and cached in data/liquipedia_cache/.
"""
import argparse
import math
import random
import re
import sys
from collections import Counter, defaultdict
from datetime import date, datetime, timedelta
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import liquipedia_client as lp  # noqa: E402
from kaggle_check import build_bo3, load, load_tiers  # noqa: E402

SEED = 20261117
MAX_CANDIDATES = 2
MAX_SUBPAGES = 8

RUSSIAN = [  # longest first
    ("Закрытая европейская квалификация", "Europe Closed Qualifier"),
    ("Закрытая квалификация", "Closed Qualifier"),
    ("Закрытые квалификации", "Closed Qualifier"),
    ("Закрытые отборочные", "Closed Qualifier"),
    ("Открытая квалификация", "Open Qualifier"),
    ("Открытые квалификации", "Open Qualifier"),
    ("Открытые отборочные", "Open Qualifier"),
    ("Глобальная квалификация", "Qualifier"),
    ("квалификация", "Qualifier"),
    ("по CS2", ""),
]


# Second pass: pages resolved by hand (2026-11-17) for events the search step got wrong, such as commentator
# pages, Play-In subpages, or stage pages past the subpage limit.
MANUAL_PAGES = {
    "ESL Challenger Jonköping 2024. Closed Qualifier": ["ESL/Challenger/2024/Jönköping/Asia", "ESL/Challenger/2024/Jönköping/Europe"],
    "BLAST.tv Austin Major 2025. Closed Qualifier": ["BLAST/Major/2025/Austin/Asia-Pacific",
                                                     "BLAST/Major/2025/Austin/Oceania and Southeast Asia"],
    "BLAST.tv Austin Major 2025": ["BLAST/Major/2025/Austin/Stage 1", "BLAST/Major/2025/Austin/Stage 2",
                                   "BLAST/Major/2025/Austin/Stage 3"],
    "PGL Masters Bucharest 2026": ["PGL/2026/Masters", "PGL/2026/Bucharest"],
    "CCT Season 2 European Series #4": ["CCT/Season 2/Europe/Series 4", "CCT/Season 2/Europe/Series 4/Play-In"],
    "CCT Season 2 European Series #15": ["CCT/Season 2/Europe/Series 15"],
    "CCT Season 2 European Series #20": ["CCT/Season 2/Europe/Series 20"],
    "CCT Season 3 European Series #12": ["CCT/Season 3/Europe/Series 12", "CCT/Season 3/Europe/Series 12/Play-In"],
    "CCT Season 3 European Series #5": ["CCT/Season 3/Europe/Series 5"],
    "Digital Crusade DraculaN Season 7": ["DraculaN/Season 7"],
}


def match_on_pages(series, titles):
    """Look for the series on exactly these pages. Return the found details, or None."""
    t, ms, rounds, _ = series
    day = date.fromisoformat(t["datetime"][:10])
    kaggle_maps = [(m["map_name"], (a, b)) for m, (a, b) in zip(ms, rounds)]
    target = signature(kaggle_maps)
    for page in titles:
        resolved, text = lp.wikitext(page)
        if not text:
            continue
        for m in parse_matches(text):
            if m["day"] and abs(m["day"] - day) <= timedelta(days=1) and signature(m["maps"]) == target:
                info = infobox(text)
                parts = resolved.split("/")
                while not info["type"] and len(parts) > 1:
                    parts = parts[:-1]
                    _, parent = lp.wikitext("/".join(parts))
                    info = infobox(parent or "")
                return {"page": resolved, "same_order": [n for n, _ in m["maps"]] == [n for n, _ in kaggle_maps],
                        "lan": info["type"], "tier": info["tier"]}
    return None


def search_text(tournament):
    text = tournament
    for ru, en in RUSSIAN:
        text = text.replace(ru, en)
    text = re.sub(r"[А-Яа-яЁё]+", " ", text)
    return re.sub(r"[.:—–\-]+", " ", text).split() and " ".join(re.sub(r"[.:—–\-]+", " ", text).split())


def blocks(text, opener):
    """Yield balanced {{...}} blocks starting with opener."""
    i = 0
    while (i := text.find(opener, i)) >= 0:
        depth, j = 0, i
        while j < len(text) - 1:
            if text[j:j + 2] == "{{":
                depth, j = depth + 1, j + 2
            elif text[j:j + 2] == "}}":
                depth, j = depth - 1, j + 2
                if depth == 0:
                    break
            else:
                j += 1
        yield text[i:j]
        i += len(opener)


def field(block, key):
    m = re.search(r"\|\s*" + key + r"\s*=\s*([^|}\n]*)", block)
    return m.group(1).strip() if m else None


def number(block, key):
    v = field(block, key)
    return int(v) if v and v.isdigit() else None


def map_rounds(block):
    """Rounds for each team on one map: total score fields, else halves plus overtime halves."""
    s1, s2 = number(block, "score1"), number(block, "score2")
    if s1 is not None and s2 is not None:
        return s1, s2
    halves = [number(block, k) for k in ("t1t", "t1ct", "t2t", "t2ct")]
    if None in halves:
        return None
    r1, r2 = halves[0] + halves[1], halves[2] + halves[3]
    for i in range(1, 12):
        ot = [number(block, f"o{i}{k}") for k in ("t1t", "t1ct", "t2t", "t2ct")]
        if all(v is None for v in ot):
            break
        r1 += (ot[0] or 0) + (ot[1] or 0)
        r2 += (ot[2] or 0) + (ot[3] or 0)
    return r1, r2


def parse_date(raw):
    """Liquipedia writes 'January 29, 2025 - 18:55', 'Oct 12, 2026', 'Sept 3, 2025' or '2025-01-29'.
    Returns None for anything else; callers count those rather than crash."""
    raw = (raw or "").strip()
    m = re.match(r"([A-Z][a-z]+)\.? (\d{1,2}),? (\d{4})", raw)
    if m:
        month = m.group(1)[:3]
        try:
            return datetime.strptime(f"{month} {m.group(2)} {m.group(3)}", "%b %d %Y").date()
        except ValueError:
            return None
    m = re.match(r"(\d{4}-\d{2}-\d{2})", raw)
    if m:
        try:
            return date.fromisoformat(m.group(1))
        except ValueError:
            return None
    return None


def parse_matches(text):
    out = []
    for block in blocks(text, "{{Match"):
        if block[7:8].isalnum():  # {{Matchlist, {{MatchSection and similar wrappers, not a match
            continue
        maps = []
        for n in range(1, 8):
            k = block.find(f"|map{n}=")
            if k < 0:
                continue
            mb = next(blocks(block[k:], "{{Map"), "")
            if field(mb, "finished") != "true":
                continue
            name = (field(mb, "map") or "").replace("Dust II", "Dust2")
            maps.append((name, map_rounds(mb)))
        out.append({"day": parse_date(field(block, "date")), "maps": maps,
                    "opponents": [o.strip().lower() for o in re.findall(r"\|opponent[12]=\{\{(?:TeamOpponent\|)?([^}|]+)", block)]})
    return out


def signature(maps):
    """Order-free fingerprint: map names with unordered round scores."""
    return sorted((name, tuple(sorted(r))) for name, r in maps if r)


def infobox(text):
    return {"type": field(text, "type"), "tier": field(text, "liquipediatier")}


def find_series(series):
    """Return (outcome, details) for one Kaggle series."""
    t, ms, rounds, _ = series
    day = date.fromisoformat(t["datetime"][:10])
    kaggle_maps = [(m["map_name"], (a, b)) for m, (a, b) in zip(ms, rounds)]
    target = signature(kaggle_maps)
    query = search_text(t["tournament"])
    if not query:
        return "no search text", {}
    _, hits = lp.search(query, limit=MAX_CANDIDATES)
    if not hits:
        return "no search hit", {"query": query}
    parsed_any, seen = False, []
    for title in hits[:MAX_CANDIDATES]:
        pages = [title]
        sub = lp.api_get(action="query", list="allpages", apprefix=title + "/", apnamespace="0", aplimit="50")
        pages += [p["title"] for p in sub["query"]["allpages"]][:MAX_SUBPAGES]
        for page in pages:
            resolved, text = lp.wikitext(page)
            if not text:
                continue
            seen.append(resolved)
            matches = parse_matches(text)
            parsed_any |= bool(matches)
            for m in matches:
                if m["day"] and abs(m["day"] - day) <= timedelta(days=1) and signature(m["maps"]) == target:
                    root = resolved.split("/")
                    info = infobox(text)
                    if not info["type"] and len(root) > 1:
                        _, root_text = lp.wikitext("/".join(root[:-1]))
                        info = infobox(root_text or "")
                    lq_order = [name for name, _ in m["maps"]]
                    return "found", {"page": resolved, "same_order": lq_order == [n for n, _ in kaggle_maps],
                                     "lan": info["type"], "tier": info["tier"]}
    return ("page found, series not on it" if parsed_any else "pages had no parsable matches"), \
        {"query": query, "pages": seen[:4]}


def wilson(k, n, z=1.96):
    if n == 0:
        return float("nan"), float("nan")
    p = k / n
    d = 1 + z * z / n
    c = p + z * z / (2 * n)
    h = z * math.sqrt(p * (1 - p) / n + z * z / (4 * n * n))
    return (c - h) / d, (c + h) / d


def main():
    sys.stdout.reconfigure(encoding="utf-8", line_buffering=True)
    ap = argparse.ArgumentParser()
    ap.add_argument("csv")
    ap.add_argument("--per-stratum", type=int, default=6)
    args = ap.parse_args()

    _, totals, maps = load(args.csv)
    series, _, _ = build_bo3(totals, maps)
    tiers = load_tiers(args.csv)
    strata = defaultdict(list)
    for s in series:
        year = s[0]["datetime"][:4]
        if year >= "2024":  # 2023 has only Oct to Dec; it joins 2024's stratum
            strata[(tiers[s[0]["match_id"]], year)].append(s)
        else:
            strata[(tiers[s[0]["match_id"]], "2024")].append(s)
    rng = random.Random(SEED)
    sample = []
    for key in sorted(strata):
        pool = sorted(strata[key], key=lambda s: s[0]["match_id"])
        sample += [(key, s) for s in rng.sample(pool, min(args.per_stratum, len(pool)))]
    print(f"sample: {len(sample)} series from {len(strata)} tier-year strata")

    results = defaultdict(Counter)
    found_details, misses = [], []
    auto_found = 0
    for i, (key, s) in enumerate(sample, 1):
        outcome, details = find_series(s)
        t = s[0]
        if outcome == "found":
            auto_found += 1
        elif t["tournament"] in MANUAL_PAGES:
            manual = match_on_pages(s, MANUAL_PAGES[t["tournament"]])
            if manual:
                outcome, details = "found", {**manual, "manual": True}
        results[key][outcome] += 1
        line = f"{i:>3} tier {key[0]} {key[1]} | {t['tournament']} | {t['team1']} vs {t['team2']} | {outcome}"
        if outcome == "found":
            found_details.append((key, details))
            line += f" | {details['page']}{' (page resolved by hand)' if details.get('manual') else ''}" \
                    f" | order {'same' if details['same_order'] else 'DIFFERENT'}"
        else:
            misses.append((key, t, outcome, details))
        print(line)

    print(f"\nFound by the automatic page search: {auto_found}/{len(sample)}; "
          f"after hand-resolved pages: {sum(r['found'] for r in results.values())}/{len(sample)}")
    print("\n== Coverage (found = same date, maps and round scores)")
    print(f"  {'stratum':<16} {'found':>10}   95% CI")
    total_found = total = 0
    for key in sorted(results):
        k, n = results[key]["found"], sum(results[key].values())
        total_found, total = total_found + k, total + n
        lo, hi = wilson(k, n)
        print(f"  tier {key[0]} {key[1]:<9} {k:>4}/{n:<4}  {100*lo:5.1f}-{100*hi:5.1f}%")
    for tier in (1, 2, 3):
        k = sum(results[key]["found"] for key in results if key[0] == tier)
        n = sum(sum(results[key].values()) for key in results if key[0] == tier)
        lo, hi = wilson(k, n)
        print(f"  tier {tier} all years  {k:>4}/{n:<4}  {100*lo:5.1f}-{100*hi:5.1f}%")
    lo, hi = wilson(total_found, total)
    print(f"  all              {total_found:>4}/{total:<4}  {100*lo:5.1f}-{100*hi:5.1f}%")
    print("\n== Misses by reason:", dict(Counter(m[2] for m in misses)))
    same = sum(d["same_order"] for _, d in found_details)
    print(f"== Map order on found series: same as Kaggle in {same}/{len(found_details)}")
    print("== Event type on found series:", dict(Counter(d["lan"] for _, d in found_details)))
    print("== Liquipedia tier on found series, by Kaggle tier:",
          {tier: dict(Counter(d["tier"] for key, d in found_details if key[0] == tier)) for tier in (1, 2, 3)})
    print("\n== Misses to check by hand")
    for key, t, outcome, details in misses:
        print(f"  tier {key[0]} {t['datetime'][:10]} | {t['tournament']} | {t['team1']} vs {t['team2']} | {outcome} | {details}")


if __name__ == "__main__":
    main()
