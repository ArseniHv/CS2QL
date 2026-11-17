package io.github.arsenihv.cs2ql.core.ast;

import io.github.arsenihv.cs2ql.core.Format;
import io.github.arsenihv.cs2ql.core.Span;
import java.util.List;

/**
 * A parsed query, before names are resolved. Optional clauses are null, and {@code groupBy} is empty when absent.
 * {@code control} is the span of {@code control strength}, or null.
 */
public record Query(Grain grain, Pov pov, Expr where, Measure measure, List<Expr> groupBy, Span control,
                    Span span) {

    /** {@code series} or {@code maps}, with an optional format. */
    public record Grain(Kind kind, Format format, Span span) {

        public enum Kind {
            SERIES, MAPS;

            public String word() {
                return name().toLowerCase(java.util.Locale.ROOT);
            }
        }
    }

    /** {@code pov t = role}. */
    public record Pov(Name variable, Role role, Span span) {
    }

    /** A word as written, with its position. */
    public record Name(String text, Span span) {
    }
}
