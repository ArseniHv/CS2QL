package io.github.arsenihv.cs2ql.engine;

import io.github.arsenihv.cs2ql.core.Compiler;
import io.github.arsenihv.cs2ql.core.Diagnostic;
import io.github.arsenihv.cs2ql.core.Format;
import io.github.arsenihv.cs2ql.core.ast.Query.Grain;
import io.github.arsenihv.cs2ql.core.check.CheckedQuery;
import io.github.arsenihv.cs2ql.core.check.CheckedQuery.MeasureKind;
import io.github.arsenihv.cs2ql.core.model.ScenarioModel;
import io.github.arsenihv.cs2ql.core.check.Type.Kind;
import io.github.arsenihv.cs2ql.core.sql.CompiledSql;
import io.github.arsenihv.cs2ql.core.sql.CompiledSql.Exclusion;
import io.github.arsenihv.cs2ql.core.sql.CompiledSql.KeyColumns;
import java.math.BigDecimal;
import java.math.MathContext;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Compiles a query against a dataset and runs it: read-only, with a statement timeout, inside the dataset's
 * schema. For a rate or an average it also runs the per-row query, in the same read-only transaction, and computes
 * the statistics from its rows ({@link Statistics}). Adds the warnings that depend on the data or the statistics
 * (W102, W103, W104, W105, W107, W108, W111).
 */
public final class QueryRunner {

    static final int SMALL_SAMPLE = 30;
    static final int SHORT_RANGE_DAYS = 90;
    static final Duration TIMEOUT = Duration.ofSeconds(30);

    private final Clock clock;
    private final Duration timeout;

    public QueryRunner(Clock clock) {
        this(clock, TIMEOUT);
    }

    /** {@code timeout} is the statement timeout for each of the two queries (the API uses less than the CLI). */
    public QueryRunner(Clock clock, Duration timeout) {
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("Timeout must be positive: " + timeout);
        }
        this.clock = clock;
        this.timeout = timeout;
    }

    public Result run(Connection c, Dataset dataset, String text) throws SQLException {
        Compiler.Compilation compiled = Compiler.compile(text, dataset.catalog());
        if (!compiled.ok()) {
            return Result.failed(text, dataset, compiled.errors(), compiled.warnings(), clock.instant());
        }
        CompiledSql sql = compiled.sql();
        List<Row> rows = new ArrayList<>();
        List<Statistics.Obs> observations = new ArrayList<>();
        List<Evidence.Row> evidence = new ArrayList<>();
        execute(c, dataset, sql, timeout, rs -> rows.add(row(rs, sql.output(), dataset)),
                sql.rows() == null ? null : rs -> {
                    Statistics.Obs o = observation(rs, sql.rows().output(), dataset, compiled.query());
                    observations.add(o);
                    evidence.add(evidenceRow(rs, sql.rows().output(), o));
                });

        List<Result.Group> groups = new ArrayList<>();
        Map<String, Long> excluded = new LinkedHashMap<>();
        long n = 0;
        long k = 0;
        BigDecimal sum = BigDecimal.ZERO;
        LocalDate first = null;
        LocalDate last = null;
        for (Row r : rows) {
            n += r.counts().n();
            k += r.counts().k() == null ? 0 : r.counts().k();
            if (r.counts().mean() != null) {
                sum = sum.add(r.rawMean().multiply(BigDecimal.valueOf(r.counts().n())));
            }
            r.excluded().forEach((reason, count) -> excluded.merge(reason, count, Long::sum));
            if (r.first() != null && (first == null || r.first().isBefore(first))) {
                first = r.first();
            }
            if (r.last() != null && (last == null || r.last().isAfter(last))) {
                last = r.last();
            }
        }
        boolean rate = sql.output().hasK();
        boolean avg = sql.output().hasMean();
        BigDecimal mean = avg && n > 0 ? Result.round(sum.divide(BigDecimal.valueOf(n), MathContext.DECIMAL128)) : null;
        Result.Counts totals = new Result.Counts(n, rate ? k : null, rate ? Result.rate(k, n) : null, mean);
        List<Result.Excluded> exclusions = new ArrayList<>();
        excluded.forEach((reason, count) -> {
            if (count > 0) {
                exclusions.add(new Result.Excluded(reason, count));
            }
        });

        if (sql.rows() != null && observations.size() != n) {
            throw new IllegalStateException("The per-row query gave " + observations.size() + " rows, the counts " + n);
        }
        boolean grouped = !sql.output().keys().isEmpty();
        List<Map<String, Object>> keys = grouped ? rows.stream().map(Row::key).toList() : List.of();
        Statistics.Computed stats = new Statistics(compiled.query(), compiled.model(), dataset.version())
                .compute(observations, keys);
        for (int i = 0; i < keys.size(); i++) {
            groups.add(new Result.Group(rows.get(i).key(), rows.get(i).counts(), stats.groups().get(i)));
        }

        List<Diagnostic> warnings = new ArrayList<>(compiled.warnings());
        warnings.addAll(dataWarnings(totals, groups, exclusions, first, last));
        warnings.addAll(statisticsWarnings(compiled.query(), totals, stats));
        warnings.sort(Comparator.comparing(Diagnostic::code));
        return new Result(text, compiled.query(), dataset, totals, stats.totals(), List.copyOf(groups),
                List.copyOf(exclusions), first, last, sql, List.of(), List.copyOf(warnings), clock.instant(),
                List.copyOf(evidence));
    }

    private static List<Diagnostic> statisticsWarnings(CheckedQuery q, Result.Counts totals,
                                                       Statistics.Computed stats) {
        List<Diagnostic> out = new ArrayList<>();
        if (!q.rowsIndependent() && q.measureKind() == MeasureKind.RATE && totals.n() > 0) {
            out.add(new Diagnostic("W104", "Rows aren't independent (" + (q.grain() == Grain.Kind.MAPS
                    ? "maps of one series are related" : "`pov " + q.pov().variable() + " = any` gives two rows per "
                    + "series") + "), so the interval uses a cluster bootstrap over series.", null, null));
        }
        if (stats.adjustedGroups() > 1) {
            out.add(new Diagnostic("W108", stats.adjustedGroups() + " groups are tested against the baseline, so their "
                    + "p-values are adjusted with Benjamini-Hochberg.", "A small p-value in one group out of many is "
                    + "weaker evidence than it looks.", null));
        }
        if (Statistics.seriesWinnerBias(q)) {
            out.add(new Diagnostic("W111", "The strength rate treats the maps of a series as independent, which "
                    + "overstates favourites in series results: on Liquipedia data the higher-rated team won 64.5% of "
                    + "BO3s against 66.5% expected.", "Read a gap of about 2 points from the strength rate as no sign "
                    + "of a difference. Map-level measures don't have this bias.", null));
        }
        return out;
    }

    private record Row(Map<String, Object> key, Result.Counts counts, BigDecimal rawMean, Map<String, Long> excluded,
                       LocalDate first, LocalDate last) {
    }

    @FunctionalInterface
    private interface RowReader {
        void read(ResultSet rs) throws SQLException;
    }

    /** Runs the counts query and, if there is one, the per-row query, in one read-only transaction. */
    private static void execute(Connection c, Dataset dataset, CompiledSql sql, Duration timeout, RowReader counts,
                                RowReader perRow) throws SQLException {
        boolean autoCommit = c.getAutoCommit();
        c.setAutoCommit(false);
        try {
            try (Statement s = c.createStatement()) {
                s.execute("SET TRANSACTION READ ONLY");
                s.execute("SET LOCAL search_path TO " + dataset.version());  // checked against the schema list
                s.execute("SET LOCAL statement_timeout = " + timeout.toMillis());  // a number of milliseconds
                // JIT compiling took about 140 ms in the largest plans and never paid for itself on 64k series
                // (EXPLAIN ANALYZE, docs/verification.md).
                s.execute("SET LOCAL jit = off");
            }
            query(c, sql, counts);
            if (perRow != null) {
                query(c, sql.rows(), perRow);
            }
        } finally {
            c.rollback();
            c.setAutoCommit(autoCommit);
        }
    }

    private static void query(Connection c, CompiledSql sql, RowReader reader) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql.executable())) {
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
            ps.setFetchSize(10_000);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    reader.read(rs);
                }
            }
        }
    }

    /** One row of the per-row query, as the statistics and the baseline model see it. */
    private static Statistics.Obs observation(ResultSet rs, CompiledSql.Output out, Dataset dataset, CheckedQuery q)
            throws SQLException {
        Map<String, Object> key = null;
        if (!out.keys().isEmpty()) {
            key = new LinkedHashMap<>();
            for (KeyColumns kc : out.keys()) {
                Object value = keyValue(rs, kc, dataset);
                if (value == null) {
                    key = null;
                    break;
                }
                key.put(kc.label(), value);
            }
        }
        Boolean hit = out.hasK() ? rs.getBoolean("measure") : null;
        BigDecimal value = out.hasMean() ? rs.getBigDecimal("measure") : null;
        ScenarioModel.Row model = null;
        if (out.hasK()) {
            Map<String, Object> inputs = new LinkedHashMap<>();
            ResultSetMetaData meta = rs.getMetaData();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                String name = meta.getColumnLabel(i);
                if (name.matches("bx\\d+")) {
                    Object v = rs.getObject(i);
                    inputs.put(name, v instanceof java.sql.Array a ? (Object[]) a.getArray() : v);
                }
            }
            Format format = q.format() != null ? q.format() : Format.fromWord(rs.getString("model_format"));
            Integer map = q.grain() == Grain.Kind.MAPS ? rs.getInt("model_map") : null;
            Double eloA = q.controlStrength() ? rs.getDouble("model_elo_a") : null;
            Double eloB = q.controlStrength() ? rs.getDouble("model_elo_b") : null;
            model = new ScenarioModel.Row(rs.getLong("model_team_a"), rs.getLong("model_team_b"), format,
                    rs.getString("model_seq"), map, eloA, eloB, inputs);
        }
        return new Statistics.Obs(rs.getLong("series_id"), key, hit, value, model);
    }

    /** What the evidence list shows for one row: the series, the pov team if any, the map, and what it counted. */
    private static Evidence.Row evidenceRow(ResultSet rs, CompiledSql.Output out, Statistics.Obs o) throws SQLException {
        Long team = null;
        if (out.roleColumn() != null) {
            long id = rs.getLong(out.roleColumn());
            team = rs.wasNull() ? null : id;
        }
        Integer map = null;
        ResultSetMetaData meta = rs.getMetaData();
        for (int i = 1; i <= meta.getColumnCount(); i++) {
            if (meta.getColumnLabel(i).equals("model_map")) {
                map = rs.getInt(i);
            }
        }
        return new Evidence.Row(o.seriesId(), team, map, o.hit(), o.value());
    }

    private static Row row(ResultSet rs, CompiledSql.Output out, Dataset dataset) throws SQLException {
        Map<String, Object> key = new LinkedHashMap<>();
        boolean missing = false;
        for (KeyColumns kc : out.keys()) {
            Object value = keyValue(rs, kc, dataset);
            missing |= value == null;
            key.put(kc.label(), value);
        }
        long n = rs.getLong("n");
        Long k = out.hasK() ? rs.getLong("k") : null;
        BigDecimal rawMean = out.hasMean() ? rs.getBigDecimal("mean") : null;
        Map<String, Long> excluded = new LinkedHashMap<>();
        for (Exclusion e : out.exclusions()) {
            excluded.put(e.reason(), rs.getLong(e.column()));
        }
        Result.Counts counts = new Result.Counts(n, k, k == null ? null : Result.rate(k, n), Result.round(rawMean));
        return new Row(missing ? null : key, counts, rawMean, excluded, rs.getObject("first_date", LocalDate.class),
                rs.getObject("last_date", LocalDate.class));
    }

    private static Object keyValue(ResultSet rs, KeyColumns kc, Dataset dataset) throws SQLException {
        Kind kind = kc.type().kind();
        if (kind == Kind.SCORE) {
            int won = rs.getInt(kc.columns().get(0));
            if (rs.wasNull()) {
                return null;
            }
            return won + "-" + rs.getInt(kc.columns().get(1));
        }
        Object v = rs.getObject(kc.columns().get(0));
        if (v == null) {
            return null;
        }
        return switch (kind) {
            case TEAM -> dataset.teamNames().getOrDefault(((Number) v).intValue(), "team " + v);
            case INT -> ((Number) v).longValue();
            case BOOL -> (Boolean) v;
            default -> v.toString();
        };
    }

    private static List<Diagnostic> dataWarnings(Result.Counts totals, List<Result.Group> groups,
                                                 List<Result.Excluded> excluded, LocalDate first, LocalDate last) {
        List<Diagnostic> out = new ArrayList<>();
        if (totals.n() < SMALL_SAMPLE) {
            out.add(new Diagnostic("W102", "Small sample: n = " + totals.n() + " is below " + SMALL_SAMPLE + ".",
                    "Treat the rate as a rough indication at most.", null));
        }
        List<String> small = new ArrayList<>();
        for (Result.Group g : groups) {
            if (g.counts().n() < SMALL_SAMPLE) {
                small.add((g.key() == null ? "missing key" : String.valueOf(g.key().values()).replaceAll("^\\[|]$", ""))
                        + " (" + g.counts().n() + ")");
            }
        }
        if (!small.isEmpty()) {
            String shown = String.join(", ", small.subList(0, Math.min(5, small.size())))
                    + (small.size() > 5 ? " and " + (small.size() - 5) + " more" : "");
            out.add(new Diagnostic("W103", small.size() + (small.size() == 1 ? " group has" : " groups have")
                    + " fewer than " + SMALL_SAMPLE + " rows: " + shown + ".", null, null));
        }
        if (!excluded.isEmpty()) {
            List<String> parts = excluded.stream().map(e -> e.reason() + ": " + e.rows()).toList();
            out.add(new Diagnostic("W105", "Rows excluded because data is missing (" + String.join(", ", parts) + ").",
                    "They're not counted as false.", null));
        }
        if (first != null && last != null && ChronoUnit.DAYS.between(first, last) < SHORT_RANGE_DAYS) {
            out.add(new Diagnostic("W107", "The rows cover only " + (ChronoUnit.DAYS.between(first, last) + 1)
                    + " days (" + first + " to " + last + ").", "Patterns over short periods are often noise.", null));
        }
        return out;
    }
}
