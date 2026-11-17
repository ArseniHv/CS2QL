#!/usr/bin/env python3
"""Milestone 2: resolve the team codes used in Liquipedia's CS2 match pages.

Steps:
1. Fetch every finished CS2 event page and match page, 50 per request. This is in effect a full pull, and the
   cache keeps it.
2. Parse every {{Match}} block. Record each opponent's template (TeamOpponent, LiteralOpponent, ...), the team
   code, and the first and last date the code is used.
3. Expand {{Team|code|date}} through action=expandtemplates (POST, hundreds per call, at most one call every
   30 seconds), at the first and the last date. The link target is the team's page, which is its identity. The
   display text is its name at that date.
4. Report codes, teams, codes that point to different pages over time, unresolved codes, and how many Kaggle
   team names match a Liquipedia team.

Outputs (gitignored): data/liquipedia_team_codes.csv
Usage: python research/m2/team_codes.py [--kaggle data/cs2_all_tiers_games.csv]
"""
import argparse
import csv
import re
import sys
from collections import Counter, defaultdict
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
sys.path.insert(0, str(Path(__file__).resolve().parent))
import liquipedia_client as lp  # noqa: E402
from liquipedia_coverage import blocks, field, parse_date  # noqa: E402
from list_events import cs2_events, match_pages  # noqa: E402

BATCH_PAGES = 50
BATCH_CODES = 300
def split_top_level(inner):
    """Split template arguments on '|' outside nested {{...}} and [[...]]."""
    parts, depth, cur, i = [], 0, [], 0
    while i < len(inner):
        two = inner[i:i + 2]
        if two in ("{{", "[["):
            depth, i = depth + 1, i + 2
            cur.append(two)
        elif two in ("}}", "]]"):
            depth, i = depth - 1, i + 2
            cur.append(two)
        elif inner[i] == "|" and depth == 0:
            parts.append("".join(cur))
            cur, i = [], i + 1
        else:
            cur.append(inner[i])
            i += 1
    parts.append("".join(cur))
    return [p.strip() for p in parts]


def parse_opponents(block):
    """Return [(template name, [args])] for opponent1 and opponent2. Nested templates, such as substitutions,
    stay inside their argument."""
    out = []
    for n in (1, 2):
        m = re.search(rf"\|\s*opponent{n}\s*=\s*", block)
        if not m or not block.startswith("{{", m.end()):
            continue
        tpl = next(blocks(block[m.end():], "{{"), "")
        parts = split_top_level(tpl[2:-2])
        out.append((parts[0], parts[1:]))
    return out


def pages_to_fetch():
    events = cs2_events()
    finished = {t for t, cats in events.items() if "Finished" in cats}
    titles = sorted(finished, key=len, reverse=True)
    owned = defaultdict(list)
    for page in match_pages():
        owner = next((t for t in titles if page == t or page.startswith(t + "/")), None)
        if owner:
            owned[owner].append(page)
    return sorted({p for ps in owned.values() for p in ps})


def fetch_all(titles):
    """Yield (title, wikitext) for every page, 50 titles per request, following continuation."""
    for i in range(0, len(titles), BATCH_PAGES):
        chunk = titles[i:i + BATCH_PAGES]
        cont = {}
        while True:
            d = lp.api_get(action="query", prop="revisions", rvprop="content", rvslots="main",
                           titles="|".join(chunk), **cont)
            for p in d["query"]["pages"]:
                revs = p.get("revisions")
                if revs and "content" in revs[0]["slots"]["main"]:
                    yield p["title"], revs[0]["slots"]["main"]["content"]
            if "continue" not in d:
                break
            cont = d["continue"]
        print(f"  fetched {min(i + BATCH_PAGES, len(titles))}/{len(titles)} pages", flush=True)


COMMENT = re.compile(r"<!--.*?(-->|$)", re.S)


def strip_comments(text):
    """Remove wiki comments, including an unclosed one at the end. A stray '<!--' inside a team code once
    commented out half of an expansion batch."""
    return COMMENT.sub("", text)


def opponents(text):
    """Yield (template, args, date) for both opponents of every {{Match}} with at least one played map."""
    text = strip_comments(text)
    for block in blocks(text, "{{Match"):
        if block[7:8].isalnum():
            continue
        if "finished=true" not in block.replace(" ", ""):
            continue
        day = parse_date(field(block, "date"))
        for template, args in parse_opponents(block):
            yield template, args, day


def code_of(args):
    """The team code: the first positional argument, or a named template= / team= argument."""
    for a in args:
        if "=" not in a:
            return a.lower()
        name, value = a.split("=", 1)
        if name.strip() in ("template", "team"):
            return value.strip().lower()
    return ""


TEXT = re.compile(r'team-template-text">\[\[([^|\]]+)\|([^\]]+)\]\]')
PART = re.compile(r"link=([^|\]]+)")


PAIR_CACHE = Path(__file__).resolve().parents[2] / "data" / "liquipedia_team_expansions.json"


def expand(pairs, seed_csv=None):
    """Map (code, date) to (page, display), or None if the template is missing.

    Results are cached per pair in data/liquipedia_team_expansions.json, so adding one code costs one small
    call, not a re-expansion of every batch. On first use the cache is seeded from an earlier CSV output."""
    import json
    cache = {}
    if PAIR_CACHE.exists():
        cache = json.loads(PAIR_CACHE.read_text(encoding="utf-8"))
    elif seed_csv and Path(seed_csv).exists():
        with open(seed_csv, newline="", encoding="utf-8") as f:
            for r in csv.DictReader(f):
                for when, page, name in (("first", r["page_first"], r["name_first"]), ("last", r["page_last"], r["name_last"])):
                    if page:
                        cache[f"{r['code']}|{r[when + '_date']}"] = [page, name]
    todo = [p for p in pairs if f"{p[0]}|{p[1]}" not in cache]
    print(f"  code-date pairs cached: {len(pairs) - len(todo)}, to expand: {len(todo)}", flush=True)
    fresh = expand_uncached(todo)
    for (code, day), result in fresh.items():
        cache[f"{code}|{day}"] = list(result) if result else None
    PAIR_CACHE.write_text(json.dumps(cache, ensure_ascii=False, sort_keys=True), encoding="utf-8")
    return {p: (tuple(cache[f"{p[0]}|{p[1]}"]) if cache.get(f"{p[0]}|{p[1]}") else None) for p in pairs}


def expand_uncached(pairs):
    out = {}
    for i in range(0, len(pairs), BATCH_CODES):
        chunk = pairs[i:i + BATCH_CODES]
        text = "\n".join(f"@@{j}@@{{{{Team|{code}|{day}}}}}" for j, (code, day) in enumerate(chunk))
        d = lp.api_get(post=True, action="expandtemplates", text=text, prop="wikitext")
        rendered = d["expandtemplates"]["wikitext"]
        parts = re.split(r"@@(\d+)@@", rendered)[1:]
        for j_str, html in zip(parts[0::2], parts[1::2]):
            pair = chunk[int(j_str)]
            m = TEXT.search(html)
            if m:
                out[pair] = (m.group(1).strip(), m.group(2).strip())
            elif "Missing template" in html:
                out[pair] = None
            else:
                p = PART.search(html)
                out[pair] = (p.group(1).strip(), p.group(1).strip()) if p else None
        print(f"  expanded {min(i + BATCH_CODES, len(pairs))}/{len(pairs)} code-date pairs", flush=True)
    return out


def norm(name):
    s = re.sub(r"[^a-z0-9]+", "", name.casefold())
    s = re.sub(r"^team", "", s)
    return re.sub(r"(esports|esport|gaming|team|clan)$", "", s)


def main():
    sys.stdout.reconfigure(encoding="utf-8", line_buffering=True)
    ap = argparse.ArgumentParser()
    ap.add_argument("--kaggle", help="Kaggle all-tiers CSV, to measure name overlap")
    ap.add_argument("--out", default="data/liquipedia_team_codes.csv")
    args = ap.parse_args()

    titles = pages_to_fetch()
    print(f"pages to fetch: {len(titles)}")
    templates, first, last, uses, literals = Counter(), {}, {}, Counter(), Counter()
    matches = 0
    for title, text in fetch_all(titles):
        for template, targs, day in opponents(text):
            templates[template] += 1
            if template == "TeamOpponent":
                code = code_of(targs)
                uses[code] += 1
                if day:
                    first[code] = min(first.get(code, day), day)
                    last[code] = max(last.get(code, day), day)
            elif template == "LiteralOpponent":
                literals[targs[0] if targs else ""] += 1
        matches += sum(1 for b in blocks(text, "{{Match") if not b[7:8].isalnum() and "finished=true" in b.replace(" ", ""))
    print(f"\nfinished matches parsed: {matches}; opponent slots: {sum(templates.values())}")
    print("opponent templates:", dict(templates.most_common()))
    print(f"distinct team codes: {len(uses)}; literal (template-less) names: {len(literals)}, "
          f"e.g. {[n for n, _ in literals.most_common(5)]}")
    ignore = {"tbd", "", "bye"}
    codes = sorted(c for c in uses if c not in ignore and c in first)
    undated = sorted(c for c in uses if c not in ignore and c not in first)
    pairs = sorted({(c, first[c].isoformat()) for c in codes} | {(c, last[c].isoformat()) for c in codes})
    print(f"codes with dates: {len(codes)} (undated: {len(undated)}); code-date pairs to expand: {len(pairs)}")
    resolved = expand(pairs, seed_csv=args.out)

    rows, missing, moved = [], [], []
    for c in codes:
        early = resolved.get((c, first[c].isoformat()))
        late = resolved.get((c, last[c].isoformat()))
        if not early and not late:
            missing.append(c)
        elif early and late and early[0] != late[0]:
            moved.append((c, early[0], late[0]))
        rows.append({"code": c, "uses": uses[c], "first_date": first[c], "last_date": last[c],
                     "page_first": early[0] if early else "", "name_first": early[1] if early else "",
                     "page_last": late[0] if late else "", "name_last": late[1] if late else ""})
    with open(args.out, "w", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0]))
        w.writeheader()
        w.writerows(rows)

    pages = {r["page_last"] or r["page_first"] for r in rows if r["page_last"] or r["page_first"]}
    per_page = Counter(r["page_last"] or r["page_first"] for r in rows if r["page_last"] or r["page_first"])
    missing_uses = sum(uses[c] for c in missing)
    print(f"\n== Resolution")
    print(f"  codes resolved: {len(codes) - len(missing)}/{len(codes)}; unresolved: {len(missing)} "
          f"({missing_uses} of {sum(uses[c] for c in codes)} opponent slots), e.g. {missing[:10]}")
    print(f"  distinct teams (pages): {len(pages)}; teams with more than one code: "
          f"{sum(1 for n in per_page.values() if n > 1)}, most: {per_page.most_common(3)}")
    print(f"  codes whose page changes between first and last use: {len(moved)}, e.g. {moved[:8]}")
    renamed = [r for r in rows if r["name_first"] and r["name_last"] and r["name_first"] != r["name_last"]
               and r["page_first"] == r["page_last"]]
    print(f"  codes whose display name changes but page stays: {len(renamed)}, "
          f"e.g. {[(r['code'], r['name_first'], r['name_last']) for r in renamed[:6]]}")

    if args.kaggle:
        with open(args.kaggle, newline="", encoding="utf-8") as f:
            kaggle = Counter(n for r in csv.DictReader(f) if r["is_total"] == "True" for n in (r["team1"], r["team2"]))
        known = {norm(n) for r in rows for n in (r["page_first"], r["page_last"], r["name_first"], r["name_last"]) if n}
        hit = [n for n in kaggle if norm(n) in known]
        slots = sum(kaggle.values())
        print(f"\n== Kaggle team names that match a Liquipedia page or name after normalising: "
              f"{len(hit)}/{len(kaggle)} names, covering {sum(kaggle[n] for n in hit)}/{slots} team slots")
        unmatched = sorted((n for n in kaggle if norm(n) not in known), key=lambda n: -kaggle[n])
        print(f"  most-used unmatched: {[(n, kaggle[n]) for n in unmatched[:15]]}")
    print(f"\nwrote {len(rows)} codes to {args.out}")


if __name__ == "__main__":
    main()
