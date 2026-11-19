package io.github.arsenihv.cs2ql.ingest.refresh;

import io.github.arsenihv.cs2ql.ingest.liquipedia.EventCatalog;
import io.github.arsenihv.cs2ql.ingest.liquipedia.LiquipediaClient;
import io.github.arsenihv.cs2ql.ingest.liquipedia.Timezones;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import tools.jackson.databind.JsonNode;

/**
 * The live listing a refresh starts from, never served from the request cache: CS2 events with their categories,
 * and every match page with its latest revision id in the same listing ({@code generator=categorymembers&prop=info}).
 */
public final class Listing {

    /** What the listing found and how many requests it took. */
    public record Result(SortedMap<String, List<String>> events, SortedMap<String, Snapshot.Page> pages,
                         Snapshot.Page timezones, int requests) {
    }

    private Listing() {
    }

    public static Result fetch(LiquipediaClient client) {
        int[] requests = {0};
        Map<String, Set<String>> cats = new TreeMap<>();
        EventCatalog.paged(p -> {
            requests[0]++;
            return client.live(LiquipediaClient.CS_API, p);
        }, EventCatalog.eventsQuery(), page -> EventCatalog.addCategories(cats, page), "pages");

        Map<String, String> pagesQuery = new LinkedHashMap<>();
        pagesQuery.put("action", "query");
        pagesQuery.put("generator", "categorymembers");
        pagesQuery.put("gcmtitle", EventCatalog.MATCH_CATEGORY);
        pagesQuery.put("gcmnamespace", "0");
        pagesQuery.put("gcmlimit", "500");
        pagesQuery.put("prop", "info");
        SortedMap<String, Snapshot.Page> pages = new TreeMap<>();
        EventCatalog.paged(p -> {
            requests[0]++;
            return client.live(LiquipediaClient.CS_API, p);
        }, pagesQuery, page -> {
            if (page.has("lastrevid")) {
                pages.put(page.path("title").asString(),
                        new Snapshot.Page(page.path("pageid").asLong(), page.path("lastrevid").asLong()));
            }
        }, "pages");

        Map<String, String> tz = new LinkedHashMap<>();
        tz.put("action", "query");
        tz.put("prop", "info");
        tz.put("redirects", "1");
        tz.put("titles", Timezones.MODULE_TITLE);
        JsonNode page = client.live(LiquipediaClient.COMMONS_API, tz).path("query").path("pages").path(0);
        requests[0]++;
        if (!page.has("lastrevid")) {
            throw new IllegalStateException("No " + Timezones.MODULE_TITLE + " on the commons wiki");
        }
        Snapshot.Page timezones = new Snapshot.Page(page.path("pageid").asLong(), page.path("lastrevid").asLong());

        SortedMap<String, List<String>> events = new TreeMap<>();
        cats.forEach((title, set) -> {
            List<String> sorted = new ArrayList<>(new HashSet<>(set));
            sorted.sort(String::compareTo);  // never iterate a hash set into output
            events.put(title, List.copyOf(sorted));
        });
        return new Result(events, pages, timezones, requests[0]);
    }
}
