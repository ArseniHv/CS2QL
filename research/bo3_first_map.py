#!/usr/bin/env python3
"""BO3 first-map analysis. Input CSV columns:
match_id, date, map, map_order, picked_by, team_A, team_B, team_A_rank, team_B_rank, winner
Usage: python3 bo3_first_map.py map_picks_last6m_top50.csv
"""
import csv
import math
import sys
from collections import Counter, defaultdict


def wilson(k, n, z=1.96):
    if n == 0:
        return (float("nan"), float("nan"))
    p = k / n
    d = 1 + z * z / n
    c = p + z * z / (2 * n)
    h = z * math.sqrt(p * (1 - p) / n + z * z / (4 * n * n))
    return ((c - h) / d, (c + h) / d)


def binom_two_sided(k, n):
    """Exact two-sided test of p = 0.5."""
    if n == 0:
        return float("nan")
    tail = sum(math.comb(n, i) for i in range(0, min(k, n - k) + 1)) / 2**n
    return min(1.0, 2 * tail)


def show(label, k, n):
    if n == 0:
        print(f"{label:<62} n=0")
        return
    lo, hi = wilson(k, n)
    print(f"{label:<62} {k:>4}/{n:<4} = {100*k/n:5.1f}%  CI95 [{100*lo:4.1f}, {100*hi:4.1f}]  p(=50%)={binom_two_sided(k,n):.3f}")


def to_rank(value):
    try:
        return int(float(value))
    except (TypeError, ValueError):
        return None


rows = list(csv.DictReader(open(sys.argv[1], newline="", encoding="utf-8")))
by_match = defaultdict(list)
for r in rows:
    by_match[r["match_id"]].append(r)

print(f"rows={len(rows)} matches={len(by_match)} dates={min(r['date'] for r in rows)}..{max(r['date'] for r in rows)}")
print("maps per match:", sorted(Counter(len(v) for v in by_match.values()).items()))

series = []
rejected = Counter()
for mid, maps in by_match.items():
    maps = sorted(maps, key=lambda r: int(float(r["map_order"])))
    a, b = maps[0]["team_A"], maps[0]["team_B"]
    if len({m["map_order"] for m in maps}) != len(maps):
        rejected["duplicate map_order"] += 1
        continue
    if any(m["winner"] not in (a, b) for m in maps):
        rejected["winner not a participant"] += 1
        continue
    if len(maps) not in (2, 3):
        rejected[f"{len(maps)} maps"] += 1
        continue
    wins = Counter(m["winner"] for m in maps)
    top = wins.most_common(1)[0][1]
    if len(maps) == 2 and top != 2:
        rejected["2 maps split 1-1 (partial or BO2)"] += 1
        continue
    if len(maps) == 3 and (top != 2 or maps[0]["winner"] == maps[1]["winner"]):
        rejected["3 maps, not a valid 2-1 BO3 order"] += 1
        continue
    if len(maps) == 3 and maps[2]["picked_by"].strip().lower() != "decider":
        rejected["3rd map not labelled decider"] += 1
        continue
    if any(m["picked_by"].strip().lower() == "decider" for m in maps[:2]):
        rejected["decider before map 3"] += 1
        continue
    series.append(maps)

print("rejected:", dict(rejected))
two_one = [s for s in series if len(s) == 3]
two_zero = [s for s in series if len(s) == 2]
print(f"valid BO3 series={len(series)}  2-0={len(two_zero)}  2-1={len(two_one)}\n")

show("Series that needed a decider", len(two_one), len(series))
k = sum(1 for s in two_one if s[2]["winner"] == s[0]["winner"])
show("QUESTION (a): in 2-1 series, map-1 winner won the series", k, len(two_one))
print(f"{'   -> team that lost map 1 and won maps 2+3':<62} {len(two_one)-k:>4}/{len(two_one):<4} = {100*(len(two_one)-k)/max(1,len(two_one)):5.1f}%")
k = sum(1 for s in series if Counter(m["winner"] for m in s).most_common(1)[0][0] == s[0]["winner"])
show("All BO3: map-1 winner won the series (coin-flip null is 75%)", k, len(series))

print("\nStrength control (lower rank number = stronger team)")
strong_decider = strong_total = 0
strong_won_m1 = strong_won_m1_dec = strong_lost_m1 = strong_lost_m1_dec = 0
for s in two_one:
    ra, rb = to_rank(s[0]["team_A_rank"]), to_rank(s[0]["team_B_rank"])
    if ra is None or rb is None or ra == rb:
        continue
    strong = s[0]["team_A"] if ra < rb else s[0]["team_B"]
    won_dec = s[2]["winner"] == strong
    strong_total += 1
    strong_decider += won_dec
    if s[0]["winner"] == strong:
        strong_won_m1 += 1
        strong_won_m1_dec += won_dec
    else:
        strong_lost_m1 += 1
        strong_lost_m1_dec += won_dec
show("2-1 series: higher-ranked team won the decider", strong_decider, strong_total)
show("   ...when higher-ranked team had WON map 1", strong_won_m1_dec, strong_won_m1)
show("   ...when higher-ranked team had LOST map 1", strong_lost_m1_dec, strong_lost_m1)

print("\nMap picks")
m1_picker = m2_picker = 0
own = opp = own_conv = opp_conv = 0
n_m1 = n_m2 = 0
for s in series:
    p1, p2 = s[0]["picked_by"], s[1]["picked_by"]
    if p1 in (s[0]["team_A"], s[0]["team_B"]):
        n_m1 += 1
        m1_picker += s[0]["winner"] == p1
        if s[0]["winner"] == p1:
            own += 1
            own_conv += Counter(m["winner"] for m in s).most_common(1)[0][0] == p1
        else:
            opp += 1
            opp_conv += Counter(m["winner"] for m in s).most_common(1)[0][0] == s[0]["winner"]
    if p2 in (s[0]["team_A"], s[0]["team_B"]):
        n_m2 += 1
        m2_picker += s[1]["winner"] == p2
show("Picker won map 1", m1_picker, n_m1)
show("Picker won map 2", m2_picker, n_m2)
show("Won map 1 on OWN pick -> won series", own_conv, own)
show("Won map 1 on OPPONENT pick -> won series", opp_conv, opp)
