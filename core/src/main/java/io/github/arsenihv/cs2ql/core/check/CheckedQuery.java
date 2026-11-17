package io.github.arsenihv.cs2ql.core.check;

import io.github.arsenihv.cs2ql.core.Diagnostic;
import io.github.arsenihv.cs2ql.core.Format;
import io.github.arsenihv.cs2ql.core.ast.Query;
import io.github.arsenihv.cs2ql.core.ast.Role;
import io.github.arsenihv.cs2ql.core.check.Values.TeamRef;
import java.util.List;

/**
 * A query that passed semantic analysis. {@code where} and {@code measure} are null when absent ({@code count}
 * has no measure expression). {@code canonical} and {@code hash} follow docs/language.md ("Determinism").
 */
public record CheckedQuery(Query.Grain.Kind grain, Format format, Pov pov, TExpr where, MeasureKind measureKind,
                           TExpr measure, String measureText, List<Key> keys, boolean controlStrength,
                           String canonical, String hash, List<Diagnostic> warnings) {

    public enum MeasureKind {
        RATE, COUNT, AVG;

        public String word() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** {@code pov variable = role}. {@code team} is set for a team role. */
    public record Pov(String variable, Role role, TeamRef team) {
    }

    /** A {@code group by} key and its label, the key's canonical text. */
    public record Key(TExpr expr, String label) {
    }

    /** Rows aren't independent with {@code pov t = any} or at maps grain (docs/language.md, "Grain and rows"). */
    public boolean rowsIndependent() {
        return grain == Query.Grain.Kind.SERIES && (pov == null || !(pov.role() instanceof Role.Any));
    }
}
