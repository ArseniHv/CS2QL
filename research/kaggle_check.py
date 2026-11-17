#!/usr/bin/env python3
"""Milestone 0 data check for Kaggle ektarr/counter-strike-pro-matches (v9, cybersport.ru data).

Profiles cs2_all_tiers_games.csv, validates BO3 series, runs the first-map analysis
that the source supports, and optionally writes a hand-check sample.

Usage:
  python research/kaggle_check.py data/cs2_all_tiers_games.csv
  python research/kaggle_check.py data/cs2_all_tiers_games.csv --sample research/hand_check.md

Stdlib only. Findings are written up in research/milestone0_data_check.md.
"""
import argparse
import csv
import math
import pathlib
import random
import sys
from collections import Counter, defaultdict

BATCH_SPLIT = "2026-03-01"  # number formatting and team1_win semantics change around here


def wilson(k, n, z=1.96):
    if n == 0:
        return (float("nan"), float("nan"))
    p = k / n
    d = 1 + z * z / n
    c = p + z * z / (2 * n)
    h = z * math.sqrt(p * (1 - p) / n + z * z / (4 * n * n))
    return ((c - h) / d, (c + h) / d)


def show(label, k, n):
    if n == 0:
        print(f"  {label:<58} n=0")
        return
    lo, hi = wilson(k, n)
    print(f"  {label:<58} {k:>5}/{n:<5} = {100*k/n:5.1f}%  CI95 [{100*lo:4.1f}, {100*hi:4.1f}]")


def to_int(value):
    """The file mixes '3' and '3.0' between scrape batches."""
    try:
        return int(float(value))
    except (TypeError, ValueError):
        return None


def plausible_round_score(hi, lo):
    """CS2 MR12: regulation ends 13-x (x <= 11); overtime is MR3, so 16+3k with a 2-4 round margin."""
    if hi == 13 and lo <= 11:
        return True
    return hi >= 16 and (hi - 16) % 3 == 0 and 2 <= hi - lo <= 4


def load(path):
    with open(path, newline="", encoding="utf-8") as f:
        rows = list(csv.DictReader(f))
    totals = defaultdict(list)
    maps = defaultdict(list)
    for r in rows:
        (totals if r["is_total"] == "True" else maps)[r["match_id"]].append(r)
    return rows, totals, maps


def load_tiers(all_tiers_path):
    """Map match_id to tier from the sibling cs2_tier{1,2,3}_games.csv files, if they exist."""
    tiers = {}
    folder = pathlib.Path(all_tiers_path).parent
    for tier in (1, 2, 3):
        path = folder / f"cs2_tier{tier}_games.csv"
        if not path.exists():
            return {}
        with open(path, newline="", encoding="utf-8") as f:
            tiers.update((r["match_id"], tier) for r in csv.DictReader(f))
    return tiers


def profile(rows, totals, maps):
    print("== Profile")
    map_rows = [r for ms in maps.values() for r in ms]
    print(f"  rows={len(rows)}  match-total rows={sum(map(len, totals.values()))}  map rows={len(map_rows)}")
    print(f"  distinct match_id={len(totals)}  match_id with >1 total row={sum(len(v) > 1 for v in totals.values())}")
    dates = sorted(r["datetime"] for r in rows if r["datetime"])
    print(f"  datetime range {dates[0]} .. {dates[-1]}  (rows before 2023-10: {sum(d < '2023-10' for d in dates)})")
    t0 = [v[0] for v in totals.values()]
    print("  bestOf:", sorted(Counter(to_int(t["bestOf"]) for t in t0).items(), key=str))
    covered = Counter()
    for mid, ts in totals.items():
        n = len(maps.get(mid, []))
        gp = to_int(ts[0]["games_played"])
        covered["all maps present" if n and n == gp else "some maps present" if n else "no map rows"] += 1
    print("  map coverage per match:", dict(covered))
    print("  map names:", dict(Counter(r["map_name"] or "<empty>" for r in map_rows).most_common()))

    # team1_win on map rows: map-level or match-level?
    sem = Counter()
    for r in map_rows:
        if not r["score1_game"]:
            continue
        map_w = "1" if float(r["score1_game"]) > float(r["score2_game"]) else "0"
        batch = "pre" if r["datetime"] < BATCH_SPLIT else "post"
        sem[(batch, r["team1_win"] == map_w)] += 1
    print(f"  map rows where team1_win == map winner from rounds (before {BATCH_SPLIT}): "
          f"{sem[('pre', True)]}/{sem[('pre', True)] + sem[('pre', False)]}")
    print(f"  ...from {BATCH_SPLIT} on: {sem[('post', True)]}/{sem[('post', True)] + sem[('post', False)]}"
          "  -> never use team1_win on map rows; derive the map winner from rounds")

    same_dt = sum(len({m["datetime"] for m in ms}) == 1 for ms in maps.values())
    print(f"  matches whose map rows all share one datetime: {same_dt}/{len(maps)}"
          "  -> only game_id can order maps")

    ids = defaultdict(set)
    for t in t0:
        ids[t["team1"]].add(t["team1_id"])
        ids[t["team2"]].add(t["team2_id"])
    worst = max(ids.items(), key=lambda kv: len(kv[1]))
    print(f"  team names={len(ids)}  names with >1 team_id={sum(len(v) > 1 for v in ids.values())}"
          f"  max ids for one name={len(worst[1])} ({worst[0]})  -> resolve teams by name")
    lower = defaultdict(set)
    for name in ids:
        lower[name.casefold()].add(name)
    print(f"  names differing only by case: {sum(len(v) > 1 for v in lower.values())} groups,"
          f" e.g. {next((sorted(v) for v in lower.values() if len(v) > 1), None)}")

    s = Counter()
    for t in t0:
        a, b = to_int(t["score1_match"]), to_int(t["score2_match"])
        if a is not None and b is not None and a != b:
            s["n"] += 1
            s["team1"] += a > b
    show("team1 slot won the match (a neutral slot would be ~50%)", s["team1"], s["n"])


def build_bo3(totals, maps):
    """Mirror the prototype rules: 2 maps at 2-0, or 3 maps where maps 1 and 2 have different winners."""
    series, rejected, inconsistent = [], Counter(), []
    for mid, ts in totals.items():
        if len(ts) > 1:
            rejected["duplicate match_id (two scrape batches)"] += 1
            continue
        t = ts[0]
        if to_int(t["bestOf"]) != 3:
            continue
        s1, s2 = to_int(t["score1_match"]), to_int(t["score2_match"])
        ms = sorted(maps.get(mid, []), key=lambda m: int(m["game_id"]))
        if not ms:
            rejected["no map rows"] += 1
            continue
        if s1 is None or s2 is None or len(ms) != s1 + s2 or len(ms) != to_int(t["games_played"]):
            rejected["map rows missing or extra"] += 1
            continue
        if any(not m["score1_game"] or not m["map_name"] for m in ms):
            rejected["map without rounds or name"] += 1
            continue
        if len({m["map_name"] for m in ms}) != len(ms):
            rejected["same map twice"] += 1
            continue
        rounds = [(to_int(m["score1_game"]), to_int(m["score2_game"])) for m in ms]
        if any(not plausible_round_score(max(r), min(r)) for r in rounds):
            rejected["implausible round score (forfeit or partial)"] += 1
            continue
        winners = [t["team1"] if a > b else t["team2"] for a, b in rounds]
        if winners.count(t["team1"]) != s1 or winners.count(t["team2"]) != s2:
            rejected["map winners disagree with match score"] += 1
            continue
        if {s1, s2} not in ({2, 0}, {2, 1}):
            rejected[f"score {s1}-{s2}"] += 1
            continue
        if len(ms) == 3 and winners[0] == winners[1]:
            rejected["order impossible: one team won maps 1 and 2 of a 2-1"] += 1
            inconsistent.append((t, ms, rounds, winners))
            continue
        series.append((t, ms, rounds, winners))
    return series, rejected, inconsistent


def analyse(series):
    two_one = [s for s in series if len(s[3]) == 3]
    def series_winner(s):
        return Counter(s[3]).most_common(1)[0][0]
    show("Series that needed a decider", len(two_one), len(series))
    show("2-1 series won by the map 1 winner", sum(s[3][2] == s[3][0] for s in two_one), len(two_one))
    show("Map 1 winner won the series (coin-flip null 75%)",
         sum(series_winner(s) == s[3][0] for s in series), len(series))
    show("team1 slot won map 1", sum(s[3][0] == s[0]["team1"] for s in series), len(series))


def write_sample(path, series, inconsistent, seed=20261105):
    rng = random.Random(seed)
    pre = [s for s in series if s[0]["datetime"] < BATCH_SPLIT]
    post = [s for s in series if s[0]["datetime"] >= BATCH_SPLIT]
    picks = ([("valid", s) for s in rng.sample(pre, 6)] + [("valid", s) for s in rng.sample(post, 6)]
             + [("order flagged", s) for s in rng.sample(inconsistent, 3)])
    picks.sort(key=lambda p: p[1][0]["datetime"])
    with open(path, "x", encoding="utf-8", newline="\n") as f:  # "x": never overwrite filled-in hand checks
        f.write("# Hand check: map order and winners\n\n")
        f.write("Generated by `python research/kaggle_check.py data/cs2_all_tiers_games.csv --sample research/hand_check.md` "
                f"(seed {seed}). Maps are listed in `game_id` order with round scores as team1-team2.\n\n")
        f.write("Data: Kaggle `ektarr/counter-strike-pro-matches` v9 by Maxim, CC BY-SA 4.0, collected from cybersport.ru. "
                "This excerpt is shared under the same licence.\n\n")
        f.write("Check each match on Liquipedia (or another site, by hand, no scraping). "
                "Fill in **Order OK** (Y/N), **Winners OK** (Y/N) and the true order if it differs.\n\n")
        f.write("| # | Date (UTC) | Event | Match | Maps in dataset order | Kind | Order OK | Winners OK | Notes |\n")
        f.write("|---|---|---|---|---|---|---|---|---|\n")
        for i, (kind, (t, ms, rounds, winners)) in enumerate(picks, 1):
            maps_txt = ", ".join(f"{m['map_name']} {a}-{b}" for m, (a, b) in zip(ms, rounds))
            match = f"{t['team1']} {to_int(t['score1_match'])}-{to_int(t['score2_match'])} {t['team2']}"
            f.write(f"| {i} | {t['datetime'][:16]} | {t['tournament']} | {match} | {maps_txt} | {kind} |  |  |  |\n")
    print(f"\nWrote {len(picks)} matches to {path}")


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    ap = argparse.ArgumentParser()
    ap.add_argument("csv")
    ap.add_argument("--sample", help="write a hand-check sample (markdown) to this path")
    args = ap.parse_args()

    rows, totals, maps = load(args.csv)
    profile(rows, totals, maps)

    series, rejected, inconsistent = build_bo3(totals, maps)
    n_bo3 = sum(1 for ts in totals.values() if to_int(ts[0]["bestOf"]) == 3)
    print(f"\n== BO3 validation ({n_bo3} BO3 matches)")
    for reason, n in rejected.most_common():
        print(f"  rejected: {reason:<52} {n}")
    two_one = sum(len(s[3]) == 3 for s in series)
    print(f"  valid BO3 series={len(series)}  2-0={len(series) - two_one}  2-1={two_one}")
    n21 = two_one + len(inconsistent)
    print(f"  order check: {len(inconsistent)}/{n21} otherwise-valid 2-1 series have an impossible map order "
          f"({100*len(inconsistent)/n21:.1f}%; a random order would give 33.3%)")
    by_batch = Counter("pre" if s[0]["datetime"] < BATCH_SPLIT else "post" for s in inconsistent)
    print(f"  ...before {BATCH_SPLIT}: {by_batch['pre']}, from {BATCH_SPLIT}: {by_batch['post']}")

    print("\n== First-map analysis (all tiers; picks and ranks are not in this source)")
    analyse(series)
    for label, part in (("before " + BATCH_SPLIT, [s for s in series if s[0]["datetime"] < BATCH_SPLIT]),
                        ("from " + BATCH_SPLIT, [s for s in series if s[0]["datetime"] >= BATCH_SPLIT])):
        print(f"\n  -- {label}")
        analyse(part)

    tiers = load_tiers(args.csv)
    if tiers:
        print("\n== By tier (the source's own labels, set per tournament)")
        for tier in (1, 2, 3):
            part = [s for s in series if tiers.get(s[0]["match_id"]) == tier]
            bad = sum(tiers.get(s[0]["match_id"]) == tier for s in inconsistent)
            print(f"\n  -- tier {tier}: {len(part)} valid BO3s, {bad} rejected for impossible order")
            analyse(part)
        print("\n  Deciders by tier, either side of " + BATCH_SPLIT)
        for tier in (1, 2, 3):
            part = [s for s in series if tiers.get(s[0]["match_id"]) == tier]
            for label, rows in (("before", [s for s in part if s[0]["datetime"] < BATCH_SPLIT]),
                                ("from", [s for s in part if s[0]["datetime"] >= BATCH_SPLIT])):
                show(f"tier {tier}, {label} {BATCH_SPLIT}", sum(len(s[3]) == 3 for s in rows), len(rows))

    if args.sample:
        write_sample(args.sample, series, inconsistent)


if __name__ == "__main__":
    main()
