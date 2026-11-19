package io.github.arsenihv.cs2ql.cli;

import io.github.arsenihv.cs2ql.db.DatasetVersions;
import io.github.arsenihv.cs2ql.engine.Dataset;
import io.github.arsenihv.cs2ql.engine.QueryRunner;
import io.github.arsenihv.cs2ql.engine.Result;
import io.github.arsenihv.cs2ql.engine.ResultJson;
import io.github.arsenihv.cs2ql.engine.TextReport;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.Map;

/**
 * {@code cs2ql}: runs one query against a dataset version and prints the result.
 *
 * <pre>
 * cs2ql [--dataset VERSION] [--json] [--show-sql] (-e QUERY | FILE | -)
 * cs2ql --list-datasets
 * </pre>
 *
 * Database settings come from CS2QL_DB_URL, CS2QL_DB_USER and CS2QL_DB_PASSWORD, with the same local defaults as
 * the ingest. Exit codes: 0 for a result, 1 when the query has errors, 2 for usage or database problems.
 */
public final class Main {

    static final String USAGE = """
            Usage: cs2ql [options] (-e QUERY | FILE | -)
              -e, --query QUERY     the query text (FILE reads it from a file, - from standard input)
              -d, --dataset VERSION dataset version, e.g. lp_9ca9818f5795 (default: the newest Liquipedia version)
                  --json            print the Result JSON (docs/result-json.md)
                  --show-sql        print the generated SQL and its parameters
                  --list-datasets   list the dataset versions in the database
            Database: CS2QL_DB_URL, CS2QL_DB_USER, CS2QL_DB_PASSWORD (default: the local Docker Compose database)
            """;

    private Main() {
    }

    public static void main(String[] args) {
        PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8);
        System.exit(run(args, out, err, System.getenv(), Clock.systemUTC()));
    }

    static int run(String[] args, PrintStream out, PrintStream err, Map<String, String> env, Clock clock) {
        String query = null;
        String file = null;
        String version = null;
        boolean json = false;
        boolean showSql = false;
        boolean list = false;
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            switch (a) {
                case "-e", "--query" -> {
                    if (++i == args.length) {
                        return usage(err, a + " needs a query");
                    }
                    query = args[i];
                }
                case "-d", "--dataset" -> {
                    if (++i == args.length) {
                        return usage(err, a + " needs a version");
                    }
                    version = args[i];
                }
                case "--json" -> json = true;
                case "--show-sql" -> showSql = true;
                case "--list-datasets" -> list = true;
                case "-h", "--help" -> {
                    out.print(USAGE);
                    return 0;
                }
                default -> {
                    if (a.startsWith("-") && !a.equals("-")) {
                        return usage(err, "unknown option " + a);
                    }
                    if (file != null) {
                        return usage(err, "more than one query file");
                    }
                    file = a;
                }
            }
        }
        if (!list && (query == null) == (file == null)) {
            return usage(err, "give the query with -e, or a file");
        }
        try {
            if (file != null) {
                query = file.equals("-") ? new String(System.in.readAllBytes(), StandardCharsets.UTF_8)
                        : Files.readString(Path.of(file), StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            err.println("cs2ql: can't read " + file + ": " + e.getMessage());
            return 2;
        }

        String url = env.getOrDefault("CS2QL_DB_URL", "jdbc:postgresql://localhost:5432/cs2ql");
        try (Connection c = DriverManager.getConnection(url, env.getOrDefault("CS2QL_DB_USER", "cs2ql"),
                env.getOrDefault("CS2QL_DB_PASSWORD", "cs2ql"))) {
            List<DatasetVersions.Version> versions = Dataset.list(c);
            if (list) {
                String preferred = Dataset.defaultVersion(versions);
                for (DatasetVersions.Version v : versions) {
                    out.println(v.schema() + "  loaded " + v.createdAt()
                            + (v.promotedAt() == null ? "" : "  promoted " + v.promotedAt()) + (v.schema().equals(preferred) ? "  (default)" : ""));
                }
                return 0;
            }
            if (version == null) {
                version = Dataset.defaultVersion(versions);
                if (version == null) {
                    err.println("cs2ql: no dataset versions in " + url + ". Load one with the ingest first.");
                    return 2;
                }
            } else {
                String wanted = version;
                if (versions.stream().noneMatch(v -> v.schema().equals(wanted))) {
                    err.println("cs2ql: no dataset version " + version + ". Try --list-datasets.");
                    return 2;
                }
            }
            Dataset dataset = Dataset.load(c, version);
            Result result = new QueryRunner(clock).run(c, dataset, query);
            if (json) {
                out.println(ResultJson.write(result));
            } else {
                out.print(TextReport.write(result, showSql));
            }
            return result.ok() ? 0 : 1;
        } catch (SQLException e) {
            err.println("cs2ql: database error: " + e.getMessage());
            return 2;
        }
    }

    private static int usage(PrintStream err, String problem) {
        err.println("cs2ql: " + problem);
        err.print(USAGE);
        return 2;
    }
}
