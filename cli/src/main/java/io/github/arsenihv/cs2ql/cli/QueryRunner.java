package io.github.arsenihv.cs2ql.cli;

import io.github.arsenihv.cs2ql.core.Compiler;
import io.github.arsenihv.cs2ql.core.Diagnostic;
import io.github.arsenihv.cs2ql.core.check.Type.Kind;
import io.github.arsenihv.cs2ql.core.sql.CompiledSql;
import io.github.arsenihv.cs2ql.core.sql.CompiledSql.Exclusion;
import io.github.arsenihv.cs2ql.core.sql.CompiledSql.KeyColumns;
import java.math.BigDecimal;
import java.math.MathContext;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Compiles a query against a dataset and runs it: read-only, with a statement timeout, inside the dataset's
 * schema. Adds the warnings that depend on the data (W102, W103, W105, W107).
 */
public final class QueryRunner {

    static final int SMALL_SAMPLE = 30;
    static final int SHORT_RANGE_DAYS = 90;
    static final String TIMEOUT = "30s";

    private final Clock clock;

    public QueryRunner(Clock clock) {
        this.clock = clock;
    }

    public Result run(Connection c, Dataset dataset, String text) throws SQLException {
        Compiler.Compilation compiled = Compiler.compile(text, dataset.catalog());
        if (!compiled.ok()) {
            return Result.failed(text, dataset, compiled.errors(), compiled.warnings(), clock.instant());
        }
        CompiledSql sql = compiled.sql();
        List<Row> rows = execute(c, dataset, sql);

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
            if (!sql.output().keys().isEmpty()) {
                groups.add(new Result.Group(r.key(), r.counts()));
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

        List<Diagnostic> warnings = new ArrayList<>(compiled.warnings());
        warnings.addAll(dataWarnings(totals, groups, exclusions, first, last));
        return new Result(text, compiled.query(), dataset, totals, List.copyOf(groups), List.copyOf(exclusions), first,
                last, sql, List.of(), List.copyOf(warnings), clock.instant());
    }

    private record Row(Map<String, Object> key, Result.Counts counts, BigDecimal rawMean, Map<String, Long> excluded,
                       LocalDate first, LocalDate last) {
    }

    private static List<Row> execute(Connection c, Dataset dataset, CompiledSql sql) throws SQLException {
        boolean autoCommit = c.getAutoCommit();
        c.setAutoCommit(false);
        try {
            try (Statement s = c.createStatement()) {
                s.execute("SET TRANSACTION READ ONLY");
                s.execute("SET LOCAL search_path TO " + dataset.version());  // checked against the schema list
                s.execute("SET LOCAL statement_timeout = '" + TIMEOUT + "'");
            }
            List<Row> rows = new ArrayList<>();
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
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        rows.add(row(rs, sql.output(), dataset));
                    }
                }
            }
            return rows;
        } finally {
            c.rollback();
            c.setAutoCommit(autoCommit);
        }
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
