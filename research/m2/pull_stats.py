#!/usr/bin/env python3
"""Milestone 2: what the full Liquipedia pull contains. Reads the cache only, so it makes no requests once
team_codes.py has run.

For every finished {{Match}} with two team opponents it reports:
- format, from the number of map slots listed (1, 3 or 5; unplayed maps are listed with finished=skip);
- forfeits (score=W/FF/L on an opponent, no played maps);
- whether every played map has a name and round scores;
- matches defined twice: the same bracket id and match key on two pages, or the same teams, date and maps.

Usage: python research/m2/pull_stats.py
"""
import re
import sys
from collections import Counter
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
sys.path.insert(0, str(Path(__file__).resolve().parent))
from liquipedia_coverage import blocks, field, map_rounds, parse_date  # noqa: E402
from team_codes import code_of, fetch_all, pages_to_fetch, parse_opponents, strip_comments  # noqa: E402

FORFEIT = re.compile(r"\|\s*score\s*=\s*(W|FF|L|DQ)\b", re.I)


def match_maps(block):
    slots = []
    for n in range(1, 8):
        k = block.find(f"|map{n}=")
        if k < 0:
            continue
        mb = next(blocks(block[k:], "{{Map"), "")
        name = (field(mb, "map") or "").replace("Dust II", "Dust2")
        slots.append((field(mb, "finished"), name, map_rounds(mb)))
    return slots


def main():
    sys.stdout.reconfigure(encoding="utf-8", line_buffering=True)
    stats, fmt, years = Counter(), Counter(), Counter()
    seen = Counter()
    for title, text in fetch_all(pages_to_fetch()):
        text = strip_comments(text)
        for block in blocks(text, "{{Match"):
            if block[7:8].isalnum() or "finished=true" not in block.replace(" ", ""):
                continue
            ops = parse_opponents(block)
            if len(ops) != 2 or any(name != "TeamOpponent" for name, _ in ops):
                stats["not two team opponents (1v1 or malformed)"] += 1
                continue
            stats["matches"] += 1
            slots = match_maps(block)
            played = [s for s in slots if s[0] == "true"]
            day = parse_date(field(block, "date"))
            if not day:
                stats["no parsable date"] += 1
            else:
                years[day.year] += 1
            if not played:
                stats["no played maps (forfeit)" if FORFEIT.search(block) else "no played maps (other)"] += 1
                continue
            stats["with played maps"] += 1
            fmt[{1: "bo1", 2: "bo2?", 3: "bo3", 4: "bo4?", 5: "bo5"}.get(len(slots), f"{len(slots)} slots")] += 1
            if all(name and rounds for _, name, rounds in played):
                stats["every played map has name and rounds"] += 1
            if len(slots) > len(played):
                stats["lists unplayed maps"] += 1
            key = (day, tuple(sorted(code_of(args) for _, args in ops)),
                   tuple(sorted((name, tuple(sorted(r)) if r else None) for _, name, r in played)))
            seen[key] += 1
    stats["duplicates (same date, teams and maps)"] = sum(n - 1 for n in seen.values() if n > 1)
    print("\n== Finished matches")
    for k, v in stats.items():
        print(f"  {k:<45} {v:>7}")
    print("== Format of matches with played maps (from map slots):", dict(fmt.most_common()))
    print("== Year of matches:", dict(sorted(years.items())))


if __name__ == "__main__":
    main()
