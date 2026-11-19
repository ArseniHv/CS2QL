package io.github.arsenihv.cs2ql.engine;

import java.math.BigDecimal;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The matches behind a number: one page of a result's rows with the series they come from (date, event, teams,
 * score and maps), newest first. The rows are the per-row query's, so they're exactly the ones the rate or the
 * average counted. Written as the rows JSON described in docs/result-json.md ("Evidence rows").
 */
public final class Evidence {

    /** Most rows one page may ask for. */
    public static final int MAX_LIMIT = 100;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /**
     * One counted row. {@code team} is the pov team's id (null without a pov role), {@code map} the map number at
     * maps grain when the model has it, {@code hit} the measure of a rate, {@code value} the measure of an average.
     */
    public record Row(long seriesId, Long team, Integer map, Boolean hit, BigDecimal value) {
    }

    private Evidence() {
    }

    /**
     * Rows {@code offset} to {@code offset + limit} of {@code result}, newest series first, as rows JSON.
     *
     * @throws IllegalArgumentException if the page is out of range or the result has errors
     */
    public static String page(Connection c, Result result, int offset, int limit, Duration timeout)
            throws SQLException {
        if (!result.ok()) {
            throw new IllegalArgumentException("A result with errors has no rows");
        }
        if (offset < 0 || limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("offset must be >= 0 and limit between 1 and " + MAX_LIMIT);
        }
        List<Row> all = result.evidence();
        List<Row> page = new ArrayList<>();
        for (int i = all.size() - 1 - offset; i >= 0 && page.size() < limit; i--) {
            page.add(all.get(i));
        }
        Map<Long, ObjectNode> series = series(c, result.dataset(), page, timeout);

        ObjectNode root = JSON.createObjectNode();
        root.put("cs2ql", ResultJson.VERSION);
        root.put("dataset", result.dataset().version());
        root.put("query_hash", result.query().hash());
        root.put("available", result.sql().rows() != null);
        root.put("total", all.size());
        root.put("offset", offset);
        root.put("limit", limit);
        ArrayNode rows = root.putArray("rows");
        for (Row r : page) {
            ObjectNode row = rows.addObject();
            row.put("series_id", r.seriesId());
            if (r.team() == null) {
                row.putNull("team");
            } else {
                row.put("team", result.dataset().teamNames().getOrDefault(r.team().intValue(), "team " + r.team()));
            }
            if (r.map() == null) {
                row.putNull("map");
            } else {
                row.put("map", r.map());
            }
            if (r.hit() == null) {
                row.putNull("hit");
            } else {
                row.put("hit", r.hit());
            }
            if (r.value() == null) {
                row.putNull("value");
            } else {
                row.put("value", Result.round(r.value()));
            }
            row.set("series", series.get(r.seriesId()));
        }
        return JSON.writeValueAsString(root);
    }

    /** The series of one page, read in one query inside the dataset's schema. */
    private static Map<Long, ObjectNode> series(Connection c, Dataset dataset, List<Row> page, Duration timeout)
            throws SQLException {
        Map<Long, ObjectNode> out = new LinkedHashMap<>();
        if (page.isEmpty()) {
            return out;
        }
        boolean autoCommit = c.getAutoCommit();
        c.setAutoCommit(false);
        try {
            try (Statement s = c.createStatement()) {
                s.execute("SET TRANSACTION READ ONLY");
                s.execute("SET LOCAL search_path TO " + dataset.version());  // checked against the schema list
                s.execute("SET LOCAL statement_timeout = " + timeout.toMillis());
            }
            String sql = """
                    SELECT s.id, s.played_on, e.name AS event, e.tier, e.is_lan, s.format,
                           ta.name AS team_a, tb.name AS team_b, s.maps_a, s.maps_b, tw.name AS winner,
                           (SELECT json_agg(json_build_object('number', m.number, 'name', m.map_name,
                                                              'played', m.played, 'winner', mw.name,
                                                              'rounds_a', m.score_a, 'rounds_b', m.score_b)
                                            ORDER BY m.number)
                              FROM maps m LEFT JOIN teams mw ON mw.id = m.winner_id
                             WHERE m.series_id = s.id) AS maps
                    FROM series s
                    JOIN teams ta ON ta.id = s.team_a_id
                    JOIN teams tb ON tb.id = s.team_b_id
                    JOIN teams tw ON tw.id = s.winner_id
                    LEFT JOIN events e ON e.id = s.event_id
                    WHERE s.id = ANY (?)""";
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                Integer[] ids = page.stream().map(r -> (int) r.seriesId()).distinct().toArray(Integer[]::new);
                Array array = c.createArrayOf("integer", ids);
                ps.setArray(1, array);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        ObjectNode node = JSON.createObjectNode();
                        node.put("date", rs.getObject("played_on", LocalDate.class).toString());
                        node.put("event", rs.getString("event"));
                        node.put("tier", rs.getString("tier"));
                        Object lan = rs.getObject("is_lan");
                        if (lan == null) {
                            node.putNull("lan");
                        } else {
                            node.put("lan", (Boolean) lan);
                        }
                        node.put("format", rs.getString("format"));
                        node.put("team_a", rs.getString("team_a"));
                        node.put("team_b", rs.getString("team_b"));
                        node.put("maps_a", rs.getInt("maps_a"));
                        node.put("maps_b", rs.getInt("maps_b"));
                        node.put("winner", rs.getString("winner"));
                        String maps = rs.getString("maps");
                        JsonNode parsed = maps == null ? JSON.createArrayNode() : JSON.readTree(maps);
                        node.set("maps", parsed);
                        out.put(rs.getLong("id"), node);
                    }
                }
                array.free();
            }
        } finally {
            c.rollback();
            c.setAutoCommit(autoCommit);
        }
        return out;
    }
}
