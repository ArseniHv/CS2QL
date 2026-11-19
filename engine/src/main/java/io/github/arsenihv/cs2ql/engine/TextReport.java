package io.github.arsenihv.cs2ql.engine;

import io.github.arsenihv.cs2ql.core.Diagnostic;
import io.github.arsenihv.cs2ql.core.check.CheckedQuery;
import io.github.arsenihv.cs2ql.core.plan.Plan.Param;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** A result as plain text for the terminal. */
public final class TextReport {

    private TextReport() {
    }

    public static String write(Result r, boolean showSql) {
        StringBuilder sb = new StringBuilder();
        if (!r.ok()) {
            for (Diagnostic e : r.errors()) {
                sb.append(diagnostic("error", e, r.text()));
            }
            for (Diagnostic w : r.warnings()) {
                sb.append(diagnostic("warning", w, r.text()));
            }
            return sb.toString();
        }
        sb.append(r.query().canonical()).append("\n\n");
        sb.append("dataset   ").append(r.dataset().version());
        if (r.firstDate() != null) {
            sb.append(", rows from ").append(r.firstDate()).append(" to ").append(r.lastDate());
        }
        sb.append('\n');
        sb.append("result    ").append(counts(r.totals())).append('\n');
        Result.Stats st = r.stats();
        if (st.ci() != null) {
            sb.append("95% CI    ").append(ci(st.ci(), r)).append(" (").append(st.ci().method().replace('_', ' '))
                    .append(st.ci().resamples() == null ? "" : ", " + st.ci().resamples() + " resamples, seed "
                            + st.ci().seed()).append(")\n");
        }
        if (st.baseline() != null) {
            Result.Baseline b = st.baseline();
            if (b.coinFlip() != null) {
                sb.append("baseline  coin flip ").append(percent(b.coinFlip()));
                if (b.strength() != null) {
                    sb.append(", strength ").append(percent(b.strength()));
                }
                sb.append(", p = ").append(b.pValue().toPlainString()).append('\n');
            }
            sb.append("verdict   ").append(b.verdict()).append('\n');
        }
        if (!st.strata().isEmpty()) {
            sb.append("\nby Elo gap of the measured team\n").append(strata(st.strata()));
        }
        if (!r.groups().isEmpty()) {
            sb.append('\n').append(groups(r)).append('\n');
        }
        for (Result.Excluded e : r.excluded()) {
            sb.append("excluded  ").append(e.rows()).append(" rows: ").append(e.reason()).append('\n');
        }
        for (Diagnostic w : r.warnings()) {
            sb.append(diagnostic("warning", w, r.text()));
        }
        if (showSql) {
            sb.append("\n-- SQL\n").append(r.sql().text()).append(";\n");
            List<Param> params = r.sql().params();
            for (int i = 0; i < params.size(); i++) {
                sb.append("-- $").append(i + 1).append(" = ").append(params.get(i).value()).append(" (")
                        .append(params.get(i).kind()).append(")\n");
            }
        }
        return sb.toString();
    }

    private static String counts(Result.Counts c) {
        if (c.mean() != null) {
            return "mean " + c.mean().toPlainString() + " over n = " + c.n();
        }
        if (c.k() != null) {
            return c.k() + " of " + c.n() + (c.rate() == null ? "" : " = " + percent(c.rate()));
        }
        return "n = " + c.n();
    }

    private static String ci(Result.Ci ci, Result r) {
        boolean mean = r.query().measureKind() == CheckedQuery.MeasureKind.AVG;
        return mean ? ci.low().toPlainString() + " to " + ci.high().toPlainString()
                : percent(ci.low()) + " to " + percent(ci.high());
    }

    private static String strata(List<Result.Stratum> strata) {
        StringBuilder sb = new StringBuilder();
        for (Result.Stratum st : strata) {
            String range = st.from() == null ? "below " + st.to() : st.to() == null ? st.from() + " and above"
                    : st.from() + " to " + st.to();
            sb.append(String.format(java.util.Locale.ROOT, "  %-16s %6d of %6d = %-8s expected %s%n", range, st.k(),
                    st.n(), percent(st.rate()), percent(st.expected())));
        }
        return sb.toString();
    }

    private static String percent(BigDecimal rate) {
        return rate.movePointRight(2).setScale(2, java.math.RoundingMode.HALF_EVEN).toPlainString() + "%";
    }

    private static String groups(Result r) {
        List<String[]> rows = new ArrayList<>();
        Result.Group first = r.groups().get(0);
        List<String> labels = first.key() != null ? new ArrayList<>(first.key().keySet())
                : r.query().keys().stream().map(k -> k.label()).toList();
        List<String> header = new ArrayList<>(labels);
        header.add("result");
        header.add("95% CI");
        header.add("baseline");
        header.add("p");
        rows.add(header.toArray(String[]::new));
        for (Result.Group g : r.groups()) {
            List<String> cells = new ArrayList<>();
            if (g.key() == null) {
                cells.add("(missing)");
                for (int i = 1; i < labels.size(); i++) {
                    cells.add("");
                }
            } else {
                for (Map.Entry<String, Object> e : g.key().entrySet()) {
                    cells.add(String.valueOf(e.getValue()));
                }
            }
            cells.add(counts(g.counts()));
            Result.Stats st = g.stats();
            cells.add(st.ci() == null ? "" : ci(st.ci(), r));
            Result.Baseline b = st.baseline();
            BigDecimal base = b == null ? null : b.strength() != null ? b.strength() : b.coinFlip();
            cells.add(base == null ? "" : percent(base));
            cells.add(b == null || b.pValue() == null ? "" : b.pValue().toPlainString());
            rows.add(cells.toArray(String[]::new));
        }
        int[] widths = new int[header.size()];
        for (String[] row : rows) {
            for (int i = 0; i < row.length; i++) {
                widths[i] = Math.max(widths[i], row[i].length());
            }
        }
        StringBuilder sb = new StringBuilder();
        for (String[] row : rows) {
            sb.append("  ");
            for (int i = 0; i < row.length; i++) {
                sb.append(i == row.length - 1 ? row[i] : String.format("%-" + widths[i] + "s  ", row[i]));
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    /** {@code error E303 at 1:20: ...} with the query line and a marker under the problem. */
    static String diagnostic(String kind, Diagnostic d, String text) {
        StringBuilder sb = new StringBuilder(kind).append(' ').append(d.code());
        if (d.span() != null) {
            sb.append(" at line ").append(d.span().line()).append(", column ").append(d.span().column());
        }
        sb.append(": ").append(d.message()).append('\n');
        if (d.span() != null) {
            String[] lines = text.split("\r?\n", -1);
            if (d.span().line() <= lines.length) {
                String line = lines[d.span().line() - 1];
                int start = Math.min(d.span().column() - 1, line.length());
                int end = d.span().endLine() == d.span().line() ? Math.min(d.span().endColumn() - 1, line.length())
                        : line.length();
                sb.append("  ").append(line).append('\n');
                sb.append("  ").append(" ".repeat(start)).append("^".repeat(Math.max(1, end - start))).append('\n');
            }
        }
        if (d.hint() != null) {
            sb.append("  hint: ").append(d.hint()).append('\n');
        }
        return sb.toString();
    }
}
