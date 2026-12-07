package io.github.arsenihv.cs2ql.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.flywaydb.core.Flyway;

/**
 * The web app's schema and its database role (Milestone 7).
 *
 * <p>The API connects as its own role, never as the owner. That role can read every dataset version and can read
 * and add permalinks, nothing else: no DDL, no writes to data, and a statement timeout and connection limit set on
 * the role itself. The API also runs each query in a read-only transaction with its own, shorter timeout; the role
 * settings are the backstop if that code is ever wrong.
 */
public final class ApiAccess {

    public static final String APP_SCHEMA = "cs2ql_app";
    public static final String DEFAULT_ROLE = "cs2ql_api";

    /** Backstops for the role. The API's own per-query timeout is lower (docs/api.md). */
    static final String ROLE_TIMEOUT = "20s";
    static final int CONNECTION_LIMIT = 20;

    private static final Pattern ROLE = Pattern.compile("[a-z][a-z0-9_]{0,62}");

    private ApiAccess() {
    }

    /** Applies the app migrations ({@code db/app/V*.sql}) to {@link #APP_SCHEMA}. Returns how many ran. */
    public static int migrateApp(String jdbcUrl, String user, String password) {
        return Flyway.configure()
                .dataSource(jdbcUrl, user, password)
                .schemas(APP_SCHEMA)
                .locations("classpath:db/app")
                .load()
                .migrate()
                .migrationsExecuted;
    }

    /**
     * Creates the role if it's missing (with {@code password}; null or blank skips creation) and sets its limits.
     * Returns false if the role doesn't exist and wasn't created, so there is nothing to grant to.
     */
    public static boolean ensureRole(Connection c, String role, String password) throws SQLException {
        requireRole(role);
        boolean exists = roleExists(c, role);
        try (Statement s = c.createStatement()) {
            if (!exists) {
                if (password == null || password.isBlank()) {
                    return false;
                }
                // CREATE ROLE takes no bind parameters, so the password goes in as a quoted literal.
                s.execute("CREATE ROLE " + role + " LOGIN PASSWORD '" + password.replace("'", "''") + "'");
            }
            s.execute("ALTER ROLE " + role + " CONNECTION LIMIT " + CONNECTION_LIMIT);
            removePowers(c, s, role);
            s.execute("ALTER ROLE " + role + " SET statement_timeout = '" + ROLE_TIMEOUT + "'");
            s.execute("ALTER ROLE " + role + " SET idle_in_transaction_session_timeout = '30s'");
        }
        return true;
    }

    /**
     * Takes away the powers the API role must never have, touching only the ones that are set. Since PostgreSQL 16
     * only a superuser may change the SUPERUSER attribute at all, even to turn it off, and a managed database's
     * owner (Neon) isn't one: an unconditional {@code NOSUPERUSER} fails there.
     */
    private static void removePowers(Connection c, Statement s, String role) throws SQLException {
        boolean superuser;
        boolean createdb;
        boolean createrole;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT rolsuper, rolcreatedb, rolcreaterole FROM pg_roles WHERE rolname = ?")) {
            ps.setString(1, role);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                superuser = rs.getBoolean(1);
                createdb = rs.getBoolean(2);
                createrole = rs.getBoolean(3);
            }
        }
        if (superuser) {
            try {
                s.execute("ALTER ROLE " + role + " NOSUPERUSER");
            } catch (SQLException e) {
                throw new SQLException(role + " is a superuser, and only a superuser can change that: run ALTER ROLE "
                        + role + " NOSUPERUSER as one", e);
            }
        }
        if (createdb) {
            s.execute("ALTER ROLE " + role + " NOCREATEDB");
        }
        if (createrole) {
            s.execute("ALTER ROLE " + role + " NOCREATEROLE");
        }
    }

    /**
     * Grants the role read access to every dataset version, and read and insert on the app schema's permalinks.
     * Idempotent; run after each load and migration. Returns the dataset schemas granted.
     */
    public static List<String> grant(Connection c, String role) throws SQLException {
        requireRole(role);
        List<String> schemas = new ArrayList<>();
        try (Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("""
                     SELECT table_schema FROM information_schema.tables
                     WHERE table_name = 'dataset_versions' ORDER BY table_schema""")) {
            while (rs.next()) {
                schemas.add(rs.getString(1));
            }
        }
        for (String schema : schemas) {
            grantDataset(c, role, schema);
        }
        try (Statement s = c.createStatement()) {
            s.execute("GRANT USAGE ON SCHEMA " + APP_SCHEMA + " TO " + role);
            s.execute("GRANT SELECT, INSERT ON " + APP_SCHEMA + ".permalinks TO " + role);
            // Usage counts are upserts: INSERT ... ON CONFLICT DO UPDATE needs SELECT and UPDATE too.
            s.execute("GRANT SELECT, INSERT, UPDATE ON " + APP_SCHEMA + ".usage_daily, " + APP_SCHEMA
                    + ".visitors_daily TO " + role);
        }
        return schemas;
    }

    /** Grants one dataset schema if the role exists, and says whether it did. The loader calls it after a load. */
    public static boolean grantSchema(Connection c, String role, String schema) throws SQLException {
        requireRole(role);
        if (!roleExists(c, role)) {
            return false;
        }
        grantDataset(c, role, schema);
        return true;
    }

    private static void grantDataset(Connection c, String role, String schema) throws SQLException {
        Migrations.requireSchemaName(schema);
        try (Statement s = c.createStatement()) {
            s.execute("GRANT USAGE ON SCHEMA " + schema + " TO " + role);
            s.execute("GRANT SELECT ON ALL TABLES IN SCHEMA " + schema + " TO " + role);  // views too
        }
    }

    private static boolean roleExists(Connection c, String role) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM pg_roles WHERE rolname = ?")) {
            ps.setString(1, role);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    static void requireRole(String role) {
        if (role == null || !ROLE.matcher(role).matches()) {
            throw new IllegalArgumentException("Role name must be a lower-case identifier, got: " + role);
        }
    }
}
