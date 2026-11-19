package io.github.arsenihv.cs2ql.core.parse;

import io.github.arsenihv.cs2ql.core.Diagnostic;
import io.github.arsenihv.cs2ql.core.Format;
import io.github.arsenihv.cs2ql.core.Span;
import io.github.arsenihv.cs2ql.core.ast.Expr;
import io.github.arsenihv.cs2ql.core.ast.Expr.CompareOp;
import io.github.arsenihv.cs2ql.core.ast.Measure;
import io.github.arsenihv.cs2ql.core.ast.Query;
import io.github.arsenihv.cs2ql.core.ast.Query.Name;
import io.github.arsenihv.cs2ql.core.ast.Role;
import io.github.arsenihv.cs2ql.core.grammar.CS2QLParser;
import io.github.arsenihv.cs2ql.core.grammar.CS2QLParser.*;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.tree.TerminalNode;

/** Parse tree to AST. Only called on trees without syntax errors. Bad literals (dates, big numbers) are E001. */
final class AstBuilder {

    private final List<Diagnostic> errors = new ArrayList<>();

    List<Diagnostic> errors() {
        return List.copyOf(errors);
    }

    Query query(QueryContext ctx) {
        GrainContext g = ctx.grain();
        Format format = g.format() == null ? null : Format.fromWord(g.format().getText());
        Query.Grain grain = new Query.Grain(g.kind.getType() == CS2QLParser.SERIES ? Query.Grain.Kind.SERIES : Query.Grain.Kind.MAPS,
                format, span(g));
        Query.Pov pov = ctx.pov() == null ? null : pov(ctx.pov());
        Expr where = ctx.whereClause() == null ? null : expr(ctx.whereClause().expr());
        Measure measure = measure(ctx.measureClause().measureBody());
        List<Expr> groupBy = new ArrayList<>();
        if (ctx.groupBy() != null) {
            for (ExprContext e : ctx.groupBy().expr()) {
                groupBy.add(expr(e));
            }
        }
        Span control = ctx.control() == null ? null : span(ctx.control());
        ParserRuleContext last = ctx.control() != null ? ctx.control() : ctx.groupBy() != null ? ctx.groupBy() : ctx.measureClause();
        return new Query(grain, pov, where, measure, List.copyOf(groupBy), control, span(g).to(span(last)));
    }

    private Query.Pov pov(PovContext ctx) {
        Name variable = new Name(ctx.ident().getText(), span(ctx.ident()));
        Role role = switch (ctx.role()) {
            case AnyRoleContext r -> new Role.Any(span(r));
            case WinnerRoleContext r -> new Role.Result(true, span(r));
            case LoserRoleContext r -> new Role.Result(false, span(r));
            case StrongerRoleContext r -> new Role.Strength(true, span(r));
            case WeakerRoleContext r -> new Role.Strength(false, span(r));
            case PickerRoleContext r -> new Role.Picker(span(r));
            case MapRoleContext r -> new Role.MapRole(mapNumber(r.mapRef().INTEGER()), span(r.mapRef()),
                    r.field.getText().toLowerCase(Locale.ROOT), span(r));
            case TeamRoleContext r -> r.STRING() != null
                    ? new Role.Team(unquote(r.STRING().getText()), true, span(r))
                    : new Role.Team(r.NAME().getText(), false, span(r));
            default -> throw new IllegalStateException("Unknown role " + ctx.role().getClass());
        };
        return new Query.Pov(variable, role, span(ctx));
    }

    private Measure measure(MeasureBodyContext ctx) {
        return switch (ctx) {
            case CountMeasureContext c -> new Measure.Count(span(c));
            case AvgMeasureContext a -> new Measure.Avg(expr(a.expr()), span(a));
            case RateMeasureContext r -> new Measure.Rate(expr(r.expr()), span(r));
            default -> throw new IllegalStateException("Unknown measure " + ctx.getClass());
        };
    }

    private Expr expr(ExprContext ctx) {
        List<Expr> terms = new ArrayList<>();
        for (AndExprContext a : ctx.andExpr()) {
            terms.add(and(a));
        }
        return terms.size() == 1 ? terms.get(0) : new Expr.Or(List.copyOf(terms), span(ctx));
    }

    private Expr and(AndExprContext ctx) {
        List<Expr> terms = new ArrayList<>();
        for (NotExprContext n : ctx.notExpr()) {
            terms.add(not(n));
        }
        return terms.size() == 1 ? terms.get(0) : new Expr.And(List.copyOf(terms), span(ctx));
    }

    private Expr not(NotExprContext ctx) {
        return switch (ctx) {
            case NegationContext n -> new Expr.Not(not(n.notExpr()), span(n));
            case PlainPredicateContext p -> predicate(p.predicate());
            default -> throw new IllegalStateException("Unknown expression " + ctx.getClass());
        };
    }

    private Expr predicate(PredicateContext ctx) {
        return switch (ctx) {
            case ComparePredicateContext c -> new Expr.Compare(op(c.compareOp()), value(c.value(0)), value(c.value(1)), span(c));
            case InPredicateContext i -> new Expr.In(value(i.value(0)), value(i.value(1)), span(i));
            case MatchPredicateContext m -> new Expr.Match(value(m.value()), string(m.STRING()), span(m));
            case ContainsPredicateContext c -> new Expr.Contains(value(c.value()), string(c.STRING()), span(c));
            case BetweenPredicateContext b -> new Expr.Between(value(b.value(0)), value(b.value(1)), value(b.value(2)), span(b));
            case ValuePredicateContext v -> value(v.value());
            default -> throw new IllegalStateException("Unknown predicate " + ctx.getClass());
        };
    }

    private static CompareOp op(CompareOpContext ctx) {
        return switch (ctx.getText()) {
            case "=" -> CompareOp.EQ;
            case "!=" -> CompareOp.NEQ;
            case "<" -> CompareOp.LT;
            case "<=" -> CompareOp.LE;
            case ">" -> CompareOp.GT;
            case ">=" -> CompareOp.GE;
            default -> throw new IllegalStateException("Unknown operator " + ctx.getText());
        };
    }

    private Expr value(ValueContext ctx) {
        return switch (ctx) {
            case LiteralValueContext l -> literal(l.literal());
            case SetValueContext s -> {
                List<Expr> items = new ArrayList<>();
                for (ValueContext v : s.set().value()) {
                    items.add(value(v));
                }
                yield new Expr.SetLit(List.copyOf(items), span(s));
            }
            case CallValueContext c -> call(c.call());
            case PathValueContext p -> path(p.path());
            case ParenValueContext p -> expr(p.expr());
            default -> throw new IllegalStateException("Unknown value " + ctx.getClass());
        };
    }

    private Expr call(CallContext ctx) {
        Name function = name(ctx.ident(0));
        Name member = ctx.ident().size() > 1 ? name(ctx.ident(1)) : null;
        List<Expr> args = new ArrayList<>();
        for (ExprContext e : ctx.expr()) {
            args.add(expr(e));
        }
        return new Expr.Call(function, List.copyOf(args), member, span(ctx));
    }

    private Expr path(PathContext ctx) {
        return switch (ctx) {
            case NamePathContext n -> {
                List<Name> parts = new ArrayList<>();
                for (IdentContext i : n.ident()) {
                    parts.add(name(i));
                }
                yield new Expr.NamePath(List.copyOf(parts), span(n));
            }
            case MapPathContext m -> new Expr.MapPath(mapNumber(m.mapRef().INTEGER()), span(m.mapRef()),
                    m.ident() == null ? null : name(m.ident()), span(m));
            case VetoPathContext v -> new Expr.VetoPath(mapNumber(v.vetoRef().INTEGER()), span(v.vetoRef()),
                    name(v.ident()), span(v));
            default -> throw new IllegalStateException("Unknown path " + ctx.getClass());
        };
    }

    private Expr literal(LiteralContext ctx) {
        Span span = span(ctx);
        if (ctx.INTEGER() != null) {
            int value = integer(ctx.INTEGER());
            return new Expr.IntLit(ctx.MINUS() != null ? -value : value, span);
        }
        if (ctx.DATE() != null) {
            try {
                return new Expr.DateLit(LocalDate.parse(ctx.DATE().getText()), span);
            } catch (DateTimeParseException e) {
                errors.add(new Diagnostic("E001", "Syntax error: `" + ctx.DATE().getText() + "` isn't a valid date.",
                        "Dates are written YYYY-MM-DD.", span));
                return new Expr.DateLit(LocalDate.EPOCH, span);
            }
        }
        if (ctx.SCORE() != null) {
            String t = ctx.SCORE().getText();
            return new Expr.ScoreLit(t.charAt(0) - '0', t.charAt(2) - '0', span);
        }
        if (ctx.STRING() != null) {
            return string(ctx.STRING());
        }
        return new Expr.BoolLit(ctx.TRUE() != null, span);
    }

    private int integer(TerminalNode node) {
        try {
            return Integer.parseInt(node.getText());
        } catch (NumberFormatException e) {
            errors.add(new Diagnostic("E001", "Syntax error: the number `" + node.getText() + "` is too large.", null,
                    span(node.getSymbol())));
            return 0;
        }
    }

    private int mapNumber(TerminalNode node) {
        return integer(node);
    }

    private Expr.StringLit string(TerminalNode node) {
        return new Expr.StringLit(unquote(node.getText()), span(node.getSymbol()));
    }

    static String unquote(String quoted) {
        String body = quoted.substring(1, quoted.length() - 1);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (c == '\\' && i + 1 < body.length()) {
                out.append(body.charAt(++i));
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static Name name(IdentContext ctx) {
        return new Name(ctx.getText(), span(ctx));
    }

    static Span span(ParserRuleContext ctx) {
        Token start = ctx.getStart();
        Token stop = ctx.getStop() == null || ctx.getStop().getType() == Token.EOF ? start : ctx.getStop();
        return new Span(start.getLine(), start.getCharPositionInLine() + 1, stop.getLine(),
                stop.getCharPositionInLine() + 1 + stop.getText().length());
    }

    static Span span(Token token) {
        return new Span(token.getLine(), token.getCharPositionInLine() + 1, token.getLine(),
                token.getCharPositionInLine() + 1 + token.getText().length());
    }
}
