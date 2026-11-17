package io.github.arsenihv.cs2ql.db;

import java.util.regex.Pattern;
import org.flywaydb.core.Flyway;

/**
 * Applies the CS2QL schema migrations ({@code db/migration/V*.sql}) to one dataset version.
 *
 * <p>Each dataset version lives in its own PostgreSQL schema, so a query only needs the right
 * {@code search_path}, never a version filter. Flyway creates the schema if it's missing and records applied
 * migrations in that schema's own history table.
 */
public final class Migrations {

    /** Lower-case PostgreSQL identifier, safe to put in a search path without quoting. */
    private static final Pattern SCHEMA_NAME = Pattern.compile("[a-z][a-z0-9_]{0,62}");

    private Migrations() {
    }

    /**
     * Migrates the given schema to the latest version.
     *
     * @return how many migrations ran: 0 if the schema was already up to date
     * @throws IllegalArgumentException if {@code schema} isn't a plain lower-case identifier
     */
    public static int migrate(String jdbcUrl, String user, String password, String schema) {
        requireSchemaName(schema);
        return Flyway.configure()
                .dataSource(jdbcUrl, user, password)
                .schemas(schema)
                .locations("classpath:db/migration")
                .load()
                .migrate()
                .migrationsExecuted;
    }

    static void requireSchemaName(String schema) {
        if (schema == null || !SCHEMA_NAME.matcher(schema).matches()) {
            throw new IllegalArgumentException(
                    "Schema name must be a lower-case identifier (letters, digits, _), got: " + schema);
        }
    }
}
