#!/usr/bin/env python3
"""Pilot: is Liquipedia wikitext a usable results source, and does it settle map-order disputes?

For each series in CASES it finds the match in the event's wikitext by date and map set, then compares
Liquipedia's map1, map2, map3 order with Kaggle, the prototype and the hand check.
It also counts veto fields in every page it reads.

Usage: python research/liquipedia_pilot.py
Requests are throttled and cached by liquipedia_client.py.
"""
import re
import sys
from collections import Counter
from datetime import date, datetime, timedelta

import liquipedia_client as lp

CASES = [
    # label (the two teams, matched against Liquipedia's team codes), pages, day, Kaggle order, other order, its source
    ("9Pandas vs B8", ["BLAST/Major/2025/Austin/Europe"],
     "2025-04-16", ["Mirage", "Dust2"], ["Dust2", "Mirage"], "prototype"),
    ("Astralis vs B8", ["BLAST/Major/2025/Austin/Europe"],
     "2025-04-17", ["Inferno", "Mirage", "Ancient"], ["Mirage", "Inferno", "Ancient"], "prototype"),
    ("G2 vs M80", ["PGL/2025/Astana"], "2025-05-12", ["Ancient", "Dust2", "Inferno"], ["Dust2", "Ancient", "Inferno"], "prototype"),
    ("TYLOO vs Astralis", ["FISSURE/Playground/1"], "2025-07-16", ["Nuke", "Mirage", "Inferno"], ["Mirage", "Nuke", "Inferno"], "prototype"),
    ("Astralis vs Lynn Vision", ["FISSURE/Playground/1"], "2025-07-18", ["Dust2", "Nuke"], ["Nuke", "Dust2"], "prototype"),
    ("Liquid vs VP.Prodigy", ["RLG/RES/Showdown/2025/Fall/Qualifier/Eastern Europe", "RLG/RES/Showdown/2025/Fall/Qualifier/Western Europe",
                              "RLG/RES/Showdown/2025/Fall/Qualifier", "RLG/RES/Showdown/2025/Fall"],
     "2025-08-01", ["Mirage", "Dust2", "Nuke"], ["Dust2", "Mirage", "Nuke"], "prototype"),
    ("Aurora vs Heroic (flagged)", ["Intel Extreme Masters/2025/Dallas"], "2025-05-20",
     ["Anubis", "Mirage", "Dust2"], ["Dust2", "Anubis", "Mirage"], "prototype"),
    ("Insilio vs Bleed (flagged)", ["CCT/Season 2/Europe/Series 11", "CCT/Season 2/Europe/Series 11/Play-In"], "2024-09-14",
     ["Ancient", "Dust2", "Mirage"], ["Ancient", "Mirage", "Dust2"], "hand"),
    ("Apogee vs OG (flagged)", ["ESL/Challenger/2024/Katowice/Europe", "ESL/Challenger/2024/Katowice/Europe/Open"], "2024-09-27",
     ["Nuke", "Ancient", "Dust2"], ["Ancient", "Dust2", "Nuke"], "hand"),
    ("PARIVISION vs 9z (flagged)", [f"Intel Extreme Masters/2026/Cologne/Stage {i}" for i in (1, 2, 3)], "2026-06-11",
     ["Overpass", "Inferno", "Dust2"], ["Overpass", "Dust2", "Inferno"], "hand"),
]

TEAM_CODES = {
    "9Pandas vs B8": ("9pandas", "b8"), "Astralis vs B8": ("astralis", "b8"), "G2 vs M80": ("g2", "m80"),
    "TYLOO vs Astralis": ("tyloo", "astralis"), "Astralis vs Lynn Vision": ("astralis", "lvg"),
    "Liquid vs VP.Prodigy": ("tl", "vpp"), "Aurora vs Heroic": ("aurora", "heroic"),
    "Insilio vs Bleed": ("insilio", "bleed"), "Apogee vs OG": ("apogee", "og"), "PARIVISION vs 9z": ("parivision", "9z"),
}


def blocks(text, opener):
    """Yield balanced {{...}} blocks that start with opener."""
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


def parse_match(block):
    opponents = [o.strip().lower() for o in re.findall(r"\|opponent[12]=\{\{(?:TeamOpponent\|)?([^}|]+)", block)]
    raw_date = field(block, "date") or ""
    m = re.match(r"([A-Z][a-z]+ \d{1,2}, \d{4})", raw_date)
    day = datetime.strptime(m.group(1), "%B %d, %Y").date() if m else None
    played, skipped = [], []
    for n in range(1, 8):
        mm = re.search(r"\|map" + str(n) + r"=(\{\{Map.*?\}\})", block, re.S)
        if not mm:
            continue
        name = (field(mm.group(1), "map") or "").replace("Dust II", "Dust2")
        finished = field(mm.group(1), "finished")
        (played if finished == "true" else skipped).append(name)
    return {"opponents": opponents, "day": day, "played": played, "skipped": skipped}


def same_teams(match, label):
    """Team codes are Liquipedia shortcodes, so accept a short code or the pilot's lower-case name."""
    wanted = TEAM_CODES[label.split(" (")[0]]
    return set(match["opponents"]) == set(wanted)


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    veto_pages, pages_read, total_matches = 0, 0, 0
    seen, outcome, all_matches = set(), Counter(), []
    for label, titles, day, kaggle, other, other_name in CASES:
        target = date.fromisoformat(day)
        found, checked = None, []
        for title in titles:
            resolved, text = lp.wikitext(title)
            if text is None:
                continue
            matches = [parse_match(b) for b in blocks(text, "{{Match")]
            if resolved not in seen:
                seen.add(resolved)
                pages_read += 1
                total_matches += len(matches)
                all_matches += matches
                veto_pages += bool(re.search(r"\|\s*\w*(veto|mappick|pickedby)\w*\s*=", text, re.I))
            hits = [m for m in matches if m["day"] and abs(m["day"] - target) <= timedelta(days=1)
                    and sorted(m["played"]) == sorted(kaggle)]
            checked += hits
            hits = [m for m in hits if same_teams(m, label)]
            if hits:
                found = hits[0]
                break
        if not found:
            print(f"{label:<30} not found on {titles[0]}; same day and maps: {[m['opponents'] for m in checked]}")
            outcome["not found"] += 1
            continue
        lq = found["played"]
        verdict = "Liquipedia agrees with " + (other_name if lq == other else "Kaggle" if lq == kaggle else "neither")
        outcome[verdict] += 1
        print(f"{label:<30} {verdict:<36} LP {lq} {found['opponents']} unplayed={found['skipped']}")
    print("\nOutcomes:", dict(outcome))
    two_maps = [m for m in all_matches if len(m["played"]) == 2]
    print(f"Matches with 2 maps played: {len(two_maps)}, listing an unplayed map: {sum(bool(m['skipped']) for m in two_maps)}")
    print(f"Pages read: {pages_read}, matches on them: {total_matches}, pages with any veto or pick field: {veto_pages}")


if __name__ == "__main__":
    main()
