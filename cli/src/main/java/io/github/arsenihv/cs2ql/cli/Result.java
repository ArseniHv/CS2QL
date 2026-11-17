package io.github.arsenihv.cs2ql.cli;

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
 * (docs/result-json.md) and the text report show. Confidence intervals and baselines come in Milestone 5.
 */
public record Result(String text, CheckedQuery query, Dataset dataset, Counts totals, List<Group> groups,
                     List<Excluded> excluded, LocalDate firstDate, LocalDate lastDate, CompiledSql sql,
                     List<Diagnostic> errors, List<Diagnostic> warnings, Instant computedAt) {

    /** {@code k} and {@code rate} are null unless the measure is a rate, {@code mean} unless it's an average. */
    public record Counts(long n, Long k, BigDecimal rate, BigDecimal mean) {
    }

    /** One group: key label to value, or a null key for rows whose key is missing from the data. */
    public record Group(Map<String, Object> key, Counts counts) {
    }

    public record Excluded(String reason, long rows) {
    }

    public static Result failed(String text, Dataset dataset, List<Diagnostic> errors, List<Diagnostic> warnings,
                                Instant computedAt) {
        return new Result(text, null, dataset, null, List.of(), List.of(), null, null, null, errors, warnings,
                computedAt);
    }

    public boolean ok() {
        return errors.isEmpty();
    }

    /** Rounded half-even to 4 decimal places, written without an exponent (docs/result-json.md, "Rules"). */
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
