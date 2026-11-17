package io.github.arsenihv.cs2ql.core.check;

import io.github.arsenihv.cs2ql.core.Span;
import io.github.arsenihv.cs2ql.core.ast.Expr;
import io.github.arsenihv.cs2ql.core.ast.Measure;
import io.github.arsenihv.cs2ql.core.ast.Query;
import io.github.arsenihv.cs2ql.core.ast.Role;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The canonical form from docs/language.md ("Determinism"): no comments, lower-case keywords, one clause per line,
 * single spaces, canonical team and map names, numbers without leading zeros, patterns as written. Parentheses
 * appear only where precedence needs them.
 */
public final class Canonical {

    private static final Pattern BARE = Pattern.compile("[A-Za-z0-9_]*[A-Za-z][A-Za-z0-9_]*");

    /** Words a name can't be written bare as, since they'd read as a keyword, field or function. */
    static final Set<String> RESERVED = Set.of(
            "series", "maps", "bo1", "bo3", "bo5", "pov", "any", "winner", "loser", "stronger", "weaker", "picker",
            "map", "veto", "where", "measure", "count", "avg", "group", "by", "control", "strength", "or", "and",
            "not", "in", "contains", "between", "true", "false",
            "date", "year", "format", "score", "maps_played", "teams", "event", "tier", "lan", "decider_map", "name",
            "number", "decider", "margin", "overtime",
            "opponent", "prev", "days_since", "streak", "elo", "picks", "bans", "first_ban", "rounds");

    private static final int OR = 1;
    private static final int AND = 2;
    private static final int NOT = 3;
    private static final int PREDICATE = 4;
    private static final int VALUE = 5;

    private final Map<Span, String> names;

    /** {@code names} maps the span of each resolved team, map or tier name to its canonical spelling. */
    Canonical(Map<Span, String> names) {
        this.names = names;
    }

    String query(Query q) {
        StringBuilder sb = new StringBuilder(q.grain().kind().word());
        if (q.grain().format() != null) {
            sb.append(' ').append(q.grain().format().word());
        }
        if (q.pov() != null) {
            sb.append("\npov ").append(lower(q.pov().variable().text())).append(" = ").append(role(q.pov().role()));
        }
        if (q.where() != null) {
            sb.append("\nwhere ").append(expr(q.where(), OR));
        }
        sb.append("\nmeasure ").append(measure(q.measure()));
        if (!q.groupBy().isEmpty()) {
            sb.append("\ngroup by ").append(q.groupBy().stream().map(e -> expr(e, OR)).collect(Collectors.joining(", ")));
        }
        if (q.control() != null) {
            sb.append("\ncontrol strength");
        }
        return sb.toString();
    }

    String measure(Measure m) {
        return switch (m) {
            case Measure.Count c -> "count";
            case Measure.Avg a -> "avg " + expr(a.value(), OR);
            case Measure.Rate r -> expr(r.condition(), OR);
        };
    }

    String role(Role r) {
        return switch (r) {
            case Role.Any a -> "any";
            case Role.Result res -> res.winner() ? "winner" : "loser";
            case Role.Strength s -> s.stronger() ? "stronger" : "weaker";
            case Role.Picker p -> "picker";
            case Role.MapRole m -> "map[" + m.number() + "]." + m.field();
            case Role.Team t -> names.getOrDefault(t.span(), quote(t.name()));
        };
    }

    String expr(Expr e, int context) {
        String text = switch (e) {
            case Expr.Or o -> join(o.terms(), " or ", OR);
            case Expr.And a -> join(a.terms(), " and ", AND);
            case Expr.Not n -> "not " + expr(n.inner(), NOT);
            case Expr.Compare c -> expr(c.left(), VALUE) + " " + c.op().symbol() + " " + expr(c.right(), VALUE);
            case Expr.In i -> expr(i.left(), VALUE) + " in " + expr(i.right(), VALUE);
            case Expr.Match m -> expr(m.left(), VALUE) + " ~ " + quote(m.pattern().value());
            case Expr.Contains c -> expr(c.left(), VALUE) + " contains " + quote(c.text().value());
            case Expr.Between b -> expr(b.value(), VALUE) + " between " + expr(b.low(), VALUE) + " and " + expr(b.high(), VALUE);
            case Expr.IntLit i -> Integer.toString(i.value());
            case Expr.DateLit d -> d.value().toString();
            case Expr.ScoreLit s -> s.first() + "-" + s.second();
            case Expr.StringLit s -> names.getOrDefault(s.span(), quote(s.value()));
            case Expr.BoolLit b -> Boolean.toString(b.value());
            case Expr.SetLit s -> "{" + s.items().stream().map(i -> expr(i, VALUE)).collect(Collectors.joining(", ")) + "}";
            case Expr.Call c -> lower(c.function().text()) + "("
                    + c.args().stream().map(a -> expr(a, OR)).collect(Collectors.joining(", ")) + ")"
                    + (c.member() == null ? "" : "." + lower(c.member().text()));
            case Expr.NamePath p -> names.getOrDefault(p.span(),
                    p.parts().stream().map(n -> lower(n.text())).collect(Collectors.joining(".")));
            case Expr.MapPath m -> "map[" + m.number() + "]" + (m.field() == null ? "" : "." + lower(m.field().text()));
            case Expr.VetoPath v -> "veto[" + v.step() + "]." + lower(v.field().text());
        };
        return precedence(e) < context ? "(" + text + ")" : text;
    }

    private String join(List<Expr> terms, String separator, int level) {
        return terms.stream().map(t -> expr(t, level)).collect(Collectors.joining(separator));
    }

    private static int precedence(Expr e) {
        return switch (e) {
            case Expr.Or o -> OR;
            case Expr.And a -> AND;
            case Expr.Not n -> NOT;
            case Expr.Compare c -> PREDICATE;
            case Expr.In i -> PREDICATE;
            case Expr.Match m -> PREDICATE;
            case Expr.Contains c -> PREDICATE;
            case Expr.Between b -> PREDICATE;
            default -> VALUE;
        };
    }

    /** A name as it must be written: bare when that reads back the same, otherwise quoted. */
    static String name(String name) {
        return BARE.matcher(name).matches() && !RESERVED.contains(lower(name)) ? name : quote(name);
    }

    static String quote(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }

    /** {@code sha256:} and the hex SHA-256 of the canonical form in UTF-8. */
    public static String hash(String canonical) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return "sha256:" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
