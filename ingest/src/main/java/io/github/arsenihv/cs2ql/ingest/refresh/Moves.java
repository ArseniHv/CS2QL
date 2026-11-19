package io.github.arsenihv.cs2ql.ingest.refresh;

import io.github.arsenihv.cs2ql.ingest.liquipedia.EventCatalog;
import io.github.arsenihv.cs2ql.ingest.liquipedia.LiquipediaClient;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import tools.jackson.databind.JsonNode;

/**
 * Page moves from the move log ({@code list=logevents&letype=move}). Team identity is the team page title, and
 * team-code expansions are cached per code and date, so an old cached expansion still names a team's old title
 * after its page moves. Mapping old titles to current ones keeps that team in one piece.
 */
public final class Moves {

    /** One move in namespace 0: {@code from} became {@code to} at {@code timestamp} (ISO-8601). */
    public record Move(String from, String to, String timestamp) {
    }

    private Moves() {
    }

    /** Reads the move log from {@code since} up to {@code until}, oldest first. About 500 moves per request. */
    public static List<Move> fetch(LiquipediaClient client, String since, String until) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("action", "query");
        query.put("list", "logevents");
        query.put("letype", "move");
        query.put("lenamespace", "0");
        query.put("lestart", since);
        query.put("leend", until);
        query.put("ledir", "newer");
        query.put("lelimit", "500");
        query.put("leprop", "title|details|timestamp");
        List<Move> out = new ArrayList<>();
        EventCatalog.paged(p -> client.live(LiquipediaClient.CS_API, p), query, e -> {
            JsonNode target = e.path("params").get("target_title");
            int ns = e.path("params").path("target_ns").asInt(0);
            if (target != null && ns == 0) {
                out.add(new Move(e.path("title").asString(), target.asString(), e.path("timestamp").asString()));
            }
        }, "logevents");
        return out;
    }

    /**
     * Maps a title to its current one, following chains of moves. Moves are applied oldest first; a move to a title
     * makes that title a live page again, so an earlier move away from it no longer applies (a move and a move
     * back cancel out). Titles that never moved map to themselves.
     */
    public static UnaryOperator<String> resolver(List<Move> moves) {
        Map<String, String> next = new HashMap<>();
        for (Move m : moves) {
            if (m.from().equals(m.to())) {
                continue;
            }
            next.remove(m.to());
            next.put(m.from(), m.to());
        }
        return title -> {
            String t = title;
            Set<String> seen = new HashSet<>();
            while (next.containsKey(t) && seen.add(t)) {
                t = next.get(t);
            }
            return t;
        };
    }
}
