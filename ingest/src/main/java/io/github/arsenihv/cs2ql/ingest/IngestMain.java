package io.github.arsenihv.cs2ql.ingest;

import io.github.arsenihv.cs2ql.db.ApiAccess;
import io.github.arsenihv.cs2ql.ingest.crosscheck.KaggleCrossCheck;
import io.github.arsenihv.cs2ql.ingest.crosscheck.KaggleSeries;
import io.github.arsenihv.cs2ql.ingest.liquipedia.HttpTransport;
import io.github.arsenihv.cs2ql.ingest.liquipedia.LiquipediaClient;
import io.github.arsenihv.cs2ql.ingest.liquipedia.LiquipediaIngest;
import io.github.arsenihv.cs2ql.ingest.load.Dataset;
import io.github.arsenihv.cs2ql.ingest.load.DatasetLoader;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord;
import io.github.arsenihv.cs2ql.ingest.prototype.PrototypeIngest;
import io.github.arsenihv.cs2ql.ingest.strength.EloTuning;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Command line: build a dataset version and load it.
 *
 * <pre>
 * gradlew.bat :ingest:run --args="liquipedia [--offline] [--dry-run] [--examples] [--tune-elo]"
 * gradlew.bat :ingest:run --args="prototype [--csv data/map_picks_last6m_top50.csv] [--dry-run]"
 * gradlew.bat :ingest:run --args="crosscheck-kaggle [--csv data/cs2_all_tiers_games.csv]"
 * ./gradlew :ingest:run --args="refresh [--list-only] [--accept-changes] [--snapshot FILE] [--dry-run]"
 * ./gradlew :ingest:run --args="promote lp_1a2b3c4d5e6f"
 * ./gradlew :ingest:run --args="migrate"
 * </pre>
 *
 * <p>Database settings come from CS2QL_DB_URL, CS2QL_DB_USER and CS2QL_DB_PASSWORD, defaulting to the local
 * Docker Compose database. CS2QL_CONTACT overrides the contact in the User-Agent. CS2QL_API_DB_PASSWORD, if set,
 * lets {@code migrate} create the API's database role.
 */
public final class IngestMain {

    private static final String USAGE = """
            usage: ingest liquipedia [--offline] [--dry-run] [--examples] [--tune-elo]
                   ingest prototype [--csv PATH] [--dry-run]
                   ingest crosscheck-kaggle [--csv PATH]
                   ingest refresh [--list-only] [--accept-changes] [--snapshot FILE] [--dry-run]
                          (monthly refresh: live listing, changed revisions, offline build, change report, load)
                   ingest promote VERSION (make a loaded version the default for new queries)
                   ingest migrate        (migrations for every dataset version and the app schema, API role grants)""";

    private IngestMain() {
    }

    public static void main(String[] args) throws Exception {
        // Team and event names include accents and Cyrillic; the Windows console code page would mangle them.
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
        List<String> a = List.of(args);
        String command = a.isEmpty() ? "" : a.get(0);
        Dataset d;
        switch (command) {
            case "liquipedia" -> {
                LiquipediaClient client = new LiquipediaClient(Path.of("data", "liquipedia_cache"), new HttpTransport(),
                        a.contains("--offline"), env("CS2QL_CONTACT", LiquipediaClient.DEFAULT_CONTACT));
                LiquipediaIngest.Report report = LiquipediaIngest.build(client,
                        Path.of("data", "liquipedia_team_expansions.json"));
                d = report.dataset();
                System.out.printf("pages %d, matches parsed %d, network requests %d%n", report.pages(),
                        report.rawMatches(), client.networkRequests());
                print(d);
                System.out.printf("team codes resolved per date %d%n", report.codesResolvedPerDate());
                if (a.contains("--examples")) {
                    report.examples().forEach((reason, ids) -> System.out.println("  e.g. " + reason + ": " + ids));
                }
                if (a.contains("--tune-elo")) {
                    EloTuning.report(d);
                }
            }
            case "prototype" -> {
                int i = a.indexOf("--csv");
                Path csv = i >= 0 && i + 1 < a.size() ? Path.of(a.get(i + 1)) : Path.of("data", "map_picks_last6m_top50.csv");
                PrototypeIngest.Report report = PrototypeIngest.build(csv);
                d = report.dataset();
                System.out.printf("rows %d, matches %d%n", report.rows(), report.matches());
                print(d);
            }
            case "crosscheck-kaggle" -> {
                int i = a.indexOf("--csv");
                Path csv = i >= 0 && i + 1 < a.size() ? Path.of(a.get(i + 1)) : Path.of("data", "cs2_all_tiers_games.csv");
                LiquipediaClient client = new LiquipediaClient(Path.of("data", "liquipedia_cache"), new HttpTransport(),
                        true, env("CS2QL_CONTACT", LiquipediaClient.DEFAULT_CONTACT));
                Dataset lp = LiquipediaIngest.build(client, Path.of("data", "liquipedia_team_expansions.json")).dataset();
                KaggleSeries.Read kaggle = KaggleSeries.read(csv);
                System.out.printf("Liquipedia version %s: %d series%n", lp.schemaName(), lp.series().size());
                KaggleCrossCheck.print(KaggleCrossCheck.run(lp, kaggle.series()), kaggle, System.out);
                return;
            }
            case "migrate" -> {
                migrateAll(env("CS2QL_DB_URL", "jdbc:postgresql://localhost:5432/cs2ql"), env("CS2QL_DB_USER", "cs2ql"),
                        env("CS2QL_DB_PASSWORD", "cs2ql"));
                return;
            }
            case "refresh" -> {
                System.exit(RefreshCommand.run(a, dbUrl(), dbUser(), dbPassword(), System.out));
                return;
            }
            case "promote" -> {
                if (a.size() != 2) {
                    System.err.println(USAGE);
                    System.exit(2);
                }
                try (java.sql.Connection c = java.sql.DriverManager.getConnection(dbUrl(), dbUser(), dbPassword())) {
                    io.github.arsenihv.cs2ql.db.DatasetVersions.promote(c, a.get(1));
                }
                System.out.println("promoted " + a.get(1) + ": the default for new queries. Roll back by promoting the"
                        + " previous version again.");
                return;
            }
            default -> {
                System.err.println(USAGE);
                System.exit(2);
                return;
            }
        }
        if (a.contains("--dry-run")) {
            System.out.println("dry run: nothing loaded");
            return;
        }
        DatasetLoader loader = new DatasetLoader(
                env("CS2QL_DB_URL", "jdbc:postgresql://localhost:5432/cs2ql"),
                env("CS2QL_DB_USER", "cs2ql"),
                env("CS2QL_DB_PASSWORD", "cs2ql"));
        DatasetLoader.Result result = loader.load(d);
        System.out.println((result.alreadyLoaded() ? "already loaded: " : "loaded: ") + result.schema()
                + " (sha256 " + result.hash() + ")");
    }

    static void print(Dataset d) {
        Map<String, Integer> formats = new TreeMap<>();
        for (SeriesRecord s : d.series()) {
            formats.merge(s.format(), 1, Integer::sum);
        }
        int rejected = d.rejected().values().stream().mapToInt(Integer::intValue).sum();
        System.out.printf("accepted series %d %s; rejected %d%n", d.series().size(), formats, rejected);
        d.rejected().entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .forEach(e -> System.out.printf("  rejected: %-50s %7d%n", e.getKey(), e.getValue()));
        System.out.printf("events %d, teams %d, ratings %d%n", d.events().size(), d.teams().size(), d.strength().size());
        System.out.printf("coverage %s, schema %s%n", d.capabilities().get("coverage"), d.schemaName());
    }

    /** Every schema holding a dataset version gets the migrations it lacks (V2 materialises team_series). */
    private static void migrateAll(String url, String user, String password) throws java.sql.SQLException {
        List<String> schemas = new java.util.ArrayList<>();
        try (java.sql.Connection c = java.sql.DriverManager.getConnection(url, user, password);
             java.sql.Statement s = c.createStatement();
             java.sql.ResultSet rs = s.executeQuery("""
                     SELECT table_schema FROM information_schema.tables
                     WHERE table_name = 'dataset_versions' ORDER BY table_schema""")) {
            while (rs.next()) {
                schemas.add(rs.getString(1));
            }
        }
        for (String schema : schemas) {
            System.out.println(schema + ": " + io.github.arsenihv.cs2ql.db.Migrations.migrate(url, user, password, schema)
                    + " migrations applied");
        }
        System.out.println(ApiAccess.APP_SCHEMA + ": " + ApiAccess.migrateApp(url, user, password)
                + " migrations applied");
        try (java.sql.Connection c = java.sql.DriverManager.getConnection(url, user, password)) {
            if (ApiAccess.ensureRole(c, ApiAccess.DEFAULT_ROLE, System.getenv("CS2QL_API_DB_PASSWORD"))) {
                System.out.println(ApiAccess.DEFAULT_ROLE + ": can read " + ApiAccess.grant(c, ApiAccess.DEFAULT_ROLE).size()
                        + " dataset versions and the permalinks");
            } else {
                System.out.println(ApiAccess.DEFAULT_ROLE + ": no such role; set CS2QL_API_DB_PASSWORD to create it");
            }
        }
    }

    static String dbUrl() {
        return env("CS2QL_DB_URL", "jdbc:postgresql://localhost:5432/cs2ql");
    }

    static String dbUser() {
        return env("CS2QL_DB_USER", "cs2ql");
    }

    static String dbPassword() {
        return env("CS2QL_DB_PASSWORD", "cs2ql");
    }

    static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v;
    }
}
