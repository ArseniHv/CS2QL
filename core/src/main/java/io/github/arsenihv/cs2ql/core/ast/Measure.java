package io.github.arsenihv.cs2ql.core.ast;

import io.github.arsenihv.cs2ql.core.Span;

/** What a query measures: {@code count}, {@code avg <Int>} or a condition (a rate). */
public sealed interface Measure {

    Span span();

    record Count(Span span) implements Measure {
    }

    record Avg(Expr value, Span span) implements Measure {
    }

    record Rate(Expr condition, Span span) implements Measure {
    }
}
