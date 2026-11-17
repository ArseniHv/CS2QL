#!/usr/bin/env python3
"""Load the prototype CSV (bo3.gg, Mar to Sep 2025) into the schema in db/src/main/resources/db/migration/V1__schema.sql.

The BO3 rules are the reference rules from docs/reference-results.md, so the loaded data must give 904 BO3s
(510 at 2-0 and 394 at 2-1). BO1s and BO5s are kept too, because history functions such as prev(t) and
streak(t) look at every format.

Known limits of this source:
- It has no times, so series on the same day are ordered by match_id. That order is arbitrary but fixed.
- It has picks and deciders but no bans, round scores, events or unplayed maps.
- team_strength.rating_before stores -rank, so a higher rating means a stronger team. Ranks aren't Elo, so
  strength baselines computed from them mean nothing.
"""
import csv
import hashlib
import json
from collections import Counter, defaultdict
from dataclasses import dataclass, field

DATASET_ID = "prototype-2025-09"


@dataclass
class Map:
    number: int
    name: str
    winner: str
    picker: str | None  # None for the decider or an unknown picker
    is_decider: bool
    step: int


@dataclass
class Series:
    match_id: int
    date: str
    format: str
    team_a: str
    team_b: str
    maps: list[Map]
    rank_a: int | None
    rank_b: int | None
    order: int = 0
    winner: str = ""
    maps_a: int = 0
    maps_b: int = 0
    extra: dict = field(default_factory=dict)


def to_int(value):
    try:
        return int(float(value))
    except (TypeError, ValueError):
        return None


def infer_format(steps):
    if steps == [7]:
        return "bo1"
    if any(s in (5, 6) for s in steps):
        return "bo5"
    if set(steps) <= {3, 4, 7} and len(steps) in (2, 3):
        return "bo3"
    return None


def valid(fmt, maps, a, b):
    """Reference rules for BO3, and the equivalent checks for BO1 and BO5."""
    winners = [m.winner for m in maps]
    deciders = [m.is_decider for m in maps]
    if any(w not in (a, b) for w in winners):
        return "winner not a participant"
    if fmt == "bo1":
        return None if deciders == [True] else "BO1 map not labelled decider"
    if fmt == "bo3":
        if len(maps) == 2:
            if any(deciders):
                return "decider before map 3"
            return None if winners[0] == winners[1] else "2 maps split 1-1"
        if winners[0] == winners[1]:
            return "3 maps, not a valid 2-1 order"
        if not deciders[2] or any(deciders[:2]):
            return "map 3 not the only decider"
        return None
    # bo5: someone reaches 3 exactly on the last map, and only map 5 can be the decider
    counts = Counter()
    for i, w in enumerate(winners):
        counts[w] += 1
        if counts[w] == 3 and i != len(winners) - 1:
            return "BO5 decided before the last map"
    if max(counts.values()) != 3:
        return "BO5 without 3 map wins"
    if any(deciders[:4]) or (len(maps) == 5 and not deciders[4]):
        return "BO5 decider in the wrong place"
    return None


def parse(path):
    with open(path, newline="", encoding="utf-8") as f:
        rows = list(csv.DictReader(f))
    by_match = defaultdict(list)
    for r in rows:
        by_match[r["match_id"]].append(r)

    series, rejected = [], Counter()
    for match_id, group in by_match.items():
        group = sorted(group, key=lambda r: int(float(r["map_order"])))
        steps = [int(float(r["map_order"])) for r in group]
        if len(set(steps)) != len(steps):
            rejected["duplicate veto step"] += 1
            continue
        fmt = infer_format(steps)
        if fmt is None:
            rejected[f"unknown format, steps {steps}"] += 1
            continue
        a, b = group[0]["team_A"], group[0]["team_B"]
        maps = []
        for i, r in enumerate(group, 1):
            picked = r["picked_by"].strip()
            maps.append(Map(number=i, name=r["map"], winner=r["winner"],
                            picker=picked if picked in (a, b) else None,
                            is_decider=picked.lower() == "decider", step=int(float(r["map_order"]))))
        reason = valid(fmt, maps, a, b)
        if reason:
            rejected[f"{fmt}: {reason}"] += 1
            continue
        s = Series(match_id=int(match_id), date=group[0]["date"], format=fmt, team_a=a, team_b=b, maps=maps,
                   rank_a=to_int(group[0]["team_A_rank"]), rank_b=to_int(group[0]["team_B_rank"]))
        s.maps_a = sum(m.winner == a for m in maps)
        s.maps_b = sum(m.winner == b for m in maps)
        s.winner = a if s.maps_a > s.maps_b else b
        series.append(s)

    series.sort(key=lambda s: (s.date, s.match_id))
    for i, s in enumerate(series, 1):
        s.order = i
    teams = sorted({t for s in series for t in (s.team_a, s.team_b)})
    return series, teams, rejected, hashlib.sha256(open(path, "rb").read()).hexdigest()


def sql_text(value):
    return "NULL" if value is None else "'" + str(value).replace("'", "''") + "'"


def load_sql(series, teams, csv_hash):
    """Return SQL that fills the schema with the parsed prototype data."""
    team_id = {name: i for i, name in enumerate(teams, 1)}
    out = ["BEGIN;"]
    out.append("INSERT INTO teams (id, name) VALUES\n" +
               ",\n".join(f"({team_id[t]}, {sql_text(t)})" for t in teams) + ";")
    out.append("INSERT INTO series (id, event_id, format, played_on, played_order, team_a_id, team_b_id, "
               "maps_a, maps_b, winner_id, source) VALUES\n" + ",\n".join(
                   f"({s.match_id}, NULL, '{s.format}', '{s.date}', {s.order}, {team_id[s.team_a]}, "
                   f"{team_id[s.team_b]}, {s.maps_a}, {s.maps_b}, {team_id[s.winner]}, 'prototype')"
                   for s in series) + ";")
    map_rows, veto_rows, strength_rows = [], [], []
    for s in series:
        for m in s.maps:
            picker = team_id[m.picker] if m.picker else "NULL"
            map_rows.append(f"({s.match_id}, {m.number}, {sql_text(m.name)}, true, {picker}, "
                            f"{str(m.is_decider).lower()}, {team_id[m.winner]}, NULL, NULL)")
            if m.is_decider:
                veto_rows.append(f"({s.match_id}, {m.step}, NULL, 'decider', {sql_text(m.name)})")
            elif m.picker:  # a pick with an unknown picker can't be stored as a team's pick
                veto_rows.append(f"({s.match_id}, {m.step}, {picker}, 'pick', {sql_text(m.name)})")
        for team, rank in ((s.team_a, s.rank_a), (s.team_b, s.rank_b)):
            if rank is not None:
                strength_rows.append(f"({team_id[team]}, {s.match_id}, {-rank})")
    out.append("INSERT INTO maps (series_id, number, map_name, played, picker_team_id, is_decider, winner_id, "
               "score_a, score_b) VALUES\n" + ",\n".join(map_rows) + ";")
    out.append("INSERT INTO veto_steps (series_id, step, team_id, action, map_name) VALUES\n" +
               ",\n".join(veto_rows) + ";")
    out.append("INSERT INTO team_strength (team_id, series_id, rating_before) VALUES\n" +
               ",\n".join(strength_rows) + ";")
    capabilities = {
        "results": True, "map_order": True, "picks": True, "deciders": True,
        "bans": False, "veto_order": False, "unplayed_maps": False, "rounds": False,
        "strength": "rank", "elo": False, "events": False, "tier": False, "lan": False,
        "coverage": {"from": series[0].date, "to": series[-1].date},
    }
    counts = {"series": len(series), "maps": len(map_rows), "teams": len(teams)}
    sources = [{"name": "lc-leonardo/cs2-match-prediction map_picks_last6m_top50.csv", "data_from": "bo3.gg",
                "use": "research and tests only", "sha256": csv_hash}]
    out.append("INSERT INTO dataset_versions (id, created_at, sources, capabilities, row_counts, hash) VALUES "
               f"('{DATASET_ID}', now(), {sql_text(json.dumps(sources))}, {sql_text(json.dumps(capabilities))}, "
               f"{sql_text(json.dumps(counts))}, '{csv_hash}');")
    out.append("COMMIT;")
    return "\n".join(out) + "\n", team_id
