#!/usr/bin/env python3
"""Do old Liquipedia match pages stay as they are? Input for the monthly refresh design.

For every page in the hidden match category, this reads the timestamp of its latest revision (no content, so about
10 requests) and compares it with the last series date of the event that owns the page, taken from a loaded
dataset version. A page last edited long after its event ended was changed after the fact at least once. That's a
lower bound: only the latest edit is visible here.

It then reads the recent revision history (timestamps, sizes, edit summaries; no user names) of a seeded random
sample of late-edited pages, to see what such edits are.

Usage: python research/refresh/page_edits.py EVENT_DATES.csv [--sample 15]
EVENT_DATES.csv has columns name,last_played (one row per event in the dataset version).
"""
import argparse
import csv
import datetime as dt
import random
import sys
from collections import Counter
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import liquipedia_client as lp  # noqa: E402

CATEGORY = "Category:Pages storing into original match table"
BUCKETS = [(7, "within 7 days"), (30, "8 to 30 days"), (90, "31 to 90 days"), (365, "91 to 365 days"),
           (10**6, "over a year")]


def latest_revisions():
    pages, params = {}, {"action": "query", "generator": "categorymembers", "gcmtitle": CATEGORY,
                         "gcmlimit": "500", "gcmtype": "page", "prop": "revisions", "rvprop": "ids|timestamp"}
    cont = {}
    while True:
        d = lp.api_get(**params, **cont)
        for p in d.get("query", {}).get("pages", []):
            revs = p.get("revisions")
            if revs:
                pages[p["title"]] = (revs[0]["revid"], revs[0]["timestamp"])
        if "continue" not in d:
            return pages
        cont = {k: v for k, v in d["continue"].items() if k != "continue"}


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    ap = argparse.ArgumentParser()
    ap.add_argument("events")
    ap.add_argument("--sample", type=int, default=15)
    args = ap.parse_args()
    with open(args.events, encoding="utf-8") as f:
        last = {r["name"]: dt.date.fromisoformat(r["last_played"]) for r in csv.DictReader(f)}
    pages = latest_revisions()
    print(f"match pages with a revision: {len(pages):,}")

    today = dt.date(2026, 11, 17)
    lags, owned, late = Counter(), 0, []
    for title, (revid, ts) in sorted(pages.items()):
        owners = [e for e in last if title == e or title.startswith(e + "/")]
        if not owners:
            continue
        event = max(owners, key=len)
        if (today - last[event]).days < 120:  # only events that ended at least four months ago
            continue
        owned += 1
        lag = (dt.date.fromisoformat(ts[:10]) - last[event]).days
        for limit, label in BUCKETS:
            if lag <= limit:
                lags[label] += 1
                break
        if lag > 30:
            late.append((title, event, last[event], ts[:10], lag))
    print(f"pages of events whose last series is at least 120 days old: {owned:,}")
    print("latest edit, counted from the event's last series:")
    for _, label in BUCKETS:
        print(f"  {label:>16}: {lags[label]:6,}  ({lags[label] / owned:.1%})")
    by_month = Counter(ts[:7] for (_, _, _, ts, _) in late)
    print("late edits (over 30 days after) by month of the latest edit, top 8:")
    for month, n in by_month.most_common(8):
        print(f"  {month}: {n:,}")

    rng = random.Random(20261117)
    sample = rng.sample(late, min(args.sample, len(late)))
    print(f"\nsample of {len(sample)} late-edited pages, latest revisions (date, size change, summary):")
    for title, event, ended, ts, lag in sorted(sample):
        d = lp.api_get(action="query", prop="revisions", titles=title, rvlimit="6",
                       rvprop="timestamp|size|comment")
        revs = d["query"]["pages"][0].get("revisions", [])
        print(f"- {title} (last series {ended}, latest edit {ts}, +{lag} days)")
        for i, r in enumerate(revs[:5]):
            before = revs[i + 1]["size"] if i + 1 < len(revs) else None
            delta = "" if before is None else f"{r['size'] - before:+d} B"
            comment = (r.get("comment") or "").replace("\n", " ")[:90]
            print(f"    {r['timestamp'][:10]}  {delta:>8}  {comment}")


if __name__ == "__main__":
    main()
