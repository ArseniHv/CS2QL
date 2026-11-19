package io.github.arsenihv.cs2ql.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.arsenihv.cs2ql.db.DatasetVersions;
import io.github.arsenihv.cs2ql.ingest.load.Dataset;
import io.github.arsenihv.cs2ql.ingest.load.DatasetLoader;
import io.github.arsenihv.cs2ql.ingest.testing.SyntheticData;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Loading a refreshed version never changes the default version, even before anything was promoted. */
class RefreshCommandTest {

    private static Dataset liquipedia(Dataset d) {
        return new Dataset("liquipedia", d.events(), d.teams(), d.series(), d.strength(), d.rejected(),
                d.capabilities(), d.sources());
    }

    @Test
    void theFirstRefreshKeepsTheUnpromotedDefault() throws Exception {
        try (PostgreSQLContainer pg = new PostgreSQLContainer("postgres:18")) {
            pg.start();
            DatasetLoader loader = new DatasetLoader(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
            Dataset first = liquipedia(SyntheticData.build(3, 60));
            String old = loader.load(first).schema();
            PrintStream quiet = new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);

            RefreshCommand.keepDefault(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword(), quiet);
            loader.load(new Dataset("liquipedia", first.events(), first.teams(), first.series().subList(0, 30),
                    java.util.List.of(), first.rejected(), first.capabilities(), first.sources()));
            try (Connection c = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())) {
                assertEquals(old, DatasetVersions.defaultVersion(DatasetVersions.list(c)));
            }
            // Once something is promoted, it's left alone.
            RefreshCommand.keepDefault(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword(), quiet);
            try (Connection c = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())) {
                assertEquals(1, DatasetVersions.list(c).stream().filter(v -> v.promotedAt() != null).count());
            }
        }
    }
}
