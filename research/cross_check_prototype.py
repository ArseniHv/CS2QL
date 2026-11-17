#!/usr/bin/env python3
"""Cross-check Kaggle map order and winners against the prototype CSV (bo3.gg data, Mar to Sep 2025).

The two sources were collected independently, so agreement is evidence that map order is right,
including in the cases the series-logic check in kaggle_check.py can't detect.

Usage:
  python research/cross_check_prototype.py data/cs2_all_tiers_games.csv data/map_picks_last6m_top50.csv
"""
import csv
import re
import sys
from collections import Counter, defaultdict
from datetime import date, timedelta

from kaggle_check import build_bo3, load, show

ALIASES = {"tnl": "nextlevel", "navi": "natusvincere", "vp": "virtuspro", "nip": "ninjasinpyjamas"}


def norm(name):
    """Reduce 'Team Spirit' and 'Spirit', or 'G2 Esports' and 'G2', to one key."""
    s = re.sub(r"[^a-z0-9]+", "", name.casefold())
    s = re.sub(r"^team", "", s)
    s = re.sub(r"(esports|esport|gaming|team|clan)$", "", s)
    return ALIASES.get(s, s)


def load_prototype(path):
    with open(path, newline="", encoding="utf-8") as f:
        rows = list(csv.DictReader(f))
    by_match = defaultdict(list)
    for r in rows:
        by_match[r["match_id"]].append(r)
    series = []
    for maps in by_match.values():
        maps = sorted(maps, key=lambda r: int(float(r["map_order"])))
        winners = [m["winner"] for m in maps]
        a, b = maps[0]["team_A"], maps[0]["team_B"]
        if len({m["map_order"] for m in maps}) != len(maps) or any(w not in (a, b) for w in winners):
            continue
        early_decider = any(m["picked_by"].strip().lower() == "decider" for m in maps[:2])
        ok = not early_decider and (
            (len(maps) == 2 and winners[0] == winners[1])
            or (len(maps) == 3 and winners[0] != winners[1] and maps[2]["picked_by"].strip().lower() == "decider"))
        if ok:
            series.append({"day": date.fromisoformat(maps[0]["date"]), "teams": frozenset((norm(a), norm(b))),
                           "maps": [m["map"] for m in maps], "winners": [norm(w) for w in winners],
                           "names": (a, b)})
    return series


def kaggle_index(series, inconsistent):
    index = defaultdict(list)
    for flagged, group in ((False, series), (True, inconsistent)):
        for t, ms, rounds, winners in group:
            key = frozenset((norm(t["team1"]), norm(t["team2"])))
            index[key].append({"day": date.fromisoformat(t["datetime"][:10]), "maps": [m["map_name"] for m in ms],
                               "winners": [norm(w) for w in winners], "flagged": flagged, "t": t, "rounds": rounds})
    return index


def find(index, p):
    near = [k for k in index.get(p["teams"], []) if abs(k["day"] - p["day"]) <= timedelta(days=1)]
    same = [k for k in near if sorted(k["maps"]) == sorted(p["maps"])]
    return same[0] if same else near[0] if near else None


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    kaggle_path, proto_path = sys.argv[1], sys.argv[2]
    _, totals, maps = load(kaggle_path)
    series, _, inconsistent = build_bo3(totals, maps)
    proto = load_prototype(proto_path)
    index = kaggle_index(series, inconsistent)

    status, pairs = Counter(), []
    for p in proto:
        k = find(index, p)
        if k is None:
            status["no complete Kaggle series for this pair within a day"] += 1
        elif sorted(k["maps"]) != sorted(p["maps"]):
            status["same teams and day, different maps (likely another series)"] += 1
        else:
            status["joined, flagged by Kaggle order check" if k["flagged"] else "joined, valid in Kaggle"] += 1
            pairs.append((p, k))
    print(f"prototype valid BO3s: {len(proto)}")
    for reason, n in status.most_common():
        print(f"  {reason:<62} {n}")

    legal = [(p, k) for p, k in pairs if not k["flagged"]]
    flagged = [(p, k) for p, k in pairs if k["flagged"]]
    print("\n== Series that pass the Kaggle order check")
    same_order = [x for x in legal if x[0]["maps"] == x[1]["maps"]]
    wrong = [x for x in legal if x[0]["maps"] != x[1]["maps"]]
    show("same map order as prototype", len(same_order), len(legal))
    for size, label in ((2, "2-0 series"), (3, "2-1 series")):
        part = [x for x in legal if len(x[0]["maps"]) == size]
        show(f"  {label}", sum(x[0]["maps"] == x[1]["maps"] for x in part), len(part))
    by_map = 0
    for p, k in legal:
        lookup = dict(zip(k["maps"], k["winners"]))
        by_map += all(lookup[m] == w for m, w in zip(p["maps"], p["winners"]))
    show("same winner on every map", by_map, len(legal))

    print("\n== Effect of order disagreements on the headline number (joined series)")
    def m1_rate(rows, side):
        return sum(Counter(r[side]["winners"]).most_common(1)[0][0] == r[side]["winners"][0] for r in rows)
    show("map 1 winner won series, Kaggle order", m1_rate(legal, 1), len(legal))
    show("map 1 winner won series, prototype order", m1_rate(legal, 0), len(legal))

    print("\n== Series the Kaggle order check flagged")
    show("prototype order differs from Kaggle", sum(p["maps"] != k["maps"] for p, k in flagged), len(flagged))
    for p, k in flagged:
        print(f"  {k['t']['datetime'][:10]} {k['t']['team1']} vs {k['t']['team2']}: Kaggle {k['maps']} | prototype {p['maps']}")

    print("\n== Order disagreements on series that pass the check")
    for p, k in sorted(wrong, key=lambda x: x[1]["day"]):
        print(f"  {k['t']['datetime'][:10]} | {k['t']['tournament']} | {k['t']['team1']} vs {k['t']['team2']}"
              f" | Kaggle {k['maps']} | prototype {p['maps']}")


if __name__ == "__main__":
    main()
