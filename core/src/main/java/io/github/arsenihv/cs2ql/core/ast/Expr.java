package io.github.arsenihv.cs2ql.core.ast;

import io.github.arsenihv.cs2ql.core.Span;
import java.time.LocalDate;
import java.util.List;

/** An expression as written. Names aren't resolved yet: {@code Vitality} and {@code winner} are both paths. */
public sealed interface Expr {

    Span span();

    /** Comparison operators, as written in queries. */
    enum CompareOp {
        EQ("="), NEQ("!="), LT("<"), LE("<="), GT(">"), GE(">=");

        private final String symbol;

        CompareOp(String symbol) {
            this.symbol = symbol;
        }

        public String symbol() {
            return symbol;
        }

        /** The operator with its sides swapped: {@code 3 <= x} is {@code x >= 3}. */
        public CompareOp flipped() {
            return switch (this) {
                case LT -> GT;
                case LE -> GE;
                case GT -> LT;
                case GE -> LE;
                default -> this;
            };
        }
    }

    record Or(List<Expr> terms, Span span) implements Expr {
    }

    record And(List<Expr> terms, Span span) implements Expr {
    }

    record Not(Expr inner, Span span) implements Expr {
    }

    record Compare(CompareOp op, Expr left, Expr right, Span span) implements Expr {
    }

    record In(Expr left, Expr right, Span span) implements Expr {
    }

    /** {@code seq ~ "pattern"}. */
    record Match(Expr left, StringLit pattern, Span span) implements Expr {
    }

    /** {@code event contains "text"}. */
    record Contains(Expr left, StringLit text, Span span) implements Expr {
    }

    record Between(Expr value, Expr low, Expr high, Span span) implements Expr {
    }

    record IntLit(int value, Span span) implements Expr {
    }

    record DateLit(LocalDate value, Span span) implements Expr {
    }

    /** A score as written, e.g. 2-1: {@code first} is the digit before the dash. */
    record ScoreLit(int first, int second, Span span) implements Expr {
    }

    record StringLit(String value, Span span) implements Expr {
    }

    record BoolLit(boolean value, Span span) implements Expr {
    }

    record SetLit(List<Expr> items, Span span) implements Expr {
    }

    /** {@code name(args)} with an optional {@code .member}, such as {@code prev(t).won}. */
    record Call(Query.Name function, List<Expr> args, Query.Name member, Span span) implements Expr {
    }

    /** A dotted name: {@code winner}, {@code Vitality}, {@code series.winner}. */
    record NamePath(List<Query.Name> parts, Span span) implements Expr {
    }

    /** {@code map[n]} with an optional field. {@code indexSpan} covers {@code map[n]} alone. */
    record MapPath(int number, Span indexSpan, Query.Name field, Span span) implements Expr {
    }

    /** {@code veto[k].field}. */
    record VetoPath(int step, Span indexSpan, Query.Name field, Span span) implements Expr {
    }
}
