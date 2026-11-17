#!/usr/bin/env python3
"""Small, polite client for Liquipedia's public MediaWiki API (no key needed).

Terms: https://liquipedia.net/api-terms-of-use
- at most one request every 2 seconds, gzip, a custom User-Agent, cache results
- content is CC BY-SA 3.0, attribute Liquipedia
- never touch HTML pages or action=parse from a loop

Responses are cached in data/liquipedia_cache/ (gitignored), so a re-run costs no requests.

The terms ask for project and contact details in the User-Agent. They default to the project and author
GitHub pages. Set CS2QL_CONTACT to override them.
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
COMMONS_API = "https://liquipedia.net/commons/api.php"  # shared team templates; same terms and rate limit
CACHE = pathlib.Path(__file__).resolve().parent.parent / "data" / "liquipedia_cache"
MIN_GAP_SECONDS = 2.5
MIN_GAP_PARSER_SECONDS = 30  # the terms' limit for action=parse; applied to expandtemplates too, to be safe
PARSER_ACTIONS = {"parse", "expandtemplates"}
_last_request = 0.0


def user_agent():
    contact = os.environ.get("CS2QL_CONTACT", "+https://github.com/ArseniHv/CS2QL; https://github.com/ArseniHv")
    return f"CS2QL/0.1 ({contact})"


def api_get(api=API, post=False, **params):
    """One API request, throttled and cached. `api` picks the wiki (Counter-Strike by default). `post` sends the
    parameters in the body, for long inputs such as many templates to expand."""
    global _last_request
    params = {"format": "json", "formatversion": "2", **params}
    query = urllib.parse.urlencode(sorted(params.items()))
    CACHE.mkdir(parents=True, exist_ok=True)
    key = query if api == API else f"{api}?{query}"  # keeps existing cache keys valid
    path = CACHE / (hashlib.sha256(key.encode()).hexdigest()[:32] + ".json")
    if path.exists():
        return json.loads(path.read_text(encoding="utf-8"))
    gap = MIN_GAP_PARSER_SECONDS if params.get("action") in PARSER_ACTIONS else MIN_GAP_SECONDS
    wait = _last_request + gap - time.monotonic()
    if wait > 0:
        time.sleep(wait)
    headers = {"User-Agent": user_agent(), "Accept-Encoding": "gzip"}
    if post:
        req = urllib.request.Request(api, data=query.encode("utf-8"), headers=headers)
    else:
        req = urllib.request.Request(f"{api}?{query}", headers=headers)
    with urllib.request.urlopen(req, timeout=30) as resp:
        body = resp.read()
        if resp.headers.get("Content-Encoding") == "gzip":
            body = gzip.decompress(body)
    _last_request = time.monotonic()
    path.write_bytes(body)
    return json.loads(body.decode("utf-8"))


def wikitext(title, api=API):
    """Return (resolved title, wikitext), or (title, None) if the page doesn't exist."""
    d = api_get(api=api, action="query", prop="revisions", rvprop="content", rvslots="main", redirects="1", titles=title)
    page = d["query"]["pages"][0]
    if page.get("missing") or "revisions" not in page:
        return title, None
    return page["title"], page["revisions"][0]["slots"]["main"]["content"]


def search(query, limit=20, offset=0):
    d = api_get(action="query", list="search", srsearch=query, srlimit=str(limit), sroffset=str(offset), srprop="")
    return d["query"].get("searchinfo", {}).get("totalhits"), [h["title"] for h in d["query"]["search"]]
