package io.github.arsenihv.cs2ql.core.plan;

import io.github.arsenihv.cs2ql.core.Format;
import io.github.arsenihv.cs2ql.core.ast.Query.Grain;
import io.github.arsenihv.cs2ql.core.check.CheckedQuery.MeasureKind;
import io.github.arsenihv.cs2ql.core.check.Type;
import java.util.List;

/**
 * The logical plan: which rows, which values, which filter, what to measure and how to group. It's independent of
 * SQL text, so the generator can choose how to write it, and rules such as column pruning and join elimination
 * work on it: only the columns, map joins and event join a query uses appear here.
 *
 * <p>Stages: scan the grain (series or played maps, with the format filter), compute {@code columns}, keep rows
 * where {@code where} holds, compute the measure, then aggregate by {@code keys}. Rows whose value is missing from
 * the data are excluded and counted by reason: {@code whereGaps} and {@code measureGaps} name the columns that can
 * be missing.
 *
 * <p>{@code modelColumns} and {@code inputs} appear only in the per-row query that the statistics read: the
 * series' teams, format, map results as an A/B string, ratings, and the fixed values the baseline model needs.
 */
public record Plan(Grain.Kind grain, Format format, List<Integer> mapJoins, List<String> joins, boolean events,
                   History history, List<String> filters, Column role, List<Column> columns, PExpr where, List<Column> whereGaps, MeasureKind measureKind, PExpr measure,
                   List<Column> measureGaps, List<Key> keys, List<Param> params, List<Column> modelColumns,
                   List<ModelInput> inputs) {

    /**
     * A fixed value the baseline model reads per row ({@code ScenarioModel.Input}), computed as column {@code name}
     * in the per-row query only.
     */
    public record ModelInput(String name, PExpr expr) {
    }

    /**
     * A value computed per row in the scan. {@code sql} reads the tables ({@code s} series, {@code m} or
     * {@code m1}... maps, {@code e} events). {@code gap} is the exclusion reason when the value can be missing,
     * otherwise null.
     */
    public record Column(String name, String sql, String gap) {
    }

    /**
     * Team history, computed over the {@code team_series} view in every format and joined once per team expression.
     * {@code members} are columns of the {@code history} CTE such as {@code prev_won} or {@code streak};
     * {@code windows} are the sizes n of {@code series(t, n)}. Each join reads {@code history} as {@code alias} for
     * the team {@code teamSql}.
     */
    public record History(boolean streak, List<String> members, List<Integer> windows, List<HistoryJoin> joins) {
    }

    public record HistoryJoin(String alias, String teamSql) {
    }

    /**
     * A group key. A field key groups by its columns directly (two for a score); any other expression is computed
     * as {@code alias}. {@code type} says how to read the key back.
     */
    public record Key(String label, Type type, List<Column> columns, PExpr expr, String alias) {
    }

    /** A bind parameter: {@code kind} is INT, DATE, TEXT or TEAM (a team id). Number n is index n - 1. */
    public record Param(String kind, Object value) {
    }

    /** An expression over scan columns and parameters. */
    public sealed interface PExpr {

        record Col(Column column) implements PExpr {
        }

        /** Bind parameter number {@code number}, 1-based. */
        record Arg(int number) implements PExpr {
        }

        /** A value from a closed set, written into the SQL: {@code 'bo3'}, {@code true}. */
        record Inline(String sql) implements PExpr {
        }

        record Cmp(String op, PExpr left, PExpr right) implements PExpr {
        }

        record InList(PExpr left, List<PExpr> items) implements PExpr {
        }

        /** A row value, {@code (a, b)}, for comparing scores as pairs. */
        record Row(List<PExpr> items) implements PExpr {
        }

        record Between(PExpr value, PExpr low, PExpr high) implements PExpr {
        }

        /** Case-insensitive substring test. */
        record Contains(PExpr text, PExpr needle) implements PExpr {
        }

        record Logic(boolean and, List<PExpr> terms) implements PExpr {
        }

        record Not(PExpr inner) implements PExpr {
        }

        /** {@code left = ANY(array)}: membership in a set column such as {@code picks(t)}. */
        record AnyOf(PExpr left, PExpr array) implements PExpr {
        }

        /** An array value, {@code ARRAY[...]::type[]}, for comparing sets. */
        record Array(List<PExpr> items, String type) implements PExpr {
        }

        /** Two sets with the same members: {@code a @> b AND a <@ b}. */
        record SameSet(PExpr left, PExpr right) implements PExpr {
        }
    }
}
