package io.github.arsenihv.cs2ql.ingest.liquipedia;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;

/**
 * Lists CS2 events and the pages holding their matches, from categories only.
 *
 * <ul>
 *   <li>Events are members of Category:CS2 Tournaments. Tier, LAN/online and status are categories on them.
 *   <li>Pages with match data are members of the hidden Category:Pages storing into original match table. Each is
 *       owned by the finished event whose title is its longest prefix (the event page or a subpage like /Stage 2).
 * </ul>
 */
public final class EventCatalog {

    static final List<String> TIERS = List.of("S-Tier", "A-Tier", "B-Tier", "C-Tier", "Weekly", "Monthly", "Showmatch");
    public static final String MATCH_CATEGORY = "Category:Pages storing into original match table";
    static final List<String> OTHER = List.of("Qualifier", "Offline", "Online", "Finished", "Upcoming");

    /** One event as the categories describe it. */
    public record Event(String title, String tier, Boolean lan, boolean finished, boolean qualifier) {
    }

    private final Map<String, Event> events;
    private final Map<String, String> ownerOfPage;

    private EventCatalog(Map<String, Event> events, Map<String, String> ownerOfPage) {
        this.events = events;
        this.ownerOfPage = ownerOfPage;
    }

    /** Lists events and match pages through the request cache (the legacy offline build). */
    public static EventCatalog load(LiquipediaClient client) {
        Map<String, Set<String>> cats = new TreeMap<>();
        paged(client::get, eventsQuery(), page -> addCategories(cats, page), "pages");

        List<String> matchPages = new ArrayList<>();
        Map<String, String> pagesQuery = new LinkedHashMap<>();
        pagesQuery.put("action", "query");
        pagesQuery.put("list", "categorymembers");
        pagesQuery.put("cmtitle", MATCH_CATEGORY);
        pagesQuery.put("cmnamespace", "0");
        pagesQuery.put("cmlimit", "500");
        pagesQuery.put("cmprop", "title");
        paged(client::get, pagesQuery, page -> matchPages.add(page.path("title").asString()), "categorymembers");
        return of(cats, matchPages);
    }

    /** The query listing CS2 events with the categories that give their tier, LAN status and state. */
    public static Map<String, String> eventsQuery() {
        List<String> categories = new ArrayList<>();
        for (String c : TIERS) {
            categories.add("Category:" + c + " Tournaments");
        }
        for (String c : OTHER) {
            categories.add("Category:" + c + " Tournaments");
        }
        Map<String, String> eventsQuery = new LinkedHashMap<>();
        eventsQuery.put("action", "query");
        eventsQuery.put("generator", "categorymembers");
        eventsQuery.put("gcmtitle", "Category:CS2 Tournaments");
        eventsQuery.put("gcmnamespace", "0");
        eventsQuery.put("gcmlimit", "500");
        eventsQuery.put("prop", "categories");
        eventsQuery.put("clcategories", String.join("|", categories));
        eventsQuery.put("cllimit", "max");
        return eventsQuery;
    }

    /** Adds one listed event page's categories, shortened to the names in {@link #TIERS} and {@link #OTHER}. */
    public static void addCategories(Map<String, Set<String>> cats, JsonNode page) {
        Set<String> set = cats.computeIfAbsent(page.path("title").asString(), k -> new HashSet<>());
        for (JsonNode c : page.path("categories")) {
            set.add(c.path("title").asString().replace("Category:", "").replace(" Tournaments", ""));
        }
    }

    /**
     * A catalog from listed events (title to shortened categories) and match pages: what {@link #load} reads, or
     * what a refresh snapshot recorded.
     */
    public static EventCatalog of(Map<String, ? extends Collection<String>> cats, Collection<String> matchPages) {
        Map<String, Event> events = new TreeMap<>();
        for (Map.Entry<String, ? extends Collection<String>> e : cats.entrySet()) {
            Set<String> c = new HashSet<>(e.getValue());
            String tier = TIERS.stream().filter(c::contains).findFirst().orElse(null);
            Boolean lan = c.contains("Offline") ? Boolean.TRUE : c.contains("Online") ? Boolean.FALSE : null;
            events.put(e.getKey(), new Event(e.getKey(), tier, lan, c.contains("Finished"), c.contains("Qualifier")));
        }

        List<String> finished = events.values().stream().filter(Event::finished).map(Event::title)
                .sorted(Comparator.comparingInt(String::length).reversed()).toList();
        Map<String, String> owner = new TreeMap<>();
        for (String page : matchPages) {
            for (String title : finished) {
                if (page.equals(title) || page.startsWith(title + "/")) {
                    owner.put(page, title);
                    break;
                }
            }
        }
        return new EventCatalog(events, owner);
    }

    /** Follows MediaWiki continuation, feeding every item of {@code listKey} to {@code sink}. */
    public static void paged(Function<Map<String, String>, JsonNode> api, Map<String, String> query, Consumer<JsonNode> sink,
                             String listKey) {
        Map<String, String> cont = Map.of();
        while (true) {
            Map<String, String> params = new LinkedHashMap<>(query);
            params.putAll(cont);
            JsonNode d = api.apply(params);
            for (JsonNode item : d.path("query").path(listKey)) {
                sink.accept(item);
            }
            JsonNode next = d.get("continue");
            if (next == null) {
                return;
            }
            Map<String, String> c = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> e : next.properties()) {
                c.put(e.getKey(), e.getValue().asString());
            }
            cont = c;
        }
    }

    public Map<String, Event> events() {
        return events;
    }

    /** Match pages owned by finished events, sorted the way the research client sorted them. */
    public List<String> matchPages() {
        return List.copyOf(new TreeSet<>(ownerOfPage.keySet()));
    }

    public Event eventOf(String page) {
        String owner = ownerOfPage.get(page);
        return owner == null ? null : events.get(owner);
    }
}
