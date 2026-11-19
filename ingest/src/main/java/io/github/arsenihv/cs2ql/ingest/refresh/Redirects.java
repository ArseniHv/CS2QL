package io.github.arsenihv.cs2ql.ingest.refresh;

import io.github.arsenihv.cs2ql.ingest.liquipedia.LiquipediaClient;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.UnaryOperator;
import tools.jackson.databind.JsonNode;

/**
 * Which team titles Liquipedia redirects today. The move log alone can't say: editors also move a page aside and
 * create a new one at the old title (Metizport moved to "HrZJoVo" in February 2024 and is a live team page again),
 * or move a page into an archive title and leave no redirect. So the move log only finds candidates, and a title is
 * mapped to a new one only when the wiki currently redirects it there.
 */
public final class Redirects {

    static final int BATCH = 50;

    private Redirects() {
    }

    /**
     * Team page titles among {@code titles} that the move log would map to another title: the candidates to check.
     * Sorted, so the requests are the same on every run.
     */
    public static List<String> candidates(Collection<String> titles, UnaryOperator<String> moves) {
        return titles.stream().filter(t -> !moves.apply(t).equals(t)).distinct().sorted().toList();
    }

    /** Asks the wiki, live, which of {@code titles} are redirects now; returns each one's target. */
    public static SortedMap<String, String> check(LiquipediaClient client, List<String> titles) {
        SortedMap<String, String> out = new TreeMap<>();
        for (int i = 0; i < titles.size(); i += BATCH) {
            List<String> chunk = titles.subList(i, Math.min(i + BATCH, titles.size()));
            Map<String, String> q = new LinkedHashMap<>();
            q.put("action", "query");
            q.put("prop", "info");
            q.put("redirects", "1");
            q.put("titles", String.join("|", chunk));
            JsonNode query = client.live(LiquipediaClient.CS_API, q).path("query");
            Map<String, String> normalized = new LinkedHashMap<>();
            for (JsonNode n : query.path("normalized")) {
                normalized.put(n.path("to").asString(), n.path("from").asString());
            }
            for (JsonNode r : query.path("redirects")) {
                String from = r.path("from").asString();
                String asked = normalized.getOrDefault(from, from);
                String to = r.path("to").asString();
                if (!to.equals(asked)) {
                    out.put(asked, to);
                }
            }
        }
        return out;
    }

    /** The team title map of a snapshot: a redirected title becomes its target, every other title stays. */
    public static UnaryOperator<String> resolver(Map<String, String> redirects) {
        return t -> redirects.getOrDefault(t, t);
    }
}
