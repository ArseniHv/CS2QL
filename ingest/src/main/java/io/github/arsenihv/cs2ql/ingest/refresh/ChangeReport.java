package io.github.arsenihv.cs2ql.ingest.refresh;

import io.github.arsenihv.cs2ql.ingest.load.Dataset;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord;
import io.github.arsenihv.cs2ql.ingest.strength.Calibration;
import io.github.arsenihv.cs2ql.ingest.strength.Elo;
import java.io.PrintStream;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.UnaryOperator;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What a refresh changed against the current default version: series added, removed and changed (with the fields
 * that differ), series that differ only by a rename, rejection counts, headline numbers and Elo calibration on the
 * new months. It says stop when more than {@link #STOP_SHARE} of the previously accepted series changed or
 * vanished, which usually means a site-wide template change broke the parser.
 */
public final class ChangeReport {

    /** Above this share of changed or vanished series, the refresh stops for a look. */
    public static final double STOP_SHARE = 0.01;
    static final int EXAMPLES = 10;
    static final List<String> FIELDS = List.of("date", "event", "format", "teams", "score", "winner", "maps");

    /** No renames: titles stay as they are. */
    public static final UnaryOperator<String> SAME = UnaryOperator.identity();

    /** Map 1 winner's series wins and deciders, both over BO3s. */
    public record Headline(int bo3, int map1WinnerWon, int deciders) {

        String text() {
            return bo3 == 0 ? "no BO3s" : String.format("BO3 %,d: map 1 winner won %.2f%%, deciders %.2f%%", bo3,
                    100.0 * map1WinnerWon / bo3, 100.0 * deciders / bo3);
        }
    }

    /**
     * {@code renamed} are the series that differ only by a team or event rename, and {@code renames} counts the
     * series each rename touches. Renames are what a refresh is meant to apply, so they don't count toward the
     * stop share.
     */
    public record Report(String oldSchema, int oldSeries, int newSeries, List<String> added, List<String> removed,
                         Map<String, List<String>> changed, SortedMap<String, Integer> changedByField,
                         List<String> renamed, SortedMap<String, Integer> renames,
                         SortedMap<String, Integer> oldRejected, SortedMap<String, Integer> newRejected,
                         Headline oldHeadline, Headline newHeadline, LocalDate oldTo, Calibration.Summary newMonths) {

        /** Previously accepted series that changed or vanished, as a share of them. Renames don't count. */
        public double changedShare() {
            return oldSeries == 0 ? 0 : (double) (changed.size() + removed.size()) / oldSeries;
        }

        public boolean stop() {
            return changedShare() > STOP_SHARE;
        }
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private ChangeReport() {
    }

    /**
     * Compares {@code fresh} with the version in {@code oldSchema}. {@code pageTitles} maps old page titles to
     * current ones by the move log, so a loose match on a moved page (its id starts with the page title) is matched,
     * not removed and added, and a moved event counts as renamed. {@code teamTitles} maps old team titles to current
     * ones by the checked redirects.
     */
    public static Report compare(Connection c, String oldSchema, Dataset fresh, UnaryOperator<String> pageTitles,
                                 UnaryOperator<String> teamTitles) throws SQLException {
        Map<String, OldSeries> old = readOld(c, oldSchema, pageTitles);
        Map<String, Map<String, String>> neu = new LinkedHashMap<>();
        for (SeriesRecord s : fresh.orderedSeries()) {
            neu.put(s.sourceId(), fields(s));
        }
        List<String> added = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        Map<String, List<String>> changed = new LinkedHashMap<>();
        SortedMap<String, Integer> byField = new TreeMap<>();
        List<String> renamed = new ArrayList<>();
        SortedMap<String, Integer> renames = new TreeMap<>();
        for (Map.Entry<String, OldSeries> e : old.entrySet()) {
            Map<String, String> now = neu.get(e.getKey());
            if (now == null) {
                removed.add(e.getKey());
                continue;
            }
            OldSeries o = e.getValue();
            if (o.fields(SAME, SAME).equals(now)) {
                continue;
            }
            Map<String, String> moved = o.fields(teamTitles, pageTitles);
            if (moved.equals(now)) {
                renamed.add(e.getKey());
                o.renames(teamTitles, pageTitles).forEach(r -> renames.merge(r, 1, Integer::sum));
                continue;
            }
            List<String> diff = new ArrayList<>();
            for (String f : FIELDS) {
                if (!moved.get(f).equals(now.get(f))) {
                    diff.add(f + ": " + moved.get(f) + " -> " + now.get(f));
                    byField.merge(f, 1, Integer::sum);
                }
            }
            changed.put(e.getKey(), diff);
        }
        for (String id : neu.keySet()) {
            if (!old.containsKey(id)) {
                added.add(id);
            }
        }

        SortedMap<String, Integer> oldRejected = new TreeMap<>();
        LocalDate oldTo;
        try (Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT row_counts::text, capabilities::text FROM " + oldSchema
                     + ".dataset_versions")) {
            rs.next();
            JsonNode rejected = JSON.readTree(rs.getString(1)).path("rejected");
            for (Map.Entry<String, JsonNode> e : rejected.properties()) {
                oldRejected.put(e.getKey(), e.getValue().asInt());
            }
            oldTo = LocalDate.parse(JSON.readTree(rs.getString(2)).path("coverage").path("to").asString());
        }
        Headline oldHeadline;
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT count(*), "
                + "count(*) FILTER (WHERE m.winner_id = s.winner_id), count(*) FILTER (WHERE s.maps_a + s.maps_b = 3) "
                + "FROM " + oldSchema + ".series s JOIN " + oldSchema + ".maps m ON m.series_id = s.id AND m.number = 1 "
                + "WHERE s.format = 'bo3'")) {
            rs.next();
            oldHeadline = new Headline(rs.getInt(1), rs.getInt(2), rs.getInt(3));
        }

        Map<String, String> tiers = new HashMap<>();  // lookups only; a series may have no event
        fresh.events().forEach((title, e) -> tiers.put(title, e.tier()));
        List<Elo.Prediction> recent = new ArrayList<>();
        for (Elo.Prediction p : Elo.compute(fresh.orderedSeries(), tiers, Elo.Params.DEFAULT).predictions()) {
            if (p.established() && p.date().isAfter(oldTo)) {
                recent.add(p);
            }
        }
        return new Report(oldSchema, old.size(), neu.size(), added, removed, changed, byField, renamed, renames,
                oldRejected, new TreeMap<>(fresh.rejected()), oldHeadline, headline(fresh.series()), oldTo,
                Calibration.of(recent));
    }

    static Headline headline(List<SeriesRecord> series) {
        int bo3 = 0;
        int won = 0;
        int deciders = 0;
        for (SeriesRecord s : series) {
            if (!s.format().equals("bo3")) {
                continue;
            }
            bo3++;
            if (s.maps().get(0).winner().equals(s.winner())) {
                won++;
            }
            if (s.mapsA() + s.mapsB() == 3) {
                deciders++;
            }
        }
        return new Headline(bo3, won, deciders);
    }

    /** One map of a series, as compared. */
    record MapFields(String name, boolean played, Integer roundsA, Integer roundsB, String winner) {
    }

    /** One series of the old version as stored, so its fields can be written with or without renames. */
    record OldSeries(String date, String event, String format, String teamA, String teamB, int mapsA, int mapsB,
                     String winner, List<MapFields> maps) {

        Map<String, String> fields(UnaryOperator<String> teams, UnaryOperator<String> events) {
            List<MapFields> renamedMaps = new ArrayList<>();
            for (MapFields m : maps) {
                renamedMaps.add(new MapFields(m.name(), m.played(), m.roundsA(), m.roundsB(),
                        m.winner() == null ? null : teams.apply(m.winner())));
            }
            return ChangeReport.fields(date, event == null ? null : events.apply(event), format, teams.apply(teamA),
                    teams.apply(teamB), mapsA, mapsB, teams.apply(winner), renamedMaps);
        }

        /** The renames that apply to this series, written "team Old -> New" or "event Old -> New". */
        List<String> renames(UnaryOperator<String> teams, UnaryOperator<String> events) {
            List<String> out = new ArrayList<>();
            for (String t : List.of(teamA, teamB)) {
                if (!teams.apply(t).equals(t)) {
                    out.add("team " + t + " -> " + teams.apply(t));
                }
            }
            if (event != null && !events.apply(event).equals(event)) {
                out.add("event " + event + " -> " + events.apply(event));
            }
            return out;
        }
    }

    /** The compared fields of one series, written the same way for the old and the new version. */
    static Map<String, String> fields(SeriesRecord s) {
        List<MapFields> maps = new ArrayList<>();
        for (SeriesRecord.MapRecord m : s.maps()) {
            maps.add(new MapFields(m.name(), m.played(), m.roundsA(), m.roundsB(), m.winner()));
        }
        return fields(s.playedOn().toString(), s.event(), s.format(), s.teamA(), s.teamB(), s.mapsA(), s.mapsB(),
                s.winner(), maps);
    }

    private static Map<String, String> fields(String date, String event, String format, String teamA, String teamB,
                                              int mapsA, int mapsB, String winner, List<MapFields> maps) {
        Map<String, String> f = new LinkedHashMap<>();
        f.put("date", date);
        f.put("event", String.valueOf(event));
        f.put("format", format);
        f.put("teams", teamA + " vs " + teamB);
        f.put("score", mapsA + "-" + mapsB);
        f.put("winner", winner);
        List<String> text = new ArrayList<>();
        for (MapFields m : maps) {
            text.add(m.name() + ":" + (m.played() ? orQ(m.roundsA()) + "-" + orQ(m.roundsB()) + ">" + orQ(m.winner())
                    : "unplayed"));
        }
        f.put("maps", String.join("; ", text));
        return f;
    }

    private static String orQ(Object o) {
        return o == null ? "?" : o.toString();
    }

    private static Map<String, OldSeries> readOld(Connection c, String schema, UnaryOperator<String> pageTitles)
            throws SQLException {
        Map<Long, List<MapFields>> maps = new HashMap<>();
        String mapSql = """
                SELECT m.series_id, m.map_name, m.played, m.score_a, m.score_b, mw.name
                FROM %1$s.maps m LEFT JOIN %1$s.teams mw ON mw.id = m.winner_id
                ORDER BY m.series_id, m.number""".formatted(schema);
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(mapSql)) {
            while (rs.next()) {
                maps.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(new MapFields(rs.getString(2),
                        rs.getBoolean(3), (Integer) rs.getObject(4), (Integer) rs.getObject(5), rs.getString(6)));
            }
        }
        String sql = """
                SELECT s.id, s.source, s.played_on::text, e.name, s.format, ta.name, tb.name, s.maps_a, s.maps_b,
                       tw.name
                FROM %1$s.series s
                JOIN %1$s.teams ta ON ta.id = s.team_a_id
                JOIN %1$s.teams tb ON tb.id = s.team_b_id
                JOIN %1$s.teams tw ON tw.id = s.winner_id
                LEFT JOIN %1$s.events e ON e.id = s.event_id
                ORDER BY s.played_order""".formatted(schema);
        Map<String, OldSeries> out = new LinkedHashMap<>();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                String source = rs.getString(2);
                String id = movedId(source.substring(source.indexOf(':') + 1), pageTitles);
                out.put(id, new OldSeries(rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
                        rs.getString(7), rs.getInt(8), rs.getInt(9), rs.getString(10),
                        maps.getOrDefault(rs.getLong(1), List.of())));
            }
        }
        return out;
    }

    /** Ids of loose matches start with the page title ({@code Page#loose1}, {@code Page#2_M1}); apply its move. */
    static String movedId(String id, UnaryOperator<String> titles) {
        int hash = id.indexOf('#');
        if (hash < 0) {
            return id;
        }
        return titles.apply(id.substring(0, hash)) + id.substring(hash);
    }

    public static void print(Report r, PrintStream out) {
        out.printf("Change report against the default version %s%n", r.oldSchema());
        out.printf("  series: %,d before, %,d now; %,d added, %,d removed, %,d changed, %,d renamed only%n",
                r.oldSeries(), r.newSeries(), r.added().size(), r.removed().size(), r.changed().size(),
                r.renamed().size());
        out.printf("  changed or removed: %.2f%% of the series accepted before (stop above %.0f%%; renames don't"
                + " count)%n", 100 * r.changedShare(), 100 * STOP_SHARE);
        r.changedByField().forEach((f, n) -> out.printf("    %-7s changed in %,d%n", f, n));
        int shown = 0;
        for (Map.Entry<String, List<String>> e : r.changed().entrySet()) {
            if (shown++ == EXAMPLES) {
                break;
            }
            out.println("    e.g. " + e.getKey() + ": " + String.join(" | ", e.getValue()));
        }
        r.removed().stream().limit(EXAMPLES).forEach(id -> out.println("    removed: " + id));
        r.added().stream().limit(EXAMPLES).forEach(id -> out.println("    added: " + id));
        if (!r.renames().isEmpty()) {
            out.println("  renames applied (series touched):");
            r.renames().forEach((rename, n) -> out.printf("    %s (%,d)%n", rename, n));
        }
        out.println("  rejections by reason (before -> now):");
        SortedMap<String, Integer> reasons = new TreeMap<>(r.oldRejected());
        r.newRejected().forEach(reasons::putIfAbsent);
        reasons.keySet().forEach(reason -> out.printf("    %-50s %7d -> %7d%n", reason,
                r.oldRejected().getOrDefault(reason, 0), r.newRejected().getOrDefault(reason, 0)));
        out.println("  headline before: " + r.oldHeadline().text());
        out.println("  headline now:    " + r.newHeadline().text());
        Calibration.Summary cal = r.newMonths();
        if (cal.n() == 0) {
            out.printf("  Elo calibration after %s: no established predictions yet%n", r.oldTo());
        } else {
            out.printf("  Elo calibration after %s: %,d maps, log loss %.4f (coin flip 0.6931), Brier %.4f%n",
                    r.oldTo(), cal.n(), cal.logLoss(), cal.brier());
        }
        if (r.stop()) {
            out.println("  STOP: more than 1% of the series accepted before changed or vanished. Look at the examples"
                    + " before loading; a site-wide template change may have broken the parser.");
        }
    }
}
