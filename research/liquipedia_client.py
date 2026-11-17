#!/usr/bin/env python3
"""Small, polite client for Liquipedia's public MediaWiki API (no key needed).

Terms: https://liquipedia.net/api-terms-of-use
- at most one request every 2 seconds, gzip, a custom User-Agent, cache results
- content is CC BY-SA 3.0, attribute Liquipedia
- never touch HTML pages or action=parse from a loop

Responses are cached in data/liquipedia_cache/ (gitignored), so a re-run costs no requests.

The terms ask for project and contact details in the User-Agent. They default to the project and author
GitHub pages. Set VETOQL_CONTACT to override them.
"""
import gzip
import hashlib
import json
import os
import pathlib
import time
import urllib.parse
import urllib.request

API = "https://liquipedia.net/counterstrike/api.php"
CACHE = pathlib.Path(__file__).resolve().parent.parent / "data" / "liquipedia_cache"
MIN_GAP_SECONDS = 2.5
_last_request = 0.0


def user_agent():
    contact = os.environ.get("VETOQL_CONTACT", "+https://github.com/ArseniHv/VetoQL; https://github.com/ArseniHv")
    return f"VetoQL/0.1 ({contact})"


def api_get(**params):
    global _last_request
    params = {"format": "json", "formatversion": "2", **params}
    query = urllib.parse.urlencode(sorted(params.items()))
    CACHE.mkdir(parents=True, exist_ok=True)
    path = CACHE / (hashlib.sha256(query.encode()).hexdigest()[:32] + ".json")
    if path.exists():
        return json.loads(path.read_text(encoding="utf-8"))
    wait = _last_request + MIN_GAP_SECONDS - time.monotonic()
    if wait > 0:
        time.sleep(wait)
    req = urllib.request.Request(f"{API}?{query}", headers={"User-Agent": user_agent(), "Accept-Encoding": "gzip"})
    with urllib.request.urlopen(req, timeout=30) as resp:
        body = resp.read()
        if resp.headers.get("Content-Encoding") == "gzip":
            body = gzip.decompress(body)
    _last_request = time.monotonic()
    path.write_bytes(body)
    return json.loads(body.decode("utf-8"))


def wikitext(title):
    """Return (resolved title, wikitext), or (title, None) if the page doesn't exist."""
    d = api_get(action="query", prop="revisions", rvprop="content", rvslots="main", redirects="1", titles=title)
    page = d["query"]["pages"][0]
    if page.get("missing") or "revisions" not in page:
        return title, None
    return page["title"], page["revisions"][0]["slots"]["main"]["content"]


def search(query, limit=20, offset=0):
    d = api_get(action="query", list="search", srsearch=query, srlimit=str(limit), sroffset=str(offset), srprop="")
    return d["query"].get("searchinfo", {}).get("totalhits"), [h["title"] for h in d["query"]["search"]]
