package io.github.arsenihv.cs2ql.core.check;

import io.github.arsenihv.cs2ql.core.Span;
import io.github.arsenihv.cs2ql.core.ast.Expr.CompareOp;
import java.util.List;
import java.util.function.Consumer;

/** A checked expression: names resolved, every node typed. */
public sealed interface TExpr {

    Type type();

    Span span();

    /**
     * A literal or a resolved name. {@code value} is an Integer, LocalDate, {@link Values.Score},
     * {@link io.github.arsenihv.cs2ql.core.Format}, {@link Values.TeamRef}, Boolean, or a String (map name, tier
     * label, text, veto action).
     */
    record Lit(Type type, Object value, Span span) implements TExpr {
    }

    record SetLit(Type type, List<TExpr> items, Span span) implements TExpr {
    }

    /** A field. {@code map} is n for {@code map[n].field} at series grain, and null otherwise. */
    record FieldRef(Field field, Integer map, Span span) implements TExpr {
        @Override
        public Type type() {
            return field.type();
        }
    }

    /** The {@code pov} variable. */
    record Var(String name, Span span) implements TExpr {
        @Override
        public Type type() {
            return Type.TEAM;
        }
    }

    /** A team function such as {@code maps(t)}, with an optional member: {@code prev(t).won}. */
    record Call(Type type, String function, List<TExpr> args, String member, Span span) implements TExpr {
    }

    /** {@code veto[k].field}. */
    record Veto(Type type, int step, String member, Span span) implements TExpr {
    }

    record Compare(CompareOp op, TExpr left, TExpr right, Span span) implements TExpr {
        @Override
        public Type type() {
            return Type.BOOL;
        }
    }

    record In(TExpr left, TExpr right, Span span) implements TExpr {
        @Override
        public Type type() {
            return Type.BOOL;
        }
    }

    record Match(TExpr left, String pattern, Span span) implements TExpr {
        @Override
        public Type type() {
            return Type.BOOL;
        }
    }

    record Contains(TExpr left, String text, Span span) implements TExpr {
        @Override
        public Type type() {
            return Type.BOOL;
        }
    }

    record Between(TExpr value, TExpr low, TExpr high, Span span) implements TExpr {
        @Override
        public Type type() {
            return Type.BOOL;
        }
    }

    record And(List<TExpr> terms, Span span) implements TExpr {
        @Override
        public Type type() {
            return Type.BOOL;
        }
    }

    record Or(List<TExpr> terms, Span span) implements TExpr {
        @Override
        public Type type() {
            return Type.BOOL;
        }
    }

    record Not(TExpr inner, Span span) implements TExpr {
        @Override
        public Type type() {
            return Type.BOOL;
        }
    }

    /** Stands in for an expression that already has an error. */
    record Invalid(Span span) implements TExpr {
        @Override
        public Type type() {
            return Type.ERROR;
        }
    }

    /** Visits this expression and every expression inside it, parents first. */
    static void walk(TExpr e, Consumer<TExpr> visitor) {
        if (e == null) {
            return;
        }
        visitor.accept(e);
        switch (e) {
            case SetLit s -> s.items().forEach(i -> walk(i, visitor));
            case Call c -> c.args().forEach(a -> walk(a, visitor));
            case Compare c -> {
                walk(c.left(), visitor);
                walk(c.right(), visitor);
            }
            case In i -> {
                walk(i.left(), visitor);
                walk(i.right(), visitor);
            }
            case Match m -> walk(m.left(), visitor);
            case Contains c -> walk(c.left(), visitor);
            case Between b -> {
                walk(b.value(), visitor);
                walk(b.low(), visitor);
                walk(b.high(), visitor);
            }
            case And a -> a.terms().forEach(t -> walk(t, visitor));
            case Or o -> o.terms().forEach(t -> walk(t, visitor));
            case Not n -> walk(n.inner(), visitor);
            case Lit l -> { }
            case FieldRef f -> { }
            case Var v -> { }
            case Veto v -> { }
            case Invalid i -> { }
        }
    }

    /** The terms of a top-level {@code and}, or the expression itself. Guards count only here. */
    static List<TExpr> topTerms(TExpr where) {
        if (where == null) {
            return List.of();
        }
        return where instanceof And a ? a.terms() : List.of(where);
    }
}
