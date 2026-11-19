package io.github.arsenihv.cs2ql.cli;

import io.github.arsenihv.cs2ql.engine.Dataset;
import io.github.arsenihv.cs2ql.engine.QueryRunner;
import io.github.arsenihv.cs2ql.engine.Result;
import io.github.arsenihv.cs2ql.core.Compiler;
import io.github.arsenihv.cs2ql.core.sql.CompiledSql;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Benchmarks for docs/verification.md: compile time per query (warmed-up timed loop in this JVM) and end-to-end
 * query time from {@link QueryRunner} (counts query, per-row query, statistics), plus EXPLAIN ANALYZE output.
 * <pre>
 * ./gradlew :cli:bench --args="[--dataset VERSION] [--runs N] [--explain DIR]"
 * </pre>
 * Connection settings are the CLI's ({@code CS2QL_DB_URL}, {@code CS2QL_DB_USER}, {@code CS2QL_DB_PASSWORD}).
 */
public final class Bench {

    /** The examples that run on Liquipedia data (Q03, Q07, Q08, Q09 and Q18 need picks), plus heavier shapes. */
    static final List<String[]> QUERIES = List.of(
            q("Q01", "series bo3 where score = 2-1 and date >= 2025-03-01 measure winner = map[1].winner"),
            q("Q02", "series bo3 measure winner = map[1].winner"),
            q("Q04", "series bo3 pov t = any where maps(t) ~ \"LWW\" measure count"),
            q("Q05", "series bo3 pov t = any where prev(t).lost and days_since(prev(t)) <= 3 measure winner = t control strength"),
            q("Q06", "maps where teams = {Vitality, Spirit} and date >= 2025-01-01 measure winner = Vitality group by name"),
            q("Q10", "series bo3 pov t = stronger where score = 2-1 measure map[3].winner = t"),
            q("Q11", "series bo3 pov t = stronger where score = 2-1 measure map[3].winner = t group by map[1].winner = t"),
            q("Q12", "series bo3 pov t = map[2].winner where score = 2-1 measure map[3].winner = t control strength"),
            q("Q13", "series pov t = any where streak(t) >= 3 measure winner = t control strength"),
            q("Q14", "series pov t = any where prev(t).maps ~ \"LWW\" measure winner = t control strength"),
            q("Q15", "series pov t = any where series(t, 5) ~ \"L*W?L*\" measure winner = t"),
            q("Q16", "series bo5 measure winner = map[1].winner"),
            q("Q17", "maps measure overtime group by name"),
            q("Q19", "series bo3 measure maps_played = 3 group by decider_map"),
            q("Q20", "series measure avg maps_played group by format"),
            q("X1", "series bo3 pov t = stronger measure winner = t control strength"),
            q("X2", "series pov t = any where streak(t) <= -3 measure winner = t group by format"),
            q("X3", "series bo3 where tier in {S, A} and lan measure winner = map[1].winner group by tier"));

    private Bench() {
    }

    private static String[] q(String id, String text) {
        return new String[] {id, text};
    }

    public static void main(String[] args) throws Exception {
        String version = null;
        int runs = 20;
        Path explain = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--dataset" -> version = args[++i];
                case "--runs" -> runs = Integer.parseInt(args[++i]);
                case "--explain" -> explain = Path.of(args[++i]);
                default -> throw new IllegalArgumentException("Unknown argument " + args[i]);
            }
        }
        Map<String, String> env = System.getenv();
        String url = env.getOrDefault("CS2QL_DB_URL", "jdbc:postgresql://localhost:5432/cs2ql");
        try (Connection c = DriverManager.getConnection(url, env.getOrDefault("CS2QL_DB_USER", "cs2ql"),
                env.getOrDefault("CS2QL_DB_PASSWORD", "cs2ql"))) {
            if (version == null) {
                version = Dataset.defaultVersion(Dataset.list(c));
            }
            Dataset dataset = Dataset.load(c, version);
            System.out.println("Dataset " + version + ", " + runs + " timed runs per query after 2 warm-up runs, "
                    + "Java " + Runtime.version() + ", " + Runtime.getRuntime().availableProcessors() + " cores");
            compileTimes(dataset);
            queryTimes(c, dataset, runs);
            if (explain != null) {
                explain(c, dataset, explain);
            }
        }
    }

    /** Compile time in microseconds: 300 warm-up rounds over every query, then 1,000 timed compilations each. */
    private static void compileTimes(Dataset dataset) {
        for (int round = 0; round < 300; round++) {
            for (String[] q : QUERIES) {
                Compiler.compile(q[1], dataset.catalog());
            }
        }
        System.out.println();
        System.out.println("| Query | compile p50 (us) | compile p95 (us) |");
        System.out.println("|---|---:|---:|");
        List<Double> all = new ArrayList<>();
        for (String[] q : QUERIES) {
            double[] t = new double[1000];
            for (int i = 0; i < t.length; i++) {
                long start = System.nanoTime();
                Compiler.Compilation compiled = Compiler.compile(q[1], dataset.catalog());
                t[i] = (System.nanoTime() - start) / 1e3;
                if (!compiled.ok()) {
                    throw new IllegalStateException(q[0] + ": " + compiled.errors());
                }
            }
            Arrays.stream(t).forEach(all::add);
            System.out.printf("| %s | %.0f | %.0f |%n", q[0], percentile(t, 50), percentile(t, 95));
        }
        double[] a = all.stream().mapToDouble(Double::doubleValue).toArray();
        System.out.printf("| all | %.0f | %.0f |%n", percentile(a, 50), percentile(a, 95));
    }

    /** End-to-end time in milliseconds, as the CLI and API spend it after connecting. */
    private static void queryTimes(Connection c, Dataset dataset, int runs) throws SQLException {
        QueryRunner runner = new QueryRunner(Clock.systemUTC());
        System.out.println();
        System.out.println("| Query | n | p50 (ms) | p95 (ms) | max (ms) |");
        System.out.println("|---|---:|---:|---:|---:|");
        List<Double> all = new ArrayList<>();
        for (String[] q : QUERIES) {
            Result first = null;
            for (int i = 0; i < 2; i++) {
                first = runner.run(c, dataset, q[1]);
            }
            if (!first.ok()) {
                throw new IllegalStateException(q[0] + ": " + first.errors());
            }
            double[] t = new double[runs];
            for (int i = 0; i < runs; i++) {
                long start = System.nanoTime();
                runner.run(c, dataset, q[1]);
                t[i] = (System.nanoTime() - start) / 1e6;
            }
            Arrays.stream(t).forEach(all::add);
            System.out.printf("| %s | %d | %.0f | %.0f | %.0f |%n", q[0], first.totals().n(), percentile(t, 50),
                    percentile(t, 95), Arrays.stream(t).max().orElse(0));
        }
        double[] a = all.stream().mapToDouble(Double::doubleValue).toArray();
        System.out.printf("| all | | %.0f | %.0f | %.0f |%n", percentile(a, 50), percentile(a, 95),
                Arrays.stream(a).max().orElse(0));
    }

    /** Writes EXPLAIN (ANALYZE, BUFFERS) of each query's counts and per-row SQL to DIR/ID.txt. */
    private static void explain(Connection c, Dataset dataset, Path dir) throws SQLException, IOException {
        Files.createDirectories(dir);
        for (String[] q : QUERIES) {
            CompiledSql sql = Compiler.compile(q[1], dataset.catalog()).sql();
            StringBuilder out = new StringBuilder(q[1]).append("\n\n-- counts query\n");
            out.append(plan(c, dataset, sql));
            if (sql.rows() != null) {
                out.append("\n-- per-row query\n").append(plan(c, dataset, sql.rows()));
            }
            Files.writeString(dir.resolve(q[0] + ".txt"), out, StandardCharsets.UTF_8);
        }
        System.out.println();
        System.out.println("Plans written to " + dir.toAbsolutePath());
    }

    private static String plan(Connection c, Dataset dataset, CompiledSql sql) throws SQLException {
        boolean autoCommit = c.getAutoCommit();
        c.setAutoCommit(false);
        try (Statement s = c.createStatement()) {
            s.execute("SET LOCAL search_path TO " + dataset.version());
            s.execute("SET LOCAL jit = off");  // as QueryRunner
            try (PreparedStatement ps = c.prepareStatement("EXPLAIN (ANALYZE, BUFFERS) " + sql.executable())) {
                List<Object> params = sql.executableParams();
                for (int i = 0; i < params.size(); i++) {
                    Object v = params.get(i);
                    switch (v) {
                        case Integer x -> ps.setInt(i + 1, x);
                        case LocalDate d -> ps.setObject(i + 1, d);
                        case String t -> ps.setString(i + 1, t);
                        default -> throw new IllegalStateException("Unexpected parameter " + v);
                    }
                }
                StringBuilder out = new StringBuilder();
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.append(rs.getString(1)).append('\n');
                    }
                }
                return out.toString();
            }
        } finally {
            c.rollback();
            c.setAutoCommit(autoCommit);
        }
    }

    static double percentile(double[] values, double p) {
        double[] sorted = values.clone();
        Arrays.sort(sorted);
        int index = (int) Math.ceil(p / 100 * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(sorted.length - 1, index))];
    }
}
