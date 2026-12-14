package io.github.arsenihv.cs2ql.core.check;

import io.github.arsenihv.cs2ql.core.Diagnostic;
import io.github.arsenihv.cs2ql.core.Format;
import io.github.arsenihv.cs2ql.core.OutOfScope;
import io.github.arsenihv.cs2ql.core.Span;
import io.github.arsenihv.cs2ql.core.ast.Expr;
import io.github.arsenihv.cs2ql.core.ast.Expr.CompareOp;
import io.github.arsenihv.cs2ql.core.ast.Measure;
import io.github.arsenihv.cs2ql.core.ast.Query;
import io.github.arsenihv.cs2ql.core.ast.Query.Grain;
import io.github.arsenihv.cs2ql.core.ast.Query.Name;
import io.github.arsenihv.cs2ql.core.ast.Role;
import io.github.arsenihv.cs2ql.core.check.CheckedQuery.Key;
import io.github.arsenihv.cs2ql.core.check.CheckedQuery.MeasureKind;
import io.github.arsenihv.cs2ql.core.check.Type.Kind;
import io.github.arsenihv.cs2ql.core.check.Values.Score;
import io.github.arsenihv.cs2ql.core.check.Values.TeamRef;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Semantic analysis: resolves names, types every expression, and applies the rules of docs/language.md. It
 * reports every error it finds, not only the first, and avoids follow-on errors from an expression that already
 * has one.
 *
 * <p>Name resolution order (docs/language.md, "Lexical structure"): the {@code pov} variable, then a field or
 * keyword, then a map name where a map is expected, then a team name. The expected type comes from the other side
 * of a comparison, so {@code name = Mirage} reads Mirage as a map and {@code winner = Vitality} reads Vitality as
 * a team.
 */
public final class Analyzer {

    /** The outcome: a checked query, or errors. Warnings are reported either way. */
    public record Analysis(CheckedQuery query, List<Diagnostic> errors, List<Diagnostic> warnings) {
    }

    private static final String FUNCTION_LIST = "Functions: score(t), opponent(t), maps(t), prev(t), "
            + "days_since(prev(t)), series(t, n), streak(t), elo(t), rounds(t), picks(t), bans(t), first_ban(t).";
    private static final Set<String> FUNCTIONS = Set.of("score", "opponent", "maps", "prev", "days_since", "series",
            "streak", "elo", "picks", "bans", "first_ban", "rounds");
    private static final Set<Kind> IN_KINDS = Set.of(Kind.SCORE, Kind.FORMAT, Kind.TEAM, Kind.MAP, Kind.TIER);
    private static final Set<Kind> KEY_KINDS = Set.of(Kind.BOOL, Kind.INT, Kind.FORMAT, Kind.MAP, Kind.TEAM, Kind.TIER,
            Kind.SCORE);
    private static final int MAX_WINDOW = 20;

    private record MapUse(int number, boolean picker, Span span) {
    }

    private final Catalog catalog;
    private final List<Diagnostic> errors = new ArrayList<>();
    private final List<Diagnostic> warnings = new ArrayList<>();
    private final Map<Span, String> canonicalNames = new HashMap<>();
    private final List<MapUse> mapUses = new ArrayList<>();
    private final List<Span> mapsGrainPickers = new ArrayList<>();
    private final Set<String> reportedCapabilities = new HashSet<>();
    private Grain.Kind grain;
    private Format format;
    private String variable;

    private Analyzer(Catalog catalog) {
        this.catalog = catalog;
    }

    public static Analysis analyze(Query query, Catalog catalog) {
        return new Analyzer(catalog).run(query);
    }

    private Analysis run(Query q) {
        grain = q.grain().kind();
        format = q.grain().format();

        CheckedQuery.Pov pov = q.pov() == null ? null : pov(q.pov());

        TExpr where = null;
        if (q.where() != null) {
            where = check(q.where(), Type.BOOL);
            expectCondition(where, "`where`");
        }

        MeasureKind kind;
        TExpr measure = null;
        switch (q.measure()) {
            case Measure.Count c -> kind = MeasureKind.COUNT;
            case Measure.Avg a -> {
                kind = MeasureKind.AVG;
                measure = check(a.value(), Type.INT);
                if (!measure.type().isError() && measure.type().kind() != Kind.INT) {
                    error("E402", "`avg` needs an Int expression, but this is " + article(measure.type()) + ".",
                            "For a rate, write the condition without `avg`: `measure overtime`.", a.value().span());
                }
            }
            case Measure.Rate r -> {
                kind = MeasureKind.RATE;
                measure = check(r.condition(), Type.BOOL);
                expectCondition(measure, "`measure`");
            }
        }

        List<TExpr> keyExprs = new ArrayList<>();
        for (int i = 0; i < q.groupBy().size(); i++) {
            Expr e = q.groupBy().get(i);
            if (i == 2) {
                error("E404", "`group by` takes at most two keys.", "Split the question into two queries.", e.span());
            }
            if (i >= 2) {
                continue;
            }
            TExpr key = check(e, null);
            if (!key.type().isError() && !KEY_KINDS.contains(key.type().kind())) {
                error("E403", article(key.type()) + " can't be a group key.",
                        "Group by Bool, Int, Format, Map, Team, Tier or Score.", e.span());
            }
            keyExprs.add(key);
        }

        if (q.control() != null) {
            require("elo", q.control());
            checkControl(measure, kind, q.control());
        }

        shapeChecks(where);
        warnAboutConstruction(pov, where, measure);
        warnAboutMissingTeams(pov, where, measure);
        warnAboutHistory(where, measure, keyExprs);

        if (!errors.isEmpty()) {
            return new Analysis(null, List.copyOf(errors), List.copyOf(warnings));
        }
        Canonical printer = new Canonical(canonicalNames);
        String canonical = printer.query(q);
        List<Key> keys = new ArrayList<>();
        for (int i = 0; i < keyExprs.size(); i++) {
            keys.add(new Key(keyExprs.get(i), printer.expr(q.groupBy().get(i), 1)));
        }
        CheckedQuery checked = new CheckedQuery(grain, format, pov, where, kind, measure, printer.measure(q.measure()),
                List.copyOf(keys), q.control() != null, canonical, Canonical.hash(canonical), List.copyOf(warnings));
        return new Analysis(checked, List.of(), List.copyOf(warnings));
    }

    // ---- pov ------------------------------------------------------------------------------------------------

    private CheckedQuery.Pov pov(Query.Pov p) {
        String var = lower(p.variable().text());
        if (Field.series(var) != null || Field.map(var) != null || FUNCTIONS.contains(var)
                || Canonical.RESERVED.contains(var)) {
            error("E105", "`" + var + "` is already a field or keyword, so it can't be the pov variable.",
                    "Use a short name such as `t`.", p.variable().span());
        }
        variable = var;
        TeamRef team = null;
        switch (p.role()) {
            case Role.Any a -> { }
            case Role.Result r -> { }
            case Role.Strength s -> {
                if (catalog.strength() == null) {
                    error("E501", "Dataset " + catalog.version() + " has no team ratings, so `stronger` and `weaker` "
                            + "aren't available.", null, s.span());
                }
            }
            case Role.Picker pk -> {
                if (grain == Grain.Kind.SERIES) {
                    error("E301", "`picker` as a role works at maps grain.",
                            "At series grain, use a map: `pov t = map[1].picker`.", pk.span());
                } else {
                    require("picks", pk.span());
                    if (catalog.has("picks")) {
                        mapsGrainPickers.add(pk.span());
                    }
                }
            }
            case Role.MapRole m -> {
                if (grain == Grain.Kind.MAPS) {
                    error("E301", "`map[n]` roles work at series grain.",
                            "At maps grain, use `winner`, `loser` or `picker`.", m.span());
                } else {
                    require("map_order", m.indexSpan());
                    // Without picks the field is already E501, so its shape isn't checked as well.
                    boolean picker = m.field().equals("picker") && catalog.has("picks");
                    if (m.field().equals("picker")) {
                        require("picks", m.span());
                    }
                    mapUses.add(new MapUse(m.number(), picker, m.indexSpan()));
                }
            }
            case Role.Team t -> {
                TExpr resolved = team(t.name(), t.span(), true);
                if (resolved instanceof TExpr.Lit lit) {
                    team = (TeamRef) lit.value();
                }
            }
        }
        return new CheckedQuery.Pov(var, p.role(), team);
    }

    // ---- expressions ----------------------------------------------------------------------------------------

    private TExpr check(Expr e, Type hint) {
        return switch (e) {
            case Expr.Or o -> new TExpr.Or(conditions(o.terms()), o.span());
            case Expr.And a -> new TExpr.And(conditions(a.terms()), a.span());
            case Expr.Not n -> {
                TExpr inner = check(n.inner(), Type.BOOL);
                expectCondition(inner, "`not`");
                yield new TExpr.Not(inner, n.span());
            }
            case Expr.Compare c -> compare(c);
            case Expr.In i -> in(i);
            case Expr.Match m -> match(m);
            case Expr.Contains c -> contains(c);
            case Expr.Between b -> between(b);
            case Expr.IntLit i -> hint != null && hint.kind() == Kind.TIER
                    ? word(Integer.toString(i.value()), i.span(), hint, false)
                    : new TExpr.Lit(Type.INT, i.value(), i.span());
            case Expr.DateLit d -> new TExpr.Lit(Type.DATE, d.value(), d.span());
            case Expr.ScoreLit s -> new TExpr.Lit(Type.SCORE, new Score(s.first(), s.second()), s.span());
            case Expr.BoolLit b -> new TExpr.Lit(Type.BOOL, b.value(), b.span());
            case Expr.StringLit s -> word(s.value(), s.span(), hint, true);
            case Expr.SetLit s -> set(s, hint);
            case Expr.NamePath p -> path(p, hint);
            case Expr.MapPath m -> mapPath(m);
            case Expr.VetoPath v -> vetoPath(v);
            case Expr.Call c -> call(c);
        };
    }

    private List<TExpr> conditions(List<Expr> terms) {
        List<TExpr> out = new ArrayList<>();
        for (Expr t : terms) {
            TExpr checked = check(t, Type.BOOL);
            expectCondition(checked, "`and`, `or` and `not`");
            out.add(checked);
        }
        return List.copyOf(out);
    }

    private void expectCondition(TExpr e, String where) {
        if (!e.type().isError() && e.type().kind() != Kind.BOOL) {
            error("E201", where + " needs a condition, but this is " + article(e.type()) + ".",
                    "Compare it with something, for example `winner = t`.", e.span());
        }
    }

    /** True for text whose meaning depends on the other side: a string, an unknown bare name, or a set of them. */
    private boolean nameLike(Expr e) {
        return switch (e) {
            case Expr.StringLit s -> true;
            case Expr.NamePath p -> {
                if (p.parts().size() != 1) {
                    yield false;
                }
                String w = lower(p.parts().get(0).text());
                yield !w.equals(variable) && Field.series(w) == null && Field.map(w) == null
                        && Format.fromWord(w) == null && !FUNCTIONS.contains(w);
            }
            case Expr.SetLit s -> s.items().stream().allMatch(this::nameLike);
            default -> false;
        };
    }

    private TExpr compare(Expr.Compare c) {
        TExpr left;
        TExpr right;
        if (nameLike(c.left()) && !nameLike(c.right())) {
            right = check(c.right(), null);
            left = resolveAgainst(c.left(), right.type());
        } else {
            left = check(c.left(), null);
            right = resolveAgainst(c.right(), left.type());
        }
        TExpr out = new TExpr.Compare(c.op(), left, right, c.span());
        if (left.type().isError() || right.type().isError()) {
            return out;
        }
        if (!left.type().equals(right.type())) {
            error("E201", "Type mismatch: the left side is " + article(left.type()) + " and the right side is "
                    + article(right.type()) + ".", null, c.span());
            return out;
        }
        Kind kind = left.type().kind();
        boolean ordering = c.op() != CompareOp.EQ && c.op() != CompareOp.NEQ;
        if (kind == Kind.SEQ) {
            error("E202", "W/L sequences are compared with `~`, not `" + c.op().symbol() + "`.",
                    "For example `maps(t) ~ \"LWW\"`.", c.span());
        } else if (kind == Kind.PREV || kind == Kind.VETO) {
            error("E202", "`" + c.op().symbol() + "` isn't defined for " + left.type().describe() + ".",
                    "Compare one of its fields, such as `prev(t).won`.", c.span());
        } else if (ordering && kind != Kind.INT && kind != Kind.DATE) {
            error("E202", "`" + c.op().symbol() + "` isn't defined for " + left.type().describe() + ".",
                    "Order comparisons work on Int and Date.", c.span());
        } else if (kind == Kind.SCORE) {
            scoreLiteral(left, right);
            scoreLiteral(right, left);
        }
        return out;
    }

    private TExpr in(Expr.In i) {
        TExpr left;
        TExpr right;
        if (nameLike(i.left()) && !nameLike(i.right())) {
            right = check(i.right(), null);
            left = resolveAgainst(i.left(), right.type().isSet() ? Type.of(right.type().element()) : right.type());
        } else {
            left = check(i.left(), null);
            right = resolveAgainst(i.right(), left.type().isError() ? Type.ERROR : Type.setOf(left.type().kind()));
        }
        TExpr out = new TExpr.In(left, right, i.span());
        if (left.type().isError() || right.type().isError()) {
            return out;
        }
        if (!right.type().isSet()) {
            error("E201", "`in` needs a set on the right, such as `{A, B}` or `teams`, but this is "
                    + article(right.type()) + ".", null, i.right().span());
        } else if (right.type().element() != left.type().kind()) {
            error("E201", "Type mismatch: " + article(left.type()) + " can't be in a "
                    + right.type().describe() + ".", null, i.span());
        } else if (!IN_KINDS.contains(left.type().kind())) {
            error("E202", "`in` isn't defined for " + left.type().describe() + ".",
                    left.type().kind() == Kind.INT ? "Use `between` for a range of numbers." : null, i.span());
        } else if (left.type().kind() == Kind.SCORE && right instanceof TExpr.SetLit set) {
            for (TExpr item : set.items()) {
                scoreLiteral(left, item);
            }
        }
        return out;
    }

    /**
     * Checks {@code e} expecting {@code other}'s type. When the other side already has an error, a bare name here
     * can't be resolved meaningfully, so it's skipped instead of adding a second error.
     */
    private TExpr resolveAgainst(Expr e, Type other) {
        if (other.isError() && nameLike(e)) {
            return new TExpr.Invalid(e.span());
        }
        return check(e, other.isError() ? null : other);
    }

    private TExpr set(Expr.SetLit s, Type hint) {
        Type itemHint = hint == null ? null : hint.isSet() ? Type.of(hint.element()) : hint;
        List<TExpr> items = new ArrayList<>();
        Type element = null;
        boolean bad = false;
        for (Expr item : s.items()) {
            TExpr t = check(item, itemHint);
            items.add(t);
            if (t.type().isError()) {
                bad = true;
            } else if (t.type().isSet()) {
                error("E205", "A set can't contain another set.", null, item.span());
                bad = true;
            } else if (element == null) {
                element = t.type();
            } else if (!element.equals(t.type())) {
                error("E205", "This set mixes " + element.describe() + " and " + t.type().describe() + ".", null,
                        item.span());
                bad = true;
            }
        }
        Type type = bad || element == null ? Type.ERROR : Type.setOf(element.kind());
        return new TExpr.SetLit(type, List.copyOf(items), s.span());
    }

    private TExpr match(Expr.Match m) {
        TExpr left = check(m.left(), null);
        if (!left.type().isError() && left.type().kind() != Kind.SEQ) {
            error("E202", "`~` matches W/L sequences, such as `maps(t)` or `series(t, 5)`, not "
                    + left.type().describe() + ".", null, m.span());
        }
        String problem = Patterns.validate(m.pattern().value());
        if (problem != null) {
            error("E204", problem, "Patterns use W, L and `. * + ? | ( ) {m,n}`.", m.pattern().span());
        }
        return new TExpr.Match(left, m.pattern().value(), m.span());
    }

    private TExpr contains(Expr.Contains c) {
        TExpr left = check(c.left(), null);
        if (!left.type().isError() && left.type().kind() != Kind.TEXT) {
            error("E202", "`contains` works on text, such as `event`, not " + left.type().describe() + ".",
                    left.type().kind() == Kind.SET && left.type().describe().contains("Team") ? OutOfScope.TEAM_IN_TEAMS
                            : null,
                    c.span());
        }
        return new TExpr.Contains(left, c.text().value(), c.span());
    }

    private TExpr between(Expr.Between b) {
        TExpr value = check(b.value(), null);
        TExpr low = resolveAgainst(b.low(), value.type());
        TExpr high = resolveAgainst(b.high(), value.type());
        TExpr out = new TExpr.Between(value, low, high, b.span());
        if (value.type().isError() || low.type().isError() || high.type().isError()) {
            return out;
        }
        if (!value.type().equals(low.type()) || !value.type().equals(high.type())) {
            error("E201", "Type mismatch: `between` needs both bounds to be " + article(value.type()) + ".", null,
                    b.span());
        } else if (value.type().kind() != Kind.INT && value.type().kind() != Kind.DATE) {
            error("E202", "`between` isn't defined for " + value.type().describe() + ".",
                    "It works on Int and Date.", b.span());
        }
        return out;
    }

    // ---- names ----------------------------------------------------------------------------------------------

    private TExpr path(Expr.NamePath p, Type hint) {
        List<Name> parts = p.parts();
        String first = lower(parts.get(0).text());
        if (parts.size() == 1) {
            if (first.equals(variable)) {
                return new TExpr.Var(first, p.span());
            }
            TExpr field = field(first, p.span());
            if (field != null) {
                return field;
            }
            Format f = Format.fromWord(first);
            if (f != null) {
                return new TExpr.Lit(Type.FORMAT, f, p.span());
            }
            if (FUNCTIONS.contains(first)) {
                error("E101", "`" + first + "` is a function.", "Call it with a team: `" + first + "(t)`.", p.span());
                return new TExpr.Invalid(p.span());
            }
            return word(parts.get(0).text(), p.span(), hint, false);
        }
        if (parts.size() == 2 && first.equals("series")) {
            String member = lower(parts.get(1).text());
            Field f = Field.series(member);
            if (f == null) {
                error("E101", "Unknown series field `" + member + "`.", null, parts.get(1).span());
                return new TExpr.Invalid(p.span());
            }
            if (grain == Grain.Kind.SERIES) {
                error("E301", "`series.` is only needed at maps grain.", "Write `" + member + "`.", p.span());
                return new TExpr.Invalid(p.span());
            }
            return fieldRef(f, null, p.span());
        }
        error("E101", "Unknown field `" + String.join(".", parts.stream().map(Name::text).toList()) + "`.",
                OutOfScope.hint(parts.get(parts.size() - 1).text()), p.span());
        return new TExpr.Invalid(p.span());
    }

    /** A field available at this grain, an E301 for a field of the other grain, or null if it isn't a field. */
    private TExpr field(String word, Span span) {
        Field s = Field.series(word);
        Field m = Field.map(word);
        if (grain == Grain.Kind.SERIES) {
            if (s != null) {
                return fieldRef(s, null, span);
            }
            if (m != null) {
                error("E301", "`" + word + "` is a map field.",
                        "At series grain write `map[n]." + word + "`, or ask at maps grain: `maps where ...`.", span);
                return new TExpr.Invalid(span);
            }
            return null;
        }
        if (m != null) {
            if (m == Field.PICKER && catalog.has("picks")) {
                mapsGrainPickers.add(span);
            }
            return fieldRef(m, null, span);
        }
        if (s != null) {
            if (s.sharedWithMaps()) {
                return fieldRef(s, null, span);
            }
            error("E301", "`" + word + "` belongs to the series.", "At maps grain write `series." + word + "`.", span);
            return new TExpr.Invalid(span);
        }
        return null;
    }

    private TExpr fieldRef(Field f, Integer map, Span span) {
        if (f.capability() != null) {
            require(f.capability(), span);
        }
        return new TExpr.FieldRef(f, map, span);
    }

    private TExpr mapPath(Expr.MapPath m) {
        if (grain == Grain.Kind.MAPS) {
            error("E301", "`map[n]` is a series-grain field.", "At maps grain, filter by `number = " + m.number() + "`.",
                    m.span());
            return new TExpr.Invalid(m.span());
        }
        require("map_order", m.indexSpan());
        if (m.field() == null) {
            error("E101", "`map[" + m.number() + "]` needs a field.", "For example `map[" + m.number() + "].winner`.",
                    m.span());
            return new TExpr.Invalid(m.span());
        }
        Field f = Field.map(m.field().text());
        if (f == null) {
            error("E101", "Unknown map field `" + m.field().text() + "`.",
                    "Map fields: name, number, winner, loser, picker, decider, margin, overtime.", m.field().span());
            return new TExpr.Invalid(m.span());
        }
        mapUses.add(new MapUse(m.number(), f == Field.PICKER && catalog.has("picks"), m.indexSpan()));
        return fieldRef(f, m.number(), m.span());
    }

    private TExpr vetoPath(Expr.VetoPath v) {
        require("veto_order", v.indexSpan());
        String member = lower(v.field().text());
        Type type = switch (member) {
            case "action" -> Type.ACTION;
            case "team" -> Type.TEAM;
            case "map" -> Type.MAP;
            default -> null;
        };
        if (type == null) {
            error("E101", "Unknown veto field `" + member + "`.", "Veto fields: action, team, map.", v.field().span());
            return new TExpr.Invalid(v.span());
        }
        return new TExpr.Veto(type, v.step(), member, v.span());
    }

    private TExpr call(Expr.Call c) {
        String fn = lower(c.function().text());
        Span span = c.span();
        List<Expr> args = c.args();
        Type type;
        switch (fn) {
            case "score" -> type = Type.SCORE;
            case "opponent" -> type = Type.TEAM;
            case "maps", "series" -> type = Type.SEQ;
            case "prev" -> type = Type.PREV;
            case "streak", "days_since" -> type = Type.INT;
            case "elo" -> {
                type = Type.INT;
                require("elo", span);
            }
            case "picks" -> {
                type = Type.setOf(Kind.MAP);
                require("picks", span);
            }
            case "bans" -> {
                type = Type.setOf(Kind.MAP);
                require("bans", span);
            }
            case "first_ban" -> {
                type = Type.MAP;
                require("bans", span);
            }
            case "rounds" -> {
                type = Type.INT;
                if (grain == Grain.Kind.SERIES) {
                    error("E301", "`rounds(t)` is a map field.", "Ask at maps grain: `maps ... measure avg rounds(t)`.",
                            span);
                }
                require("rounds", span);
            }
            default -> {
                String hint = OutOfScope.hint(fn);
                error("E101", "Unknown function `" + fn + "`.", hint != null ? hint : FUNCTION_LIST,
                        c.function().span());
                return new TExpr.Invalid(span);
            }
        }

        List<TExpr> typed = new ArrayList<>();
        if (fn.equals("series")) {
            if (args.size() != 2) {
                error("E307", "History patterns need a window: the last n series.",
                        "For example `series(t, 5)`, with n from 1 to " + MAX_WINDOW + ".", span);
            }
            if (!args.isEmpty()) {
                typed.add(teamArgument(fn, args.get(0)));
            }
            if (args.size() >= 2) {
                Expr n = args.get(1);
                if (!(n instanceof Expr.IntLit lit) || lit.value() < 1 || lit.value() > MAX_WINDOW) {
                    error("E307", "The history window must be a number from 1 to " + MAX_WINDOW + ".", null, n.span());
                    typed.add(new TExpr.Invalid(n.span()));
                } else {
                    typed.add(new TExpr.Lit(Type.INT, lit.value(), lit.span()));
                }
            }
        } else if (fn.equals("days_since")) {
            if (args.size() != 1) {
                error("E201", "`days_since` takes one previous series: `days_since(prev(t))`.", null, span);
            } else {
                TExpr arg = check(args.get(0), Type.PREV);
                if (!arg.type().isError() && arg.type().kind() != Kind.PREV) {
                    error("E201", "`days_since` takes a previous series, such as `prev(t)`, not "
                            + article(arg.type()) + ".", null, args.get(0).span());
                }
                typed.add(arg);
            }
        } else {
            if (args.size() != 1) {
                error("E201", "`" + fn + "` takes one team: `" + fn + "(t)`.", null, span);
            }
            for (Expr a : args) {
                typed.add(teamArgument(fn, a));
            }
        }

        String member = null;
        if (c.member() != null) {
            member = lower(c.member().text());
            if (!fn.equals("prev")) {
                error("E101", "`" + fn + "(...)` has no fields.", null, c.member().span());
                return new TExpr.Invalid(span);
            }
            type = switch (member) {
                case "won", "lost" -> Type.BOOL;
                case "date" -> Type.DATE;
                case "format" -> Type.FORMAT;
                case "opponent" -> Type.TEAM;
                case "score" -> Type.SCORE;
                case "maps" -> Type.SEQ;
                default -> null;
            };
            if (type == null) {
                error("E101", "Unknown field `" + member + "` of a previous series.",
                        "Fields: won, lost, date, format, opponent, score, maps.", c.member().span());
                return new TExpr.Invalid(span);
            }
        }
        return new TExpr.Call(type, fn, List.copyOf(typed), member, span);
    }

    private TExpr teamArgument(String fn, Expr arg) {
        TExpr t = check(arg, Type.TEAM);
        if (!t.type().isError() && t.type().kind() != Kind.TEAM) {
            error("E201", "`" + fn + "` takes a team, not " + article(t.type()) + ".", null, arg.span());
        }
        return t;
    }

    /** A name or string resolved by the type the context expects. */
    private TExpr word(String text, Span span, Type hint, boolean quoted) {
        Kind kind = hint == null ? null : hint.isSet() ? hint.element() : hint.kind();
        if (kind == null) {
            kind = quoted ? Kind.TEXT : Kind.TEAM;
        }
        switch (kind) {
            case TEAM:
                return team(text, span, quoted);
            case MAP: {
                String map = catalog.map(text);
                if (map == null) {
                    error("E103", "Unknown map `" + text + "`.", "Maps in this dataset: " + String.join(", ", catalog.maps()) + ".",
                            span);
                    return new TExpr.Invalid(span);
                }
                canonicalNames.put(span, Canonical.name(map));
                return new TExpr.Lit(Type.MAP, map, span);
            }
            case TIER: {
                String tier = catalog.tier(text);
                if (tier == null) {
                    error("E201", "`" + text + "` isn't a tier in this dataset.",
                            catalog.tiers().isEmpty() ? null : "Tiers: " + String.join(", ", catalog.tiers()) + ".", span);
                    return new TExpr.Invalid(span);
                }
                canonicalNames.put(span, Canonical.name(tier));
                return new TExpr.Lit(Type.TIER, tier, span);
            }
            case FORMAT: {
                Format f = Format.fromWord(text);
                if (f == null) {
                    error("E201", "`" + text + "` isn't a format.", "Formats are bo1, bo3 and bo5.", span);
                    return new TExpr.Invalid(span);
                }
                canonicalNames.put(span, f.word());
                return new TExpr.Lit(Type.FORMAT, f, span);
            }
            case ACTION: {
                String a = lower(text);
                if (!a.equals("pick") && !a.equals("ban") && !a.equals("decider")) {
                    error("E201", "`" + text + "` isn't a veto action.", "Actions are pick, ban and decider.", span);
                    return new TExpr.Invalid(span);
                }
                canonicalNames.put(span, a);
                return new TExpr.Lit(Type.ACTION, a, span);
            }
            case TEXT:
                canonicalNames.put(span, Canonical.quote(text));
                return new TExpr.Lit(Type.TEXT, text, span);
            default:
                if (quoted) {
                    return new TExpr.Lit(Type.TEXT, text, span);
                }
                error("E101", "Unknown field `" + text + "`.", OutOfScope.hint(text), span);
                return new TExpr.Invalid(span);
        }
    }

    private TExpr team(String text, Span span, boolean quoted) {
        switch (catalog.team(text)) {
            case Catalog.TeamLookup.Found f -> {
                canonicalNames.put(span, Canonical.name(f.team().name()));
                return new TExpr.Lit(Type.TEAM, f.team(), span);
            }
            case Catalog.TeamLookup.Ambiguous a -> {
                error("E102", "`" + text + "` could be several teams: "
                        + String.join(", ", a.candidates().stream().map(TeamRef::name).toList()) + ".",
                        "Write the full name in quotes, for example \"" + a.candidates().get(0).name() + "\".", span);
                return new TExpr.Invalid(span);
            }
            case Catalog.TeamLookup.Unknown u -> {
                String outOfScope = quoted ? null : OutOfScope.hint(text);
                if (!quoted && (text.equals("stronger") || text.equals("weaker"))) {
                    error("E102", "`" + text + "` is a pov role, not a team.", OutOfScope.ROLE_AS_VALUE, span);
                } else if (outOfScope != null) {
                    // A bare word that isn't a team is usually a field the language doesn't have (`stage`, `player`).
                    error("E101", "Unknown field `" + text + "`.", outOfScope, span);
                } else if (!quoted && looksLikeVariable(text)) {
                    error("E104", "`" + text + "` isn't bound.", variable == null
                            ? "Bind it first, for example `pov " + text + " = any`."
                            : "The pov variable is `" + variable + "`.", span);
                } else {
                    error("E102", "Unknown team `" + text + "`.", u.suggestions().isEmpty() ? null
                            : "Did you mean " + String.join(" or ", u.suggestions()) + "?", span);
                }
                return new TExpr.Invalid(span);
            }
        }
    }

    /** Short lower-case names like {@code t} or {@code u2} read as variables, not as unknown teams. */
    private static boolean looksLikeVariable(String text) {
        return text.length() <= 2 && text.equals(lower(text)) && Character.isLetter(text.charAt(0));
    }

    // ---- capabilities and shape ------------------------------------------------------------------------------

    private void require(String capability, Span span) {
        if (catalog.has(capability) || !reportedCapabilities.add(capability + "@" + span)) {
            return;
        }
        String what = switch (capability) {
            case "rounds" -> "round scores, so `margin`, `overtime` and `rounds(t)` aren't available";
            case "picks" -> "map picks, so `picker` and `picks(t)` aren't available";
            case "bans" -> "bans, so `bans(t)` and `first_ban(t)` aren't available";
            case "veto_order" -> "veto order, so `veto[k]` isn't available";
            case "unplayed_maps" -> "unplayed maps, so `decider_map` isn't available";
            case "elo" -> "Elo ratings, so `control strength` and `elo(t)` aren't available";
            case "events" -> "events, so `event` isn't available";
            case "tier" -> "event tiers, so `tier` isn't available";
            case "lan" -> "LAN flags, so `lan` isn't available";
            case "map_order" -> "map order, so `map[n]` isn't available";
            default -> capability;
        };
        error("E501", "Dataset " + catalog.version() + " has no " + what + ".", null, span);
    }

    private void shapeChecks(TExpr where) {
        List<TExpr> terms = TExpr.topTerms(where);
        int guaranteed = format == null ? 1 : format.minMaps();
        for (TExpr t : terms) {
            guaranteed = Math.max(guaranteed, guarantee(t));
        }
        int max = format == null ? Format.BO5.maxMaps() : format.maxMaps();
        for (MapUse u : mapUses) {
            String ref = "map[" + u.number() + "]";
            if (u.number() < 1 || u.number() > max) {
                error("E302", ref + " can't exist: " + (format == null ? "no series has more than 5 maps"
                        : "a " + upper(format) + " has at most " + max + " maps") + ".", null, u.span());
                continue;
            }
            if (u.number() > guaranteed) {
                error("E303", ref + " isn't guaranteed to exist: " + whenMapExists(u.number()) + ".",
                        guardHint(u.number()), u.span());
            }
            if (u.picker()) {
                if (format == null) {
                    error("E306", "Who picked " + ref + " depends on the format: it's the decider in some formats.",
                            "Name the format in the grain: `series bo3`.", u.span());
                } else if (u.number() > format.lastPickedMap()) {
                    error("E304", ref + " of a " + upper(format) + " is the decider, which nobody picks.", null,
                            u.span());
                }
            }
        }
        if (!mapsGrainPickers.isEmpty() && !decidersRuledOut(terms)) {
            for (Span s : mapsGrainPickers) {
                error("E304", "Deciders have no picker, and these rows include deciders.",
                        format == Format.BO1 ? "Every BO1 map is a decider." : "Add `where not decider`.", s);
            }
        }
    }

    private String whenMapExists(int n) {
        if (format == Format.BO3 && n == 3) {
            return "a BO3 has a third map only when it goes 2-1";
        }
        if (format == Format.BO5 && n == 4) {
            return "a BO5 has a fourth map only when it goes 3-1 or 3-2";
        }
        if (format == Format.BO5 && n == 5) {
            return "a BO5 has a fifth map only when it goes 3-2";
        }
        if (format == null) {
            return "without a format, only map 1 always exists";
        }
        return "series don't always have " + n + " maps";
    }

    private String guardHint(int n) {
        if (format == Format.BO3 && n == 3) {
            return "Add `where score = 2-1`.";
        }
        if (format == Format.BO5 && n == 4) {
            return "Add `where score in {3-1, 3-2}`.";
        }
        if (format == Format.BO5 && n == 5) {
            return "Add `where score = 3-2`.";
        }
        if (format == null) {
            return "Name the format, for example `series bo3`, and add a guard such as `where maps_played >= " + n + "`.";
        }
        return "Add a guard such as `where maps_played >= " + n + "`.";
    }

    /** The maps a top-level {@code where} term guarantees exist, from score and maps_played guards. */
    private static int guarantee(TExpr term) {
        if (term instanceof TExpr.Compare c) {
            TExpr field = c.left();
            TExpr lit = c.right();
            CompareOp op = c.op();
            if (c.left() instanceof TExpr.Lit) {
                field = c.right();
                lit = c.left();
                op = op.flipped();
            }
            if (!(field instanceof TExpr.FieldRef f) || !(lit instanceof TExpr.Lit l)) {
                return 0;
            }
            if (f.field() == Field.SCORE && op == CompareOp.EQ && l.value() instanceof Score s) {
                return s.maps();
            }
            if (f.field() == Field.MAPS_PLAYED && l.value() instanceof Integer k) {
                return switch (op) {
                    case EQ, GE -> k;
                    case GT -> k + 1;
                    default -> 0;
                };
            }
            return 0;
        }
        if (term instanceof TExpr.In in && in.left() instanceof TExpr.FieldRef f && f.field() == Field.SCORE
                && in.right() instanceof TExpr.SetLit set) {
            int min = Integer.MAX_VALUE;
            for (TExpr item : set.items()) {
                if (item instanceof TExpr.Lit l && l.value() instanceof Score s) {
                    min = Math.min(min, s.maps());
                } else {
                    return 0;
                }
            }
            return min == Integer.MAX_VALUE ? 0 : min;
        }
        if (term instanceof TExpr.Between b && b.value() instanceof TExpr.FieldRef f && f.field() == Field.MAPS_PLAYED
                && b.low() instanceof TExpr.Lit l && l.value() instanceof Integer k) {
            return k;
        }
        return 0;
    }

    /** Whether top-level {@code where} terms rule out deciders at maps grain. */
    private boolean decidersRuledOut(List<TExpr> terms) {
        if (format == Format.BO1) {
            return false;
        }
        for (TExpr t : terms) {
            if (t instanceof TExpr.Not n && n.inner() instanceof TExpr.FieldRef f && f.field() == Field.DECIDER) {
                return true;
            }
            if (t instanceof TExpr.Compare c) {
                TExpr field = c.left();
                TExpr lit = c.right();
                CompareOp op = c.op();
                if (c.left() instanceof TExpr.Lit) {
                    field = c.right();
                    lit = c.left();
                    op = op.flipped();
                }
                if (!(field instanceof TExpr.FieldRef f) || !(lit instanceof TExpr.Lit l)) {
                    continue;
                }
                if (f.field() == Field.DECIDER && l.value() instanceof Boolean b
                        && ((op == CompareOp.EQ && !b) || (op == CompareOp.NEQ && b))) {
                    return true;
                }
                if (format != null && f.field() == Field.MAP_NUMBER && l.value() instanceof Integer k) {
                    int limit = format.lastPickedMap();
                    boolean ok = switch (op) {
                        case EQ, LE -> k <= limit;
                        case LT -> k <= limit + 1;
                        default -> false;
                    };
                    if (ok) {
                        return true;
                    }
                }
            }
            if (format != null && t instanceof TExpr.Between b && b.value() instanceof TExpr.FieldRef f
                    && f.field() == Field.MAP_NUMBER && b.high() instanceof TExpr.Lit l && l.value() instanceof Integer k
                    && k <= format.lastPickedMap()) {
                return true;
            }
        }
        return false;
    }

    /** E305 for a score literal no format allows. {@code scoreSide} says whether the score is the series' own. */
    private void scoreLiteral(TExpr scoreSide, TExpr literal) {
        if (!(literal instanceof TExpr.Lit l) || !(l.value() instanceof Score s)) {
            return;
        }
        boolean previous = scoreSide instanceof TExpr.Call c && c.function().equals("prev");
        List<Format> formats = previous || format == null ? List.of(Format.values()) : List.of(format);
        for (Format f : formats) {
            if (f.allows(s.high(), s.low())) {
                return;
            }
        }
        error("E305", "No series " + (formats.size() == 1 ? "in a " + upper(formats.get(0)) + " " : "") + "ends "
                + s + ".", formats.size() == 1 ? "A " + upper(formats.get(0)) + " ends " + scores(formats.get(0)) + "."
                : null, l.span());
    }

    private static String scores(Format f) {
        return switch (f) {
            case BO1 -> "1-0";
            case BO3 -> "2-0 or 2-1";
            case BO5 -> "3-0, 3-1 or 3-2";
        };
    }

    private void checkControl(TExpr measure, MeasureKind kind, Span control) {
        boolean ok = false;
        if (kind == MeasureKind.RATE && measure instanceof TExpr.Compare c && c.op() == CompareOp.EQ) {
            ok = isWinnerField(c.left()) && c.right().type().kind() == Kind.TEAM
                    || isWinnerField(c.right()) && c.left().type().kind() == Kind.TEAM;
        }
        if (!ok) {
            error("E401", "`control strength` needs a measure about a team winning.",
                    "For example `measure winner = t` or `measure map[2].winner = t`.", control);
        }
    }

    private boolean isWinnerField(TExpr e) {
        return e instanceof TExpr.FieldRef f && (f.field() == Field.WINNER || f.field() == Field.MAP_WINNER);
    }

    // ---- warnings ---------------------------------------------------------------------------------------------

    private void warnAboutConstruction(CheckedQuery.Pov pov, TExpr where, TExpr measure) {
        if (pov == null || !(pov.role() instanceof Role.Any) || !(measure instanceof TExpr.Compare c)) {
            return;
        }
        boolean aboutT = c.left() instanceof TExpr.Var && isResultField(c.right())
                || c.right() instanceof TExpr.Var && isResultField(c.left());
        boolean[] whereMentionsT = {false};
        TExpr.walk(where, e -> whereMentionsT[0] |= e instanceof TExpr.Var);
        if (aboutT && !whereMentionsT[0]) {
            warning("W101", "With `pov " + pov.variable() + " = any`, this rate is 50% by construction: every row "
                    + "has one winner and one loser.", "Add a condition about " + pov.variable() + " in `where`.",
                    c.span());
        }
    }

    /** W110, once, at the first history function: history can't reach back past the dataset's first series. */
    private void warnAboutHistory(TExpr where, TExpr measure, List<TExpr> keys) {
        List<TExpr> calls = new ArrayList<>();
        java.util.function.Consumer<TExpr> visit = e -> {
            if (e instanceof TExpr.Call c && List.of("prev", "days_since", "series", "streak").contains(c.function())) {
                calls.add(c);
            }
        };
        TExpr.walk(where, visit);
        TExpr.walk(measure, visit);
        keys.forEach(k -> TExpr.walk(k, visit));
        if (!calls.isEmpty()) {
            warning("W110", "History starts at the start of the dataset, so a team's first series in it have short or "
                    + "no history. Same-day series follow the dataset's tie-break order, which is the real start order "
                    + "only where match times are known.", "Rows without enough history are excluded and counted.",
                    calls.get(0).span());
        }
    }

    private static boolean isResultField(TExpr e) {
        return e instanceof TExpr.FieldRef f && switch (f.field()) {
            case WINNER, LOSER, MAP_WINNER, MAP_LOSER -> true;
            default -> false;
        };
    }

    private void warnAboutMissingTeams(CheckedQuery.Pov pov, TExpr where, TExpr measure) {
        List<TExpr.Lit> teams = new ArrayList<>();
        TExpr.walk(measure, e -> {
            if (e instanceof TExpr.Lit l && l.value() instanceof TeamRef) {
                teams.add(l);
            }
        });
        for (TExpr.Lit lit : teams) {
            TeamRef team = (TeamRef) lit.value();
            boolean required = pov != null && team.equals(pov.team());
            for (TExpr t : TExpr.topTerms(where)) {
                required |= requiresTeam(t, team);
            }
            if (!required) {
                warning("W109", team.name() + " doesn't have to play in these rows, so rows without it count as "
                        + "false.", "Add `where " + Canonical.name(team.name()) + " in teams`.", lit.span());
            }
        }
    }

    private static boolean requiresTeam(TExpr term, TeamRef team) {
        if (term instanceof TExpr.In in && in.left() instanceof TExpr.Lit l && team.equals(l.value())
                && in.right() instanceof TExpr.FieldRef f && f.field() == Field.TEAMS) {
            return true;
        }
        if (term instanceof TExpr.Compare c && c.op() == CompareOp.EQ) {
            for (TExpr[] sides : List.of(new TExpr[] {c.left(), c.right()}, new TExpr[] {c.right(), c.left()})) {
                if (sides[0] instanceof TExpr.FieldRef f) {
                    if (f.field() == Field.TEAMS && sides[1] instanceof TExpr.SetLit set
                            && set.items().stream().anyMatch(i -> i instanceof TExpr.Lit l && team.equals(l.value()))) {
                        return true;
                    }
                    if (isResultField(f) && sides[1] instanceof TExpr.Lit l && team.equals(l.value())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    // ---- helpers ------------------------------------------------------------------------------------------------

    private void error(String code, String message, String hint, Span span) {
        errors.add(new Diagnostic(code, message, hint, span));
    }

    private void warning(String code, String message, String hint, Span span) {
        warnings.add(new Diagnostic(code, message, hint, span));
    }

    private static String article(Type t) {
        String d = t.describe();
        return (d.matches("(?i)^[aeiou].*") ? "an " : "a ") + d;
    }

    private static String upper(Format f) {
        return f.name();
    }

    private static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }
}
