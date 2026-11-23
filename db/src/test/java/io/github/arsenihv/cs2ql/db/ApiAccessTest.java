package io.github.arsenihv.cs2ql.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The API role can read datasets and add permalinks, and nothing else. */
class ApiAccessTest {

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18");
    private static final String PASSWORD = "it's a test";

    @BeforeAll
    static void start() throws SQLException {
        POSTGRES.start();
        Migrations.migrate(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword(), "lp_000000000001");
        assertEquals(2, ApiAccess.migrateApp(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        try (Connection c = owner()) {
            assertFalse(ApiAccess.ensureRole(c, "cs2ql_api", null));  // no password: not created
            assertTrue(ApiAccess.ensureRole(c, "cs2ql_api", PASSWORD));
            assertTrue(ApiAccess.ensureRole(c, "cs2ql_api", null));  // exists now
            assertEquals(List.of("lp_000000000001"), ApiAccess.grant(c, "cs2ql_api"));
        }
    }

    @AfterAll
    static void stop() {
        POSTGRES.stop();
    }

    private static Connection owner() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static Connection api() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), "cs2ql_api", PASSWORD);
    }

    @Test
    void readsDatasetsAndAddsPermalinks() throws SQLException {
        try (Connection c = api(); Statement s = c.createStatement()) {
            try (ResultSet rs = s.executeQuery("SELECT count(*) FROM lp_000000000001.series")) {
                assertTrue(rs.next());
            }
            try (ResultSet rs = s.executeQuery("SELECT count(*) FROM lp_000000000001.team_series")) {
                assertTrue(rs.next());
            }
            assertEquals(1, s.executeUpdate("INSERT INTO cs2ql_app.permalinks (query_hash, dataset, query_text) "
                    + "VALUES (repeat('a', 64), 'lp_000000000001', 'series measure count')"));
            try (ResultSet rs = s.executeQuery("SHOW statement_timeout")) {
                assertTrue(rs.next());
                assertEquals(ApiAccess.ROLE_TIMEOUT, rs.getString(1));
            }
        }
    }

    @Test
    void cannotWriteDataOrChangeTheSchema() throws SQLException {
        try (Connection c = api(); Statement s = c.createStatement()) {
            assertThrows(SQLException.class, () -> s.execute("DELETE FROM lp_000000000001.series"));
            assertThrows(SQLException.class, () -> s.execute("CREATE TABLE lp_000000000001.x (i int)"));
            assertThrows(SQLException.class, () -> s.execute("CREATE TABLE public.x (i int)"));
            assertThrows(SQLException.class, () -> s.execute("DELETE FROM cs2ql_app.permalinks"));
            assertThrows(SQLException.class, () -> s.execute("UPDATE cs2ql_app.permalinks SET query_text = ''"));
            // Usage counts can be added to, never deleted.
            s.execute("INSERT INTO cs2ql_app.visitors_daily (day, visitors) VALUES (DATE '2026-01-01', 1) "
                    + "ON CONFLICT (day) DO UPDATE SET visitors = cs2ql_app.visitors_daily.visitors + 1");
            assertThrows(SQLException.class, () -> s.execute("DELETE FROM cs2ql_app.usage_daily"));
            assertThrows(SQLException.class, () -> s.execute("DELETE FROM cs2ql_app.visitors_daily"));
        }
    }

    @Test
    void rejectsUnsafeRoleNames() {
        assertThrows(IllegalArgumentException.class, () -> ApiAccess.requireRole("api; DROP TABLE x"));
    }
}
