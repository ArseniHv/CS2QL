#!/usr/bin/env python3
"""Run every hand-written SQL example in docs/examples.md on PostgreSQL 18 with the prototype data.

Each result is compared with the reference numbers (docs/reference-results.md) where one exists, and with an
independent Python computation over the same parsed data. With --update-doc, the "On prototype data:" lines in
docs/examples.md are rewritten with the measured results.

Usage (Docker must be running):
  python research/m1/run_examples.py data/map_picks_last6m_top50.csv [--update-doc] [--keep]
"""
import argparse
import csv
import io
import pathlib
import re
import subprocess
import sys
import time
from collections import Counter, defaultdict
from datetime import date

import prototype

ROOT = pathlib.Path(__file__).resolve().parents[2]
EXAMPLES = ROOT / "docs" / "examples.md"
SCHEMA = ROOT / "db" / "src" / "main" / "resources" / "db" / "migration" / "V1__schema.sql"
CONTAINER = "cs2ql-m1"
IMAGE = "postgres:18"


# ---------- database ----------

def docker(*args, stdin=None, check=True):
    return subprocess.run(["docker", *args], input=stdin, capture_output=True, text=True, encoding="utf-8",
                          check=check)


def psql(script, database="cs2ql"):
    r = docker("exec", "-i", CONTAINER, "psql", "-U", "postgres", "-d", database, "-q", "--csv",
               "-v", "ON_ERROR_STOP=1", stdin=script, check=False)
    if r.returncode != 0:
        raise RuntimeError(r.stderr.strip())
    return r.stdout


def start_database(load_script):
    docker("rm", "-f", CONTAINER, check=False)
    docker("run", "-d", "--rm", "--name", CONTAINER, "-e", "POSTGRES_HOST_AUTH_METHOD=trust", IMAGE)
    for _ in range(60):
        if docker("exec", CONTAINER, "pg_isready", "-U", "postgres", "-q", check=False).returncode == 0:
            break
        time.sleep(1)
    time.sleep(1)  # the image restarts the server once after initdb
    for _ in range(30):
        try:
            psql("CREATE DATABASE cs2ql;", database="postgres")
            break
        except RuntimeError:
            time.sleep(1)
    psql(SCHEMA.read_text(encoding="utf-8"))
    psql(load_script)
    print(psql("SELECT version();").splitlines()[1])


# ---------- examples ----------

def parse_examples():
    text = EXAMPLES.read_text(encoding="utf-8")
    examples = {}
    for m in re.finditer(r"^### (Q\d\d): (.+?)$(.*?)(?=^### |^---|\Z)", text, re.S | re.M):
        body = m.group(3)
        sql = re.search(r"```sql\n(.*?)```", body, re.S).group(1).strip().rstrip(";")
        params = re.search(r"^Params: (.*)$", body, re.M).group(1).strip()
        examples[m.group(1)] = {"title": m.group(2), "sql": sql, "params": params}
    return examples


def render_params(raw, team_id):
    if raw == "none":
        return []
    out = []
    for token in re.findall(r"team\([^)]*\)|'[^']*'|[^,\s`]+", raw.strip("`")):
        if token.startswith("team("):
            out.append(str(team_id[token[5:-1]]))
        elif token.startswith("'"):
            out.append(token)
        elif re.fullmatch(r"\d{4}-\d{2}-\d{2}", token):
            out.append(f"'{token}'")
        else:
            out.append(token)
    return out


def run_example(ex, team_id):
    params = render_params(ex["params"], team_id)
    execute = f"EXECUTE q({', '.join(params)});" if params else "EXECUTE q;"
    output = psql(f"PREPARE q AS\n{ex['sql']};\n{execute}\n")
    rows = list(csv.DictReader(io.StringIO(output)))
    return rows


# ---------- independent Python computations ----------

def team_histories(series):
    """Per team, its series in chronological order as (series, won, map_seq) tuples."""
    hist = defaultdict(list)
    for s in series:
        for t in (s.team_a, s.team_b):
            seq = "".join("W" if m.winner == t else "L" for m in s.maps)
            hist[t].append((s, s.winner == t, seq))
    return hist


def rating(s, team):
    r = s.rank_a if team == s.team_a else s.rank_b
    return None if r is None else -r


def has_ratings(s):
    return s.rank_a is not None and s.rank_b is not None


def opponent(s, t):
    return s.team_b if t == s.team_a else s.team_a


def score_is(s, hi, lo):
    return max(s.maps_a, s.maps_b) == hi and min(s.maps_a, s.maps_b) == lo


def truth(series):
    bo3 = [s for s in series if s.format == "bo3"]
    hist = team_histories(series)
    rows_by_team = []  # (series, team, won, map_seq, previous entries)
    for t, entries in hist.items():
        for i, (s, won, seq) in enumerate(entries):
            rows_by_team.append((s, t, won, seq, entries[:i]))
    T = {}

    def kn(rows, cond):
        rows = list(rows)
        return {"k": sum(1 for r in rows if cond(r)), "n": len(rows)}

    T["Q01"] = [kn((s for s in bo3 if score_is(s, 2, 1) and s.date >= "2025-03-01"),
                   lambda s: s.winner == s.maps[0].winner)]
    T["Q02"] = [kn(bo3, lambda s: s.winner == s.maps[0].winner)]
    q03 = [s for s in bo3 if s.maps[0].picker and s.maps[0].winner != s.maps[0].picker]
    T["Q03"] = [{**kn(q03, lambda s: s.winner == s.maps[0].picker),
                 "excluded_no_picker": sum(1 for s in bo3 if not s.maps[0].picker)}]
    T["Q04"] = [{"n": sum(1 for s, t, won, seq, prev in rows_by_team if s.format == "bo3" and seq == "LWW")}]

    q05 = [(s, t, won) for s, t, won, seq, prev in rows_by_team if s.format == "bo3" and prev
           and not prev[-1][1] and (date.fromisoformat(s.date) - date.fromisoformat(prev[-1][0].date)).days <= 3]
    T["Q05"] = [{"k": sum(1 for s, t, won in q05 if has_ratings(s) and won),
                 "n": sum(1 for s, t, won in q05 if has_ratings(s)),
                 "excluded_no_rating": sum(1 for s, t, won in q05 if not has_ratings(s)),
                 "excluded_no_previous_series": sum(1 for s, t, won, seq, prev in rows_by_team
                                                    if s.format == "bo3" and not prev)}]

    q06 = defaultdict(lambda: {"k": 0, "n": 0})
    for s in series:
        if {s.team_a, s.team_b} == {"Vitality", "Spirit"} and s.date >= "2025-01-01":
            for m in s.maps:
                q06[m.name]["n"] += 1
                q06[m.name]["k"] += m.winner == "Vitality"
    T["Q06"] = [{"name": name, **v} for name, v in sorted(q06.items())]

    q07 = defaultdict(lambda: {"k": 0, "n": 0, "excluded_no_picker": 0})
    for s in bo3:
        for m in s.maps:
            if m.is_decider:
                continue
            if m.picker is None:
                q07[m.number]["excluded_no_picker"] += 1
            else:
                q07[m.number]["n"] += 1
                q07[m.number]["k"] += m.winner == m.picker
    T["Q07"] = [{"number": str(num), **v} for num, v in sorted(q07.items())]

    q08 = defaultdict(lambda: {"k": 0, "n": 0})
    for s in bo3:
        m1 = s.maps[0]
        key = "null" if m1.picker is None else ("t" if m1.picker == m1.winner else "f")
        q08[key]["n"] += 1
        q08[key]["k"] += s.winner == m1.winner
    T["Q08"] = [{"map[1].picker = t": key, **q08[key]} for key in ("t", "f", "null") if key in q08]

    q09 = [s for s in bo3 if s.maps[0].picker and s.maps[0].winner != s.maps[0].picker]
    T["Q09"] = [{**kn(q09, lambda s: s.maps[1].winner == s.maps[0].picker),
                 "excluded_no_picker": sum(1 for s in bo3 if not s.maps[0].picker)}]

    def stronger(s):
        if not has_ratings(s) or rating(s, s.team_a) == rating(s, s.team_b):
            return None
        return s.team_a if rating(s, s.team_a) > rating(s, s.team_b) else s.team_b

    two_one = [s for s in bo3 if score_is(s, 2, 1)]
    with_t = [(s, stronger(s)) for s in two_one]
    T["Q10"] = [{"k": sum(1 for s, t in with_t if t and s.maps[2].winner == t),
                 "n": sum(1 for s, t in with_t if t),
                 "excluded_no_stronger_team": sum(1 for s, t in with_t if not t)}]
    q11 = defaultdict(lambda: {"k": 0, "n": 0})
    for s, t in with_t:
        key = "null" if t is None else ("t" if s.maps[0].winner == t else "f")
        q11[key]["n"] += 1
        q11[key]["k"] += t is not None and s.maps[2].winner == t
    T["Q11"] = [{"map[1].winner = t": key, **q11[key]} for key in ("t", "f", "null") if key in q11]
    T["Q12"] = [{"k": sum(1 for s in two_one if has_ratings(s) and s.maps[2].winner == s.maps[1].winner),
                 "n": sum(1 for s in two_one if has_ratings(s)),
                 "excluded_no_rating": sum(1 for s in two_one if not has_ratings(s))}]

    def streak(prev):
        if not prev:
            return 0
        last, run = prev[-1][1], 0
        for entry in reversed(prev):
            if entry[1] != last:
                break
            run += 1
        return run if last else -run

    q13 = [(s, won) for s, t, won, seq, prev in rows_by_team if streak(prev) >= 3]
    T["Q13"] = [{"k": sum(1 for s, won in q13 if has_ratings(s) and won),
                 "n": sum(1 for s, won in q13 if has_ratings(s)),
                 "excluded_no_rating": sum(1 for s, won in q13 if not has_ratings(s))}]
    q14 = [(s, won) for s, t, won, seq, prev in rows_by_team if prev and prev[-1][2] == "LWW"]
    T["Q14"] = [{"k": sum(1 for s, won in q14 if has_ratings(s) and won),
                 "n": sum(1 for s, won in q14 if has_ratings(s)),
                 "excluded_no_rating": sum(1 for s, won in q14 if not has_ratings(s)),
                 "excluded_no_previous_series": sum(1 for r in rows_by_team if not r[4])}]
    poor = re.compile(r"L*W?L*")
    q15 = [(won, "".join("W" if e[1] else "L" for e in prev[-5:]))
           for s, t, won, seq, prev in rows_by_team if len(prev) >= 5]
    T["Q15"] = [{"k": sum(1 for won, last in q15 if poor.fullmatch(last) and won),
                 "n": sum(1 for won, last in q15 if poor.fullmatch(last)),
                 "excluded_short_history": sum(1 for r in rows_by_team if len(r[4]) < 5)}]
    T["Q16"] = [kn((s for s in series if s.format == "bo5"), lambda s: s.winner == s.maps[0].winner)]
    q20 = defaultdict(list)
    for s in series:
        q20[s.format].append(len(s.maps))
    T["Q20"] = [{"format": f, "mean": f"{sum(v) / len(v):.4f}", "n": len(v)} for f, v in sorted(q20.items())]
    return T


REFERENCE = {  # docs/reference-results.md; derived values are noted
    "Q01": [{"k": 198, "n": 394}],
    "Q02": [{"k": 708, "n": 904}],
    "Q03": [{"k": 466 - 392, "n": 466}],             # picker lost map 1: 904 - 438 = 466; opponent converted 392
    "Q04": [{"n": 394 - 198}],                        # 2-1 series not won by the map 1 winner
    "Q07": [{"number": "1", "k": 438, "n": 904}, {"number": "2", "k": 521, "n": 903}],
    "Q08": [{"map[1].picker = t": "t", "k": 316, "n": 438}, {"map[1].picker = t": "f", "k": 392, "n": 466}],
    "Q10": [{"k": 227, "n": 394}],
    "Q11": [{"map[1].winner = t": "t", "k": 123, "n": 215}, {"map[1].winner = t": "f", "k": 104, "n": 179}],
    "Q12": [{"k": 394 - 198, "n": 394}],             # in a 2-1, the map 2 winner is the map 1 loser
}
RUNS_ONLY = {"Q17", "Q18", "Q19"}


def normalise(rows):
    out = []
    for r in rows:
        out.append({k: ("null" if v == "" else v) for k, v in r.items()})
    return out


def matches(observed, expected):
    """Every expected row must equal the observed row at the same position on the expected columns."""
    if len(observed) < len(expected):
        return False
    for o, e in zip(observed, expected):
        for key, value in e.items():
            if str(o.get(key)) != str(value):
                return False
    return True


# ---------- reporting ----------

def fmt_rate(k, n):
    return f"{k}/{n} = {100 * int(k) / int(n):.1f}%" if int(n) else f"{k}/{n}"


def describe(qid, rows):
    """One line for the doc."""
    if qid == "Q20":
        return ", ".join(f"{r['format']}: {float(r['mean']):.2f} maps (n = {r['n']})" for r in rows)
    if qid == "Q04":
        return f"n = {rows[0]['n']} reverse sweeps"
    if qid == "Q18":
        label = {"null": "excluded (key missing)"}
        return "; ".join(f"{label.get(r['first_ban(t)'], r['first_ban(t)'])}: n = {r['n']}" for r in rows) + \
            " (no bans in this source)"
    key_cols = [c for c in rows[0] if c not in ("k", "n", "expected") and not c.startswith("excluded_")]
    parts = []
    names = {"t": "true", "f": "false", "null": "excluded (key missing)"}
    for r in rows:
        head = ", ".join(names.get(r[c], r[c]) for c in key_cols)
        text = fmt_rate(r["k"], r["n"])
        if "expected" in r and r["expected"] not in ("", "null"):
            text += f", expected {float(r['expected']):.3f}"
        ex = [f"{c[len('excluded_'):].replace('_', ' ')}: {r[c]}" for c in r if c.startswith("excluded_") and r[c] != "0"]
        if ex:
            text += f" (excluded, {'; '.join(ex)})"
        parts.append(f"{head}: {text}" if head else text)
    return "; ".join(parts)


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    ap = argparse.ArgumentParser()
    ap.add_argument("csv")
    ap.add_argument("--update-doc", action="store_true")
    ap.add_argument("--keep", action="store_true", help="leave the container running")
    args = ap.parse_args()

    series, teams, rejected, csv_hash = prototype.parse(args.csv)
    by_fmt = Counter(s.format for s in series)
    bo3 = [s for s in series if s.format == "bo3"]
    print(f"parsed: {dict(by_fmt)}; BO3 2-0 = {sum(len(s.maps) == 2 for s in bo3)}, "
          f"2-1 = {sum(len(s.maps) == 3 for s in bo3)}; rejected: {dict(rejected)}")
    load_script, team_id = prototype.load_sql(series, teams, csv_hash)
    start_database(load_script)

    examples = parse_examples()
    truths = truth(series)
    failures, lines = 0, {}
    try:
        for qid, ex in examples.items():
            try:
                rows = normalise(run_example(ex, team_id))
            except RuntimeError as e:
                print(f"{qid} ERROR {e}")
                failures += 1
                continue
            checks = []
            if qid in REFERENCE:
                ok = matches(rows, REFERENCE[qid])
                checks.append(("reference", ok))
            if qid in truths:
                ok = matches(rows, truths[qid])
                checks.append(("differential", ok))
                if not ok:
                    print(f"   python: {truths[qid]}")
            if qid in RUNS_ONLY:
                checks.append(("runs only", True))
            failures += sum(not ok for _, ok in checks)
            status = ", ".join(f"{name} {'ok' if ok else 'FAILED'}" for name, ok in checks)
            print(f"{qid} [{status}] {describe(qid, rows) if rows else 'no rows'}")
            label = " and ".join(name for name, _ in checks if name != "differential" or qid not in REFERENCE)
            if qid in REFERENCE and qid in truths:
                label = "reference and differential"
            lines[qid] = f"{describe(qid, rows) if rows else 'no rows'} ({label}"
            lines[qid] += ", checked)" if all(ok for _, ok in checks) else ", FAILED)"
    finally:
        if not args.keep:
            docker("stop", CONTAINER, check=False)

    if args.update_doc:
        text = EXAMPLES.read_text(encoding="utf-8")
        for qid, line in lines.items():
            pattern = re.compile(rf"(^### {qid}: .*?^On prototype data: )(.*?)$", re.S | re.M)
            text = pattern.sub(lambda m: m.group(1) + line, text, count=1)
        EXAMPLES.write_text(text, encoding="utf-8", newline="\n")
        print(f"updated {EXAMPLES.relative_to(ROOT)}")
    print(f"\n{len(examples)} examples, {failures} failed checks")
    sys.exit(1 if failures else 0)


if __name__ == "__main__":
    main()
