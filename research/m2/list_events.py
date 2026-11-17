#!/usr/bin/env python3
"""Milestone 2: list Liquipedia's CS2 events and size a full pull, using categories only (no page content).

- Events: members of Category:CS2 Tournaments, with their tier, LAN/online and status categories.
- Pages with match data: members of the hidden Category:Pages storing into original match table. Each one is
  assigned to the CS2 event whose title is its longest prefix (the event page itself, or a subpage such as
  "/Stage 2" or "/Play-In").
- A full pull fetches every event page (for its infobox) plus every match page under it. This reports that count
  by tier and year, with the time it takes at one request every 2.5 seconds.

Years come from the title (most event titles contain one), so they are approximate.

Usage: python research/m2/list_events.py [--out research/m2/events.csv]
"""
import argparse
import csv
import re
import sys
from collections import Counter, defaultdict
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import liquipedia_client as lp  # noqa: E402

TIERS = ["S-Tier", "A-Tier", "B-Tier", "C-Tier", "Weekly", "Monthly", "Showmatch"]
OTHER = ["Qualifier", "Offline", "Online", "Finished", "Upcoming"]
CATEGORIES = [f"Category:{c} Tournaments" for c in TIERS + OTHER]
SECONDS_PER_REQUEST = 2.5


def all_pages(**params):
    """Follow MediaWiki continuation and yield every page object."""
    cont = {}
    while True:
        d = lp.api_get(**params, **cont)
        yield from d.get("query", {}).get("pages", []) or []
        yield from d.get("query", {}).get("categorymembers", []) or []
        if "continue" not in d:
            return
        cont = {k: v for k, v in d["continue"].items()}


def cs2_events():
    events = {}
    for p in all_pages(action="query", generator="categorymembers", gcmtitle="Category:CS2 Tournaments",
                       gcmnamespace="0", gcmlimit="500", prop="categories",
                       clcategories="|".join(CATEGORIES), cllimit="max"):
        e = events.setdefault(p["title"], set())
        e.update(c["title"].removeprefix("Category:").removesuffix(" Tournaments") for c in p.get("categories", []))
    return events


def match_pages():
    return [p["title"] for p in all_pages(action="query", list="categorymembers",
                                         cmtitle="Category:Pages storing into original match table",
                                         cmnamespace="0", cmlimit="500", cmprop="title")]


def tier_of(cats):
    return next((t for t in TIERS if t in cats), "untiered")


def year_of(title):
    years = re.findall(r"\b(20[12]\d)\b", title)
    return years[0] if years else "no year"


def main():
    sys.stdout.reconfigure(encoding="utf-8", line_buffering=True)
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", help="write one row per event to this CSV")
    args = ap.parse_args()

    events = cs2_events()
    pages = match_pages()
    print(f"CS2 event pages: {len(events)}; match pages wiki-wide (all eras): {len(pages)}")

    titles = sorted(events, key=len, reverse=True)
    by_event = defaultdict(list)
    unassigned = 0
    for page in pages:
        owner = next((t for t in titles if page == t or page.startswith(t + "/")), None)
        if owner:
            by_event[owner].append(page)
        else:
            unassigned += 1
    print(f"match pages under a CS2 event: {sum(map(len, by_event.values()))}; "
          f"not under any CS2 event (other eras, team pages): {unassigned}")

    rows = []
    for title, cats in events.items():
        mp = by_event.get(title, [])
        rows.append({"title": title, "tier": tier_of(cats), "year": year_of(title),
                     "qualifier": "Qualifier" in cats, "lan": "Offline" in cats if ("Offline" in cats or "Online" in cats) else None,
                     "status": "finished" if "Finished" in cats else ("upcoming" if "Upcoming" in cats else "other"),
                     "match_pages": len(mp), "event_page_has_matches": title in mp,
                     "requests": len(mp) + (0 if title in mp else 1)})

    print("\n== Events by tier and year (year from title)")
    years = sorted({r["year"] for r in rows})
    tiers = TIERS + ["untiered"]
    print(f"  {'tier':<10}" + "".join(f"{y:>9}" for y in years) + f"{'total':>9}")
    for t in tiers:
        counts = Counter(r["year"] for r in rows if r["tier"] == t)
        if counts:
            print(f"  {t:<10}" + "".join(f"{counts.get(y, 0):>9}" for y in years) + f"{sum(counts.values()):>9}")

    print("\n== Status:", dict(Counter(r["status"] for r in rows)),
          " LAN:", dict(Counter({True: "offline", False: "online", None: "unknown"}[r["lan"]] for r in rows)),
          " qualifiers:", sum(r["qualifier"] for r in rows))
    no_matches = [r for r in rows if r["match_pages"] == 0]
    print(f"== Events with no match pages: {len(no_matches)} "
          f"(by status: {dict(Counter(r['status'] for r in no_matches))})")

    print("\n== Pull size by scope (finished events only)")
    print("   one page per request, vs 50 pages per request (prop=revisions with 50 titles; big pages may need a")
    print("   continuation request, so the batched count is a lower bound)")
    finished = [r for r in rows if r["status"] == "finished"]
    for label, scope in [("S", {"S-Tier"}), ("S+A", {"S-Tier", "A-Tier"}), ("S+A+B", {"S-Tier", "A-Tier", "B-Tier"}),
                         ("S+A+B+C", {"S-Tier", "A-Tier", "B-Tier", "C-Tier"}), ("all", set(tiers))]:
        part = [r for r in finished if r["tier"] in scope]
        req = sum(r["requests"] for r in part)
        batched = -(-req // 50)
        print(f"  {label:<8} events {len(part):>5}  match pages {sum(r['match_pages'] for r in part):>5}  "
              f"pages to fetch {req:>5}  one by one {req * SECONDS_PER_REQUEST / 3600:4.1f} h  "
              f"batched {batched:>4} requests, {batched * SECONDS_PER_REQUEST / 60:4.1f} min")

    if args.out:
        with open(args.out, "w", newline="", encoding="utf-8") as f:
            w = csv.DictWriter(f, fieldnames=list(rows[0]))
            w.writeheader()
            w.writerows(sorted(rows, key=lambda r: r["title"]))
        print(f"\nwrote {len(rows)} events to {args.out}")


if __name__ == "__main__":
    main()
