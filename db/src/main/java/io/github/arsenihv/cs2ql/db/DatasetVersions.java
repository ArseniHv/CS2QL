package io.github.arsenihv.cs2ql.db;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The dataset versions in a database and which one is the default for new queries. Shared by the ingest
 * ({@code promote}, the refresh's change report) and the engine (the CLI and the API).
 */
public final class DatasetVersions {

    /** Dataset schemas are a source prefix plus 12 hex digits of the content hash, e.g. lp_9ca9818f5795. */
    public static final Pattern SCHEMA = Pattern.compile("[a-z0-9]+_[0-9a-f]{12}");

    private DatasetVersions() {
    }

    /** A version, when it was loaded and when it was last promoted (null if never, or before migration V3). */
    public record Version(String schema, OffsetDateTime createdAt, OffsetDateTime promotedAt) {
    }

    /** Every dataset version in the database, oldest first. */
    public static List<Version> list(Connection c) throws SQLException {
        List<String> schemas = new ArrayList<>();
        try (Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT schema_name FROM information_schema.schemata ORDER BY 1")) {
            while (rs.next()) {
                if (SCHEMA.matcher(rs.getString(1)).matches()) {
                    schemas.add(rs.getString(1));
                }
            }
        }
        List<Version> out = new ArrayList<>();
        for (String schema : schemas) {
            try (Statement s = c.createStatement();
                 // to_jsonb reads promoted_at without failing on versions that predate migration V3
                 ResultSet rs = s.executeQuery("SELECT created_at, (to_jsonb(d) ->> 'promoted_at')::timestamptz FROM "
                         + schema + ".dataset_versions d")) {
                if (rs.next()) {
                    out.add(new Version(schema, rs.getObject(1, OffsetDateTime.class),
                            rs.getObject(2, OffsetDateTime.class)));
                }
            } catch (SQLException e) {
                // Not a dataset schema after all; skip it.
            }
        }
        out.sort(Comparator.comparing(Version::createdAt).thenComparing(Version::schema));
        return out;
    }

    /**
     * The version promoted most recently ({@code ingest promote}). With none promoted, the newest Liquipedia version,
     * or the newest of any source when there's none.
     */
    public static String defaultVersion(List<Version> versions) {
        Version promoted = null;
        for (Version v : versions) {
            if (v.promotedAt() != null && (promoted == null || !v.promotedAt().isBefore(promoted.promotedAt()))) {
                promoted = v;
            }
        }
        if (promoted != null) {
            return promoted.schema();
        }
        Version newest = null;
        for (Version v : versions) {
            if (v.schema().startsWith("lp_") || newest == null || !newest.schema().startsWith("lp_")) {
                newest = v;
            }
        }
        return newest == null ? null : newest.schema();
    }

    /**
     * Makes {@code schema} the default for new queries by setting its {@code promoted_at}. Permalinks name their own
     * version, so they're unaffected. Rolling back is promoting the previous version again.
     */
    public static void promote(Connection c, String schema) throws SQLException {
        if (!SCHEMA.matcher(schema).matches()) {
            throw new IllegalArgumentException("Not a dataset version: " + schema);
        }
        try (Statement s = c.createStatement()) {
            if (s.executeUpdate("UPDATE " + schema + ".dataset_versions SET promoted_at = now()") != 1) {
                throw new SQLException(schema + " has no dataset_versions row");
            }
        }
    }
}
