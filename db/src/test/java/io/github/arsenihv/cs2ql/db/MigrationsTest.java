package io.github.arsenihv.cs2ql.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Runs the migrations on a real PostgreSQL 18 (Testcontainers, never H2). */
class MigrationsTest {

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18");

    @BeforeAll
    static void start() {
        POSTGRES.start();
    }

    @AfterAll
    static void stop() {
        POSTGRES.stop();
    }

    private static int migrate(String schema) {
        return Migrations.migrate(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword(), schema);
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    @Test
    void migratingTwiceAppliesEveryMigrationOnceThenNothing() {
        assertEquals(3, migrate("ds_twice"));  // V1 schema, V2 materialised team_series, V3 promoted_at
        assertEquals(0, migrate("ds_twice"));
    }

    @Test
    void createsEveryTableAndTheTeamSeriesView() throws SQLException {
        migrate("ds_tables");
        Set<String> tables = new TreeSet<>();
        try (Connection c = connect();
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("""
                     SELECT table_name, table_type FROM information_schema.tables
                     WHERE table_schema = 'ds_tables' AND table_name <> 'flyway_schema_history'""")) {
            while (rs.next()) {
                tables.add(rs.getString(1) + ":" + rs.getString(2));
            }
        }
        assertEquals(new TreeSet<>(List.of(
                "dataset_versions:BASE TABLE", "events:BASE TABLE", "maps:BASE TABLE", "series:BASE TABLE",
                "team_aliases:BASE TABLE", "team_series_live:VIEW", "team_strength:BASE TABLE", "teams:BASE TABLE",
                "veto_steps:BASE TABLE")), tables);
    }

    @Test
    void teamSeriesViewGivesOneRowPerTeamWithItsMapSequence() throws SQLException {
        migrate("ds_view");
        List<String> rows = new ArrayList<>();
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute("SET search_path TO ds_view");
            s.execute("INSERT INTO teams (id, name) VALUES (1, 'Alpha'), (2, 'Bravo')");
            s.execute("""
                    INSERT INTO series (id, format, played_on, played_order, team_a_id, team_b_id,
                                        maps_a, maps_b, winner_id, source)
                    VALUES (10, 'bo3', DATE '2025-03-01', 1, 1, 2, 2, 1, 1, 'test')""");
            s.execute("""
                    INSERT INTO maps (series_id, number, map_name, played, picker_team_id, is_decider, winner_id)
                    VALUES (10, 1, 'Mirage', true, 1, false, 1),
                           (10, 2, 'Nuke', true, 2, false, 2),
                           (10, 3, 'Inferno', true, NULL, true, 1),
                           (10, 4, 'Ancient', false, NULL, false, NULL)""");
            s.execute("REFRESH MATERIALIZED VIEW team_series");  // as the loader does after inserting
            try (ResultSet rs = s.executeQuery(
                    "SELECT team_id, opponent_id, won, map_seq, team_seq FROM team_series ORDER BY team_id")) {
                while (rs.next()) {
                    rows.add(rs.getInt(1) + " vs " + rs.getInt(2) + " won=" + rs.getBoolean(3)
                            + " maps=" + rs.getString(4) + " seq=" + rs.getInt(5));
                }
            }
        }
        // The unplayed fourth map must not appear in either team's sequence.
        assertEquals(List.of("1 vs 2 won=true maps=WLW seq=1", "2 vs 1 won=false maps=LWL seq=1"), rows);
    }

    @Test
    void datasetVersionsAreIsolatedFromEachOther() throws SQLException {
        migrate("ds_one");
        migrate("ds_two");
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute("INSERT INTO ds_one.teams (id, name) VALUES (1, 'Alpha')");
            try (ResultSet rs = s.executeQuery("SELECT count(*) FROM ds_two.teams")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1));
            }
        }
    }

    @Test
    void rejectsSchemaNamesThatAreNotPlainIdentifiers() {
        for (String bad : new String[] {"Upper", "1abc", "ds-1", "ds; DROP SCHEMA public", "", null}) {
            assertThrows(IllegalArgumentException.class, () -> Migrations.requireSchemaName(bad), String.valueOf(bad));
        }
    }
}
