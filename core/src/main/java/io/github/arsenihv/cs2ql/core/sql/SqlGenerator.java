package io.github.arsenihv.cs2ql.core.sql;

import io.github.arsenihv.cs2ql.core.ast.Query.Grain;
import io.github.arsenihv.cs2ql.core.check.CheckedQuery.MeasureKind;
import io.github.arsenihv.cs2ql.core.plan.Plan;
import io.github.arsenihv.cs2ql.core.plan.Plan.Column;
import io.github.arsenihv.cs2ql.core.plan.Plan.Key;
import io.github.arsenihv.cs2ql.core.plan.Plan.PExpr;
import io.github.arsenihv.cs2ql.core.sql.CompiledSql.Exclusion;
import io.github.arsenihv.cs2ql.core.sql.CompiledSql.KeyColumns;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Logical plan to PostgreSQL. One CTE per stage, named after the stage, so "Show SQL" reads top to bottom:
 * <ul>
 *   <li>{@code history} (with {@code runs} and {@code streaks} for {@code streak(t)}): each team's earlier
 *   series, from window functions over {@code team_series} in every format;</li>
 *   <li>{@code base}: one row per series (or played map), or per team with {@code pov t = any}, with every value
 *   the query uses;</li>
 *   <li>{@code filtered}: the {@code where} clause;</li>
 *   <li>{@code measured}: the measure, computed keys, and the exclusion reason of rows whose data is missing;</li>
 *   <li>the final {@code SELECT}: counts per group.</li>
 * </ul>
 * Stages a query doesn't need are left out. Where data can be missing, the {@code where} result is kept as
 * {@code kept}, and rows where it's unknown (SQL's NULL) are excluded and counted, never dropped silently.
 */
public final class SqlGenerator {

    private static final String INDENT = "    ";
    private static final String LIST = ",\n           ";

    private static final int OR = 1;
    private static final int AND = 2;
    private static final int NOT = 3;
    private static final int CMP = 4;
    private static final int ATOM = 5;

    private SqlGenerator() {
    }

    /**
     * The query users see (counts per group) and, for a rate or an average, the per-row query the statistics read:
     * the same CTEs, plus the model columns and inputs, returning every included row in a fixed order.
     */
    public static CompiledSql generate(Plan plan) {
        CompiledSql shown = generate(plan, false);
        if (plan.measureKind() == MeasureKind.COUNT) {
            return shown;
        }
        return new CompiledSql(shown.text(), shown.params(), shown.output(), generate(plan, true));
    }

    private static CompiledSql generate(Plan plan, boolean perRow) {
        boolean maps = plan.grain() == Grain.Kind.MAPS;
        boolean roleGap = plan.role() != null && plan.role().gap() != null;
        boolean whereGaps = !plan.whereGaps().isEmpty() || roleGap && plan.where() != null;
        boolean excluding = whereGaps || roleGap || !plan.measureGaps().isEmpty();
        boolean computedKeys = plan.keys().stream().anyMatch(k -> k.expr() != null);
        boolean measured = plan.measureKind() != MeasureKind.COUNT || excluding || computedKeys;

        List<String> ctes = new ArrayList<>();
        if (plan.history() != null) {
            history(plan.history(), ctes);
        }
        List<Column> baseColumns = new ArrayList<>(plan.columns());
        if (perRow) {
            baseColumns.addAll(plan.modelColumns());
        }
        ctes.add("base AS (\n" + INDENT + "SELECT " + baseColumns.stream().map(SqlGenerator::select)
                .collect(Collectors.joining(LIST)) + "\n" + from(plan, maps) + "\n)");
        String source = "base";

        if (plan.where() != null) {
            if (whereGaps) {
                ctes.add("filtered AS (\n" + INDENT + "SELECT *" + LIST + render(plan.where(), OR) + " AS kept\n"
                        + INDENT + "FROM base\n)");
            } else {
                ctes.add("filtered AS (\n" + INDENT + "SELECT *\n" + INDENT + "FROM base\n" + INDENT + "WHERE "
                        + render(plan.where(), OR) + "\n)");
            }
            source = "filtered";
        }

        Map<String, String> reasons = new LinkedHashMap<>();
        if (measured) {
            List<String> items = new ArrayList<>();
            items.add("*");
            if (plan.measure() != null) {
                items.add(render(plan.measure(), OR) + " AS measure");
            }
            for (Key k : plan.keys()) {
                if (k.expr() != null) {
                    items.add(render(k.expr(), OR) + " AS " + k.alias());
                }
            }
            if (perRow) {
                for (Plan.ModelInput in : plan.inputs()) {
                    items.add(render(in.expr(), OR) + " AS " + in.name());
                }
            }
            if (excluding) {
                List<String> whens = new ArrayList<>();
                if (roleGap) {
                    Column r = plan.role();
                    whens.add("WHEN " + r.name() + " IS NULL THEN '" + r.gap() + "'");
                    reasons.putIfAbsent(r.gap(), exclusionColumn(r.gap()));
                }
                for (Column c : plan.whereGaps()) {
                    whens.add("WHEN kept IS NULL AND " + c.name() + " IS NULL THEN '" + c.gap() + "'");
                    reasons.putIfAbsent(c.gap(), exclusionColumn(c.gap()));
                }
                for (Column c : plan.measureGaps()) {
                    whens.add("WHEN " + c.name() + " IS NULL THEN '" + c.gap() + "'");
                    reasons.putIfAbsent(c.gap(), exclusionColumn(c.gap()));
                }
                items.add("CASE " + String.join("\n                " , whens) + "\n           END AS excluded");
            }
            ctes.add("measured AS (\n" + INDENT + "SELECT " + String.join(LIST, items) + "\n" + INDENT + "FROM "
                    + source + (whereGaps ? "\n" + INDENT + "WHERE kept IS NOT FALSE" : "") + "\n)");
            source = "measured";
        }

        if (perRow) {
            List<String> order = new ArrayList<>(List.of("series_id"));
            if (maps && plan.modelColumns().stream().anyMatch(c -> c.name().equals("model_map"))) {
                order.add("model_map");
            }
            if (plan.role() != null) {
                order.add(plan.role().name());
            }
            String sql = "WITH " + String.join(",\n", ctes) + "\nSELECT *\nFROM " + source
                    + (excluding ? "\nWHERE excluded IS NULL" : "") + "\nORDER BY " + String.join(", ", order);
            List<KeyColumns> keys = plan.keys().stream().map(k -> new KeyColumns(k.label(), k.type(),
                    k.expr() != null ? List.of(k.alias()) : k.columns().stream().map(Column::name).toList())).toList();
            return new CompiledSql(sql, plan.params(), new CompiledSql.Output(keys,
                    plan.measureKind() == MeasureKind.RATE, plan.measureKind() == MeasureKind.AVG, List.of(),
                    plan.role() == null ? null : plan.role().name()), null);
        }

        String included = excluding ? " FILTER (WHERE excluded IS NULL)" : "";
        List<String> select = new ArrayList<>();
        List<String> groupBy = new ArrayList<>();
        List<KeyColumns> keyColumns = new ArrayList<>();
        for (Key k : plan.keys()) {
            List<String> names = k.expr() != null ? List.of(k.alias()) : k.columns().stream().map(Column::name).toList();
            select.addAll(names);
            groupBy.addAll(names);
            keyColumns.add(new KeyColumns(k.label(), k.type(), names));
        }
        boolean rate = plan.measureKind() == MeasureKind.RATE;
        if (rate) {
            select.add("count(*) FILTER (WHERE " + (excluding ? "excluded IS NULL AND " : "") + "measure) AS k");
        }
        select.add("count(*)" + included + " AS n");
        if (plan.measureKind() == MeasureKind.AVG) {
            select.add("avg(measure)" + included + " AS mean");
        }
        List<Exclusion> exclusions = new ArrayList<>();
        for (Map.Entry<String, String> r : reasons.entrySet()) {
            select.add("count(*) FILTER (WHERE excluded = '" + r.getKey() + "') AS " + r.getValue());
            exclusions.add(new Exclusion(r.getKey(), r.getValue()));
        }
        select.add("min(date)" + included + " AS first_date");
        select.add("max(date)" + included + " AS last_date");

        StringBuilder sql = new StringBuilder("WITH ").append(String.join(",\n", ctes)).append('\n');
        sql.append("SELECT ").append(String.join(",\n       ", select)).append('\n');
        sql.append("FROM ").append(source);
        if (!groupBy.isEmpty()) {
            sql.append("\nGROUP BY ").append(String.join(", ", groupBy));
            sql.append("\nORDER BY ").append(String.join(", ", groupBy));
        }
        CompiledSql.Output output = new CompiledSql.Output(List.copyOf(keyColumns), rate,
                plan.measureKind() == MeasureKind.AVG, List.copyOf(exclusions));
        return new CompiledSql(sql.toString(), plan.params(), output, null);
    }

    private static String select(Column c) {
        return c.sql().endsWith("." + c.name()) ? c.sql() : c.sql() + " AS " + c.name();
    }

    private static String from(Plan plan, boolean maps) {
        List<String> lines = new ArrayList<>();
        List<String> where = new ArrayList<>();
        if (maps) {
            lines.add("FROM maps m");
            lines.add("JOIN series s ON s.id = m.series_id");
            where.add("m.played");
        } else {
            lines.add("FROM series s");
        }
        for (int n : plan.mapJoins()) {
            lines.add("JOIN maps m" + n + " ON m" + n + ".series_id = s.id AND m" + n + ".number = " + n + " AND m" + n
                    + ".played");
        }
        lines.addAll(plan.joins());
        if (plan.events()) {
            lines.add("LEFT JOIN events e ON e.id = s.event_id");
        }
        if (plan.history() != null) {
            for (Plan.HistoryJoin j : plan.history().joins()) {
                lines.add("LEFT JOIN history " + j.alias() + " ON " + j.alias() + ".series_id = s.id AND " + j.alias()
                        + ".team_id = " + j.teamSql());
            }
        }
        if (plan.format() != null) {
            where.add("s.format = '" + plan.format().word() + "'");
        }
        where.addAll(plan.filters());
        if (!where.isEmpty()) {
            lines.add("WHERE " + String.join(" AND ", where));
        }
        return lines.stream().map(l -> INDENT + l).collect(Collectors.joining("\n"));
    }

    /**
     * Each team's history before each series, in every format: {@code lag} over the team's series for
     * {@code prev(t)}, a frame of the n preceding series for {@code series(t, n)}, and gaps-and-islands for
     * {@code streak(t)}: within a run of equal results, {@code team_seq} minus the position among equal results
     * is constant.
     */
    private static void history(Plan.History h, List<String> ctes) {
        String source = "team_series";
        if (h.streak()) {
            ctes.add(String.join("\n",
                    "runs AS (",
                    INDENT + "SELECT ts.*,",
                    INDENT + "       ts.team_seq - row_number() OVER (PARTITION BY ts.team_id, ts.won ORDER BY ts.team_seq)"
                            + " AS run_id",
                    INDENT + "FROM team_series ts",
                    ")"));
            ctes.add(String.join("\n",
                    "streaks AS (",
                    INDENT + "SELECT r.*,",
                    INDENT + "       CASE WHEN r.won THEN 1 ELSE -1 END",
                    INDENT + "         * row_number() OVER (PARTITION BY r.team_id, r.won, r.run_id ORDER BY r.team_seq)"
                            + " AS streak_after",
                    INDENT + "FROM runs r",
                    ")"));
            source = "streaks";
        }
        List<String> items = new ArrayList<>(List.of("ts.series_id", "ts.team_id"));
        for (String m : h.members()) {
            items.add(m.equals("streak") ? "coalesce(lag(ts.streak_after) OVER w, 0) AS streak"
                    : "lag(ts." + m.substring("prev_".length()) + ") OVER w AS " + m);
        }
        List<String> windows = new ArrayList<>(List.of("w AS (PARTITION BY ts.team_id ORDER BY ts.team_seq)"));
        for (int n : h.windows()) {
            items.add("string_agg(CASE WHEN ts.won THEN 'W' ELSE 'L' END, '') OVER last_" + n + " AS last_" + n);
            items.add("count(*) OVER last_" + n + " AS last_" + n + "_len");
            windows.add("last_" + n + " AS (w ROWS BETWEEN " + n + " PRECEDING AND 1 PRECEDING)");
        }
        ctes.add(String.join("\n",
                "history AS (",
                INDENT + "SELECT " + String.join(LIST, items),
                INDENT + "FROM " + source + " ts",
                INDENT + "WINDOW " + String.join(",\n" + INDENT + "       ", windows),
                ")"));
    }

    /** "no LAN flag" counts in column {@code excluded_no_lan_flag}. */
    static String exclusionColumn(String reason) {
        return "excluded_" + reason.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
    }

    static String render(PExpr e, int context) {
        String text = switch (e) {
            case PExpr.Col c -> c.column().name();
            case PExpr.Arg a -> "$" + a.number();
            case PExpr.Inline i -> i.sql();
            case PExpr.Cmp c -> render(c.left(), ATOM) + " " + c.op() + " " + render(c.right(), ATOM);
            case PExpr.InList i -> render(i.left(), ATOM) + " IN ("
                    + i.items().stream().map(x -> render(x, OR)).collect(Collectors.joining(", ")) + ")";
            case PExpr.Row r -> "(" + r.items().stream().map(x -> render(x, OR)).collect(Collectors.joining(", ")) + ")";
            case PExpr.Between b -> render(b.value(), ATOM) + " BETWEEN " + render(b.low(), ATOM) + " AND "
                    + render(b.high(), ATOM);
            case PExpr.Contains c -> "strpos(lower(" + render(c.text(), OR) + "), lower(" + render(c.needle(), OR)
                    + ")) > 0";
            // An AND inside an OR gets parentheses too: not needed by SQL, but easier to read.
            case PExpr.Logic l -> l.terms().stream().map(t -> render(t, l.and() ? AND : NOT))
                    .collect(Collectors.joining(l.and() ? " AND " : " OR "));
            case PExpr.Not n -> "NOT " + render(n.inner(), NOT);
            case PExpr.AnyOf a -> render(a.left(), ATOM) + " = ANY(" + render(a.array(), OR) + ")";
            case PExpr.Array a -> "ARRAY[" + a.items().stream().map(x -> render(x, OR))
                    .collect(Collectors.joining(", ")) + "]::" + a.type() + "[]";
            case PExpr.SameSet s -> render(s.left(), ATOM) + " @> " + render(s.right(), ATOM) + " AND "
                    + render(s.right(), ATOM) + " @> " + render(s.left(), ATOM);
        };
        return precedence(e) < context ? "(" + text + ")" : text;
    }

    private static int precedence(PExpr e) {
        return switch (e) {
            case PExpr.Logic l -> l.and() ? AND : OR;
            case PExpr.Not n -> NOT;
            case PExpr.Cmp c -> CMP;
            case PExpr.InList i -> CMP;
            case PExpr.Between b -> CMP;
            case PExpr.Contains c -> CMP;
            case PExpr.AnyOf a -> CMP;
            case PExpr.SameSet s -> AND;
            default -> ATOM;
        };
    }
}
