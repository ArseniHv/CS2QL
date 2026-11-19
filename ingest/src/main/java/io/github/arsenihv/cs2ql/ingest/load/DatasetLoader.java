package io.github.arsenihv.cs2ql.ingest.load;

import io.github.arsenihv.cs2ql.db.Migrations;
import io.github.arsenihv.cs2ql.ingest.load.Dataset.Alias;
import io.github.arsenihv.cs2ql.ingest.load.Dataset.EventInfo;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord.MapRecord;
import java.sql.Connection;
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/** Writes a {@link Dataset} into its own PostgreSQL schema, in one transaction. */
public final class DatasetLoader {

    /** What happened: the schema name, and whether it was loaded now or already there with the same hash. */
    public record Result(String schema, String hash, boolean alreadyLoaded) {
    }

    private final String url;
    private final String user;
    private final String password;
    private final JsonMapper json = JsonMapper.builder().build();

    public DatasetLoader(String url, String user, String password) {
        this.url = url;
        this.user = user;
        this.password = password;
    }

    public Result load(Dataset d) throws SQLException {
        String hash = d.hash();
        String schema = d.schemaName();
        try (Connection c = DriverManager.getConnection(url, user, password)) {
            if (alreadyLoaded(c, schema, hash)) {
                return new Result(schema, hash, true);
            }
        }
        Migrations.migrate(url, user, password, schema);
        try (Connection c = DriverManager.getConnection(url, user, password)) {
            c.setAutoCommit(false);
            try (Statement s = c.createStatement()) {
                s.execute("SET search_path TO " + schema);  // schema is a checked identifier (see Migrations)
            }
            Map<String, Integer> teamIds = insertTeams(c, d);
            Map<String, Integer> eventIds = insertEvents(c, d);
            Map<String, Integer> seriesIds = insertSeries(c, d, teamIds, eventIds);
            insertStrength(c, d, teamIds, seriesIds);
            insertVersion(c, d, schema, hash);
            try (Statement s = c.createStatement()) {
                s.execute("REFRESH MATERIALIZED VIEW team_series");  // V2: computed once per version
            }
            // The API's role (if this database has one) can read the new version at once.
            io.github.arsenihv.cs2ql.db.ApiAccess.grantSchema(c, io.github.arsenihv.cs2ql.db.ApiAccess.DEFAULT_ROLE,
                    schema);
            c.commit();
        }
        return new Result(schema, hash, false);
    }

    private static boolean alreadyLoaded(Connection c, String schema, String hash) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT 1 FROM information_schema.tables WHERE table_schema = ? AND table_name = 'dataset_versions'")) {
            ps.setString(1, schema);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return false;
                }
            }
        }
        try (Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT hash FROM " + schema + ".dataset_versions")) {
            if (rs.next() && rs.getString(1).equals(hash)) {
                return true;
            }
        }
        throw new IllegalStateException("Schema " + schema + " exists with different content. Drop it first.");
    }

    private static Map<String, Integer> insertTeams(Connection c, Dataset d) throws SQLException {
        Map<String, Integer> ids = new HashMap<>();
        try (PreparedStatement team = c.prepareStatement("INSERT INTO teams (id, name) VALUES (?, ?)");
             PreparedStatement alias = c.prepareStatement(
                     "INSERT INTO team_aliases (team_id, alias, valid_from, valid_to) VALUES (?, ?, ?, ?)")) {
            int id = 0;
            for (Map.Entry<String, List<Alias>> e : d.teams().entrySet()) {
                ids.put(e.getKey(), ++id);
                team.setInt(1, id);
                team.setString(2, e.getKey());
                team.addBatch();
                for (Alias a : e.getValue()) {
                    alias.setInt(1, id);
                    alias.setString(2, a.alias());
                    alias.setDate(3, Date.valueOf(a.from()));
                    alias.setDate(4, Date.valueOf(a.to()));
                    alias.addBatch();
                }
            }
            team.executeBatch();
            alias.executeBatch();
        }
        return ids;
    }

    private static Map<String, Integer> insertEvents(Connection c, Dataset d) throws SQLException {
        Map<String, LocalDate[]> range = new HashMap<>();
        for (SeriesRecord s : d.series()) {
            range.merge(s.event(), new LocalDate[] {s.playedOn(), s.playedOn()}, (x, y) -> new LocalDate[] {
                    x[0].isBefore(y[0]) ? x[0] : y[0], x[1].isAfter(y[1]) ? x[1] : y[1]});
        }
        Map<String, Integer> ids = new HashMap<>();
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO events (id, name, tier, is_lan, start_date, end_date) VALUES (?, ?, ?, ?, ?, ?)")) {
            int id = 0;
            for (Map.Entry<String, EventInfo> e : d.events().entrySet()) {
                ids.put(e.getKey(), ++id);
                LocalDate[] r = range.get(e.getKey());
                ps.setInt(1, id);
                ps.setString(2, e.getKey());
                ps.setString(3, e.getValue().tier());
                if (e.getValue().lan() == null) {
                    ps.setNull(4, Types.BOOLEAN);
                } else {
                    ps.setBoolean(4, e.getValue().lan());
                }
                ps.setObject(5, r == null ? null : Date.valueOf(r[0]), Types.DATE);
                ps.setObject(6, r == null ? null : Date.valueOf(r[1]), Types.DATE);
                ps.addBatch();
            }
            ps.executeBatch();
        }
        return ids;
    }

    private static Map<String, Integer> insertSeries(Connection c, Dataset d, Map<String, Integer> teams,
                                                     Map<String, Integer> events) throws SQLException {
        Map<String, Integer> ids = new HashMap<>();
        try (PreparedStatement series = c.prepareStatement("""
                     INSERT INTO series (id, event_id, format, played_on, played_order, team_a_id, team_b_id,
                                         maps_a, maps_b, winner_id, source)
                     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""");
             PreparedStatement maps = c.prepareStatement("""
                     INSERT INTO maps (series_id, number, map_name, played, picker_team_id, is_decider, winner_id,
                                       score_a, score_b)
                     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""");
             PreparedStatement veto = c.prepareStatement(
                     "INSERT INTO veto_steps (series_id, step, team_id, action, map_name) VALUES (?, ?, ?, ?, ?)")) {
            int id = 0;
            for (SeriesRecord s : d.orderedSeries()) {
                id++;
                ids.put(s.sourceId(), id);
                series.setInt(1, id);
                series.setObject(2, s.event() == null ? null : events.get(s.event()), Types.INTEGER);
                series.setString(3, s.format());
                series.setDate(4, Date.valueOf(s.playedOn()));
                series.setInt(5, id);
                series.setInt(6, teams.get(s.teamA()));
                series.setInt(7, teams.get(s.teamB()));
                series.setInt(8, s.mapsA());
                series.setInt(9, s.mapsB());
                series.setInt(10, teams.get(s.winner()));
                series.setString(11, d.source() + ":" + s.sourceId());
                series.addBatch();
                for (MapRecord m : s.maps()) {
                    maps.setInt(1, id);
                    maps.setInt(2, m.number());
                    maps.setString(3, m.name());
                    maps.setBoolean(4, m.played());
                    maps.setObject(5, m.picker() == null ? null : teams.get(m.picker()), Types.INTEGER);
                    maps.setBoolean(6, m.decider());
                    maps.setObject(7, m.winner() == null ? null : teams.get(m.winner()), Types.INTEGER);
                    maps.setObject(8, m.roundsA(), Types.INTEGER);
                    maps.setObject(9, m.roundsB(), Types.INTEGER);
                    maps.addBatch();
                }
                for (SeriesRecord.VetoStep v : s.veto()) {
                    veto.setInt(1, id);
                    veto.setInt(2, v.step());
                    veto.setObject(3, v.team() == null ? null : teams.get(v.team()), Types.INTEGER);
                    veto.setString(4, v.action());
                    veto.setString(5, v.map());
                    veto.addBatch();
                }
                if (id % 5_000 == 0) {
                    series.executeBatch();
                    maps.executeBatch();
                    veto.executeBatch();
                }
            }
            series.executeBatch();
            maps.executeBatch();
            veto.executeBatch();
        }
        return ids;
    }

    private static void insertStrength(Connection c, Dataset d, Map<String, Integer> teams,
                                       Map<String, Integer> series) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO team_strength (team_id, series_id, rating_before) VALUES (?, ?, ?)")) {
            int n = 0;
            for (Dataset.Strength s : d.strength()) {
                ps.setInt(1, teams.get(s.team()));
                ps.setInt(2, series.get(s.sourceId()));
                ps.setBigDecimal(3, s.ratingBefore());
                ps.addBatch();
                if (++n % 10_000 == 0) {
                    ps.executeBatch();
                }
            }
            ps.executeBatch();
        }
    }

    private void insertVersion(Connection c, Dataset d, String schema, String hash) throws SQLException {
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("events", d.events().size());
        counts.put("teams", d.teams().size());
        counts.put("series", d.series().size());
        counts.put("maps", d.series().stream().mapToInt(s -> s.maps().size()).sum());
        counts.put("team_strength", d.strength().size());
        counts.put("rejected", d.rejected());
        try (PreparedStatement ps = c.prepareStatement("""
                INSERT INTO dataset_versions (id, created_at, sources, capabilities, row_counts, hash)
                VALUES (?, now(), ?::jsonb, ?::jsonb, ?::jsonb, ?)""")) {
            ps.setString(1, schema);
            ps.setString(2, json.writeValueAsString(d.sources()));
            ps.setString(3, json.writeValueAsString(d.capabilities()));
            ps.setString(4, json.writeValueAsString(counts));
            ps.setString(5, hash);
            ps.executeUpdate();
        }
    }
}
