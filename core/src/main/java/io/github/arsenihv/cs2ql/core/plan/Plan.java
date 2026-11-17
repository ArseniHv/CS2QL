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
 */
public record Plan(Grain.Kind grain, Format format, List<Integer> mapJoins, boolean events, List<Column> columns,
                   PExpr where, List<Column> whereGaps, MeasureKind measureKind, PExpr measure,
                   List<Column> measureGaps, List<Key> keys, List<Param> params) {

    /**
     * A value computed per row in the scan. {@code sql} reads the tables ({@code s} series, {@code m} or
     * {@code m1}... maps, {@code e} events). {@code gap} is the exclusion reason when the value can be missing,
     * otherwise null.
     */
    public record Column(String name, String sql, String gap) {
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
    }
}
