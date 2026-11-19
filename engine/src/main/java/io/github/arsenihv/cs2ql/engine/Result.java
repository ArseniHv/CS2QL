package io.github.arsenihv.cs2ql.engine;

import io.github.arsenihv.cs2ql.core.Diagnostic;
import io.github.arsenihv.cs2ql.core.check.CheckedQuery;
import io.github.arsenihv.cs2ql.core.sql.CompiledSql;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * The outcome of running one query: either errors, or numbers with their evidence. It holds what the Result JSON
 * (docs/result-json.md) and the text report show. {@code stats} holds the interval, baseline and verdict of the
 * totals; each group has its own. {@code evidence} lists the rows behind a rate or an average, in the per-row
 * query's order; it's empty for {@code count}, which has no per-row query.
 */
public record Result(String text, CheckedQuery query, Dataset dataset, Counts totals, Stats stats, List<Group> groups,
                     List<Excluded> excluded, LocalDate firstDate, LocalDate lastDate, CompiledSql sql,
                     List<Diagnostic> errors, List<Diagnostic> warnings, Instant computedAt,
                     List<Evidence.Row> evidence) {

    /** {@code k} and {@code rate} are null unless the measure is a rate, {@code mean} unless it's an average. */
    public record Counts(long n, Long k, BigDecimal rate, BigDecimal mean) {
    }

    /** One group: key label to value, or a null key for rows whose key is missing from the data. */
    public record Group(Map<String, Object> key, Counts counts, Stats stats) {
    }

    /** Interval, baseline and, with {@code control strength}, the strength strata. Each part is null if it doesn't apply. */
    public record Stats(Ci ci, Baseline baseline, List<Stratum> strata) {

        static final Stats NONE = new Stats(null, null, List.of());
    }

    /** A 95% interval. {@code resamples} and {@code seed} (16 hex digits) are set for the cluster bootstrap only. */
    public record Ci(BigDecimal low, BigDecimal high, String method, Integer resamples, String seed) {
    }

    /** Model rates, the p-value against the strength rate if present (else the coin flip), and the verdict. */
    public record Baseline(BigDecimal coinFlip, BigDecimal strength, BigDecimal pValue, String verdict) {
    }

    /**
     * Rows whose measured team had an Elo gap in [{@code from}, {@code to}) over its opponent before the series,
     * with what happened and what the strength model expected. A null bound is open.
     */
    public record Stratum(Integer from, Integer to, long n, long k, BigDecimal rate, BigDecimal expected) {
    }

    public record Excluded(String reason, long rows) {
    }

    public static Result failed(String text, Dataset dataset, List<Diagnostic> errors, List<Diagnostic> warnings,
                                Instant computedAt) {
        return new Result(text, null, dataset, null, null, List.of(), List.of(), null, null, null, errors, warnings,
                computedAt, List.of());
    }

    public boolean ok() {
        return errors.isEmpty();
    }

    /** Rounded half-even to 4 decimal places, written without an exponent (docs/result-json.md, "Rules"). */
    static BigDecimal round(double value) {
        return Double.isNaN(value) ? null : round(BigDecimal.valueOf(value));
    }

    static BigDecimal round(BigDecimal value) {
        if (value == null) {
            return null;
        }
        BigDecimal r = value.setScale(4, RoundingMode.HALF_EVEN).stripTrailingZeros();
        return r.scale() < 0 ? r.setScale(0) : r;
    }

    static BigDecimal rate(long k, long n) {
        return n == 0 ? null : round(BigDecimal.valueOf(k).divide(BigDecimal.valueOf(n), 10, RoundingMode.HALF_EVEN));
    }
}
