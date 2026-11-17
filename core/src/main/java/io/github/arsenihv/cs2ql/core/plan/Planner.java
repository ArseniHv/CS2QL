package io.github.arsenihv.cs2ql.core.plan;

import io.github.arsenihv.cs2ql.core.Diagnostic;
import io.github.arsenihv.cs2ql.core.Format;
import io.github.arsenihv.cs2ql.core.Span;
import io.github.arsenihv.cs2ql.core.ast.Expr.CompareOp;
import io.github.arsenihv.cs2ql.core.ast.Query.Grain;
import io.github.arsenihv.cs2ql.core.check.CheckedQuery;
import io.github.arsenihv.cs2ql.core.check.Field;
import io.github.arsenihv.cs2ql.core.check.TExpr;
import io.github.arsenihv.cs2ql.core.check.Values.Score;
import io.github.arsenihv.cs2ql.core.check.Values.TeamRef;
import io.github.arsenihv.cs2ql.core.plan.Plan.Column;
import io.github.arsenihv.cs2ql.core.plan.Plan.Key;
import io.github.arsenihv.cs2ql.core.plan.Plan.PExpr;
import io.github.arsenihv.cs2ql.core.plan.Plan.Param;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Checked query to logical plan. Milestone 3 plans filters, rates, counts, averages, group keys and
 * {@code map[n]} fields. Roles, patterns, history, team functions, vetoes and {@code control strength} pass
 * semantic analysis but stop here with E901 until Milestones 4 and 5 add them.
 */
public final class Planner {

    /** A plan, or E901 errors for features this build can't run yet. */
    public record Result(Plan plan, List<Diagnostic> errors) {
    }

    private final CheckedQuery query;
    private final Map<String, Column> columns = new LinkedHashMap<>();
    private final TreeSet<Integer> mapJoins = new TreeSet<>();
    private final List<Param> params = new ArrayList<>();
    private final Map<String, Integer> paramNumbers = new LinkedHashMap<>();
    private final List<Diagnostic> errors = new ArrayList<>();
    private boolean events;

    private Planner(CheckedQuery query) {
        this.query = query;
    }

    public static Result plan(CheckedQuery query) {
        return new Planner(query).run();
    }

    private Result run() {
        if (query.pov() != null) {
            unsupported("`pov` roles", query.pov().role().span(), "Milestone 4");
        }
        if (query.controlStrength()) {
            unsupported("`control strength`", null, "Milestone 5");
        }
        boolean maps = query.grain() == Grain.Kind.MAPS;
        column(new Column("series_id", maps ? "m.series_id" : "s.id", null));
        column(new Column("date", "s.played_on", null));

        PExpr where = query.where() == null ? null : expr(query.where());
        List<Column> whereGaps = gaps(where);
        PExpr measure = query.measure() == null ? null : expr(query.measure());
        List<Column> measureGaps = gaps(measure);

        List<Key> keys = new ArrayList<>();
        int alias = 0;
        for (CheckedQuery.Key k : query.keys()) {
            if (k.expr() instanceof TExpr.FieldRef f) {
                keys.add(new Key(k.label(), f.type(), fieldColumns(f), null, null));
            } else {
                alias++;
                keys.add(new Key(k.label(), k.expr().type(), List.of(), expr(k.expr()), "key" + alias));
            }
        }
        if (!errors.isEmpty()) {
            return new Result(null, List.copyOf(errors));
        }
        Plan plan = new Plan(query.grain(), query.format(), List.copyOf(mapJoins), events,
                List.copyOf(columns.values()), where, whereGaps, query.measureKind(), measure, measureGaps,
                List.copyOf(keys), List.copyOf(params));
        return new Result(plan, List.of());
    }

    // ---- expressions --------------------------------------------------------------------------------------------

    private PExpr expr(TExpr e) {
        return switch (e) {
            case TExpr.Lit l -> literal(l);
            case TExpr.FieldRef f -> {
                List<Column> cols = fieldColumns(f);
                if (cols.size() != 1) {
                    yield unsupported("`" + f.field().word() + "` on its own", f.span(), "a later milestone");
                }
                yield new PExpr.Col(cols.get(0));
            }
            case TExpr.Compare c -> compare(c);
            case TExpr.In i -> in(i);
            case TExpr.Contains c -> new PExpr.Contains(expr(c.left()), arg("TEXT", c.text()));
            case TExpr.Between b -> new PExpr.Between(expr(b.value()), expr(b.low()), expr(b.high()));
            case TExpr.And a -> new PExpr.Logic(true, a.terms().stream().map(this::expr).toList());
            case TExpr.Or o -> new PExpr.Logic(false, o.terms().stream().map(this::expr).toList());
            case TExpr.Not n -> new PExpr.Not(expr(n.inner()));
            case TExpr.Var v -> unsupported("`pov` variables", v.span(), "Milestone 4");
            case TExpr.Call c -> unsupported("`" + c.function() + "(...)`", c.span(), "Milestone 4");
            case TExpr.Match m -> unsupported("Patterns (`~`)", m.span(), "Milestone 4");
            case TExpr.Veto v -> unsupported("`veto[k]`", v.span(), "Milestone 4");
            case TExpr.SetLit s -> unsupported("A set here", s.span(), "a later milestone");
            case TExpr.Invalid i -> throw new IllegalStateException("Planning an expression with errors at " + i.span());
        };
    }

    private PExpr literal(TExpr.Lit l) {
        return switch (l.type().kind()) {
            case INT -> arg("INT", l.value());
            case DATE -> arg("DATE", l.value());
            case TEAM -> arg("TEAM", ((TeamRef) l.value()).id());
            case MAP, TIER, TEXT -> arg("TEXT", l.value());
            case FORMAT -> new PExpr.Inline("'" + ((Format) l.value()).word() + "'");
            case BOOL -> new PExpr.Inline(l.value().toString());
            default -> unsupported("A " + l.type().describe() + " value here", l.span(), "a later milestone");
        };
    }

    private PExpr compare(TExpr.Compare c) {
        TExpr left = c.left();
        TExpr right = c.right();
        if (right instanceof TExpr.FieldRef rf && (rf.field() == Field.SCORE || rf.field() == Field.TEAMS)) {
            left = c.right();
            right = c.left();
        }
        if (left instanceof TExpr.FieldRef f && f.field() == Field.SCORE) {
            if (!(right instanceof TExpr.Lit lit && lit.value() instanceof Score s)) {
                return unsupported("Comparing two scores", c.span(), "a later milestone");
            }
            PExpr same = scoreEquals(f, s);
            return c.op() == CompareOp.EQ ? same : new PExpr.Not(same);
        }
        if (left instanceof TExpr.FieldRef f && f.field() == Field.TEAMS) {
            if (!(right instanceof TExpr.SetLit set)) {
                return unsupported("Comparing `teams` with this", c.span(), "a later milestone");
            }
            PExpr same = teamsEqual(f, set);
            return c.op() == CompareOp.EQ ? same : new PExpr.Not(same);
        }
        if (c.left().type().isSet()) {
            return unsupported("Comparing sets", c.span(), "a later milestone");
        }
        String op = switch (c.op()) {
            case EQ -> "=";
            case NEQ -> "<>";
            case LT -> "<";
            case LE -> "<=";
            case GT -> ">";
            case GE -> ">=";
        };
        return new PExpr.Cmp(op, expr(c.left()), expr(c.right()));
    }

    /** {@code score = 2-1} is unordered: the winner's maps, then the loser's. */
    private PExpr scoreEquals(TExpr.FieldRef score, Score s) {
        List<Column> cols = fieldColumns(score);
        return new PExpr.Logic(true, List.of(
                new PExpr.Cmp("=", new PExpr.Col(cols.get(0)), arg("INT", s.high())),
                new PExpr.Cmp("=", new PExpr.Col(cols.get(1)), arg("INT", s.low()))));
    }

    /** {@code teams = {A, B}}: exactly these two teams, in either slot. */
    private PExpr teamsEqual(TExpr.FieldRef teams, TExpr.SetLit set) {
        List<Column> cols = fieldColumns(teams);
        if (set.items().size() != 2) {
            return new PExpr.Inline("false");  // a series always has exactly two teams
        }
        PExpr a = new PExpr.Col(cols.get(0));
        PExpr b = new PExpr.Col(cols.get(1));
        PExpr x = expr(set.items().get(0));
        PExpr y = expr(set.items().get(1));
        return new PExpr.Logic(false, List.of(
                new PExpr.Logic(true, List.of(new PExpr.Cmp("=", a, x), new PExpr.Cmp("=", b, y))),
                new PExpr.Logic(true, List.of(new PExpr.Cmp("=", a, y), new PExpr.Cmp("=", b, x)))));
    }

    private PExpr in(TExpr.In i) {
        if (i.right() instanceof TExpr.FieldRef f && f.field() == Field.TEAMS) {
            List<Column> cols = fieldColumns(f);
            return new PExpr.InList(expr(i.left()), List.of(new PExpr.Col(cols.get(0)), new PExpr.Col(cols.get(1))));
        }
        if (!(i.right() instanceof TExpr.SetLit set)) {
            return unsupported("`in` with this set", i.right().span(), "Milestone 4");
        }
        if (i.left() instanceof TExpr.FieldRef f && f.field() == Field.SCORE) {
            List<Column> cols = fieldColumns(f);
            List<PExpr> rows = new ArrayList<>();
            for (TExpr item : set.items()) {
                Score s = (Score) ((TExpr.Lit) item).value();
                rows.add(new PExpr.Row(List.of(arg("INT", s.high()), arg("INT", s.low()))));
            }
            return new PExpr.InList(new PExpr.Row(List.of(new PExpr.Col(cols.get(0)), new PExpr.Col(cols.get(1)))), rows);
        }
        return new PExpr.InList(expr(i.left()), set.items().stream().map(this::expr).toList());
    }

    /** Bind parameters are shared when the same value appears twice, as in docs/examples.md Q06. */
    private PExpr arg(String kind, Object value) {
        String key = kind + ":" + value;
        Integer n = paramNumbers.get(key);
        if (n == null) {
            params.add(new Param(kind, value instanceof LocalDate d ? d : value));
            n = params.size();
            paramNumbers.put(key, n);
        }
        return new PExpr.Arg(n);
    }

    // ---- columns ------------------------------------------------------------------------------------------------

    private List<Column> fieldColumns(TExpr.FieldRef f) {
        boolean maps = query.grain() == Grain.Kind.MAPS;
        Integer n = f.map();
        String a = n == null ? "m" : "m" + n;
        String p = n == null ? "" : "map" + n + "_";
        if (n != null) {
            mapJoins.add(n);
        }
        String otherTeam = "CASE WHEN %s = s.team_a_id THEN s.team_b_id ELSE s.team_a_id END";
        return switch (f.field()) {
            case DATE -> one("date", "s.played_on", null);
            case YEAR -> one("year", "extract(year FROM s.played_on)::int", null);
            case FORMAT -> one("format", "s.format", null);
            case SCORE -> List.of(column(new Column("score_won", "greatest(s.maps_a, s.maps_b)", null)),
                    column(new Column("score_lost", "least(s.maps_a, s.maps_b)", null)));
            case MAPS_PLAYED -> one("maps_played", "s.maps_a + s.maps_b", null);
            case WINNER -> one(maps ? "series_winner" : "winner", "s.winner_id", null);
            case LOSER -> one(maps ? "series_loser" : "loser", otherTeam.formatted("s.winner_id"), null);
            case TEAMS -> List.of(column(new Column("team_a", "s.team_a_id", null)),
                    column(new Column("team_b", "s.team_b_id", null)));
            case EVENT -> event("event", "e.name", "no event");
            case TIER -> event("tier", "e.tier", "no tier");
            case LAN -> event("lan", "e.is_lan", "no LAN flag");
            case DECIDER_MAP -> one("decider_map",
                    "(SELECT d.map_name FROM maps d WHERE d.series_id = s.id AND d.is_decider)", "no decider map");
            case MAP_NAME -> one(p + "name", a + ".map_name", null);
            case MAP_NUMBER -> one(p + "number", a + ".number", null);
            case MAP_WINNER -> one(p + "winner", a + ".winner_id", null);
            case MAP_LOSER -> one(p + "loser", otherTeam.formatted(a + ".winner_id"), null);
            case PICKER -> one(p + "picker", a + ".picker_team_id", "no picker");
            case DECIDER -> one(p + "decider", a + ".is_decider", null);
            case MARGIN -> one(p + "margin", "abs(" + a + ".score_a - " + a + ".score_b)", "no rounds");
            case OVERTIME -> one(p + "overtime", a + ".score_a + " + a + ".score_b > 24", "no rounds");
        };
    }

    private List<Column> one(String name, String sql, String gap) {
        return List.of(column(new Column(name, sql, gap)));
    }

    private List<Column> event(String name, String sql, String gap) {
        events = true;
        return one(name, sql, gap);
    }

    private Column column(Column c) {
        return columns.computeIfAbsent(c.name(), k -> c);
    }

    /** Columns in this expression that can be missing, in order of first use. */
    private static List<Column> gaps(PExpr e) {
        List<Column> out = new ArrayList<>();
        collect(e, out);
        return List.copyOf(out);
    }

    private static void collect(PExpr e, List<Column> out) {
        switch (e) {
            case null -> { }
            case PExpr.Col c -> {
                if (c.column().gap() != null && !out.contains(c.column())) {
                    out.add(c.column());
                }
            }
            case PExpr.Cmp c -> {
                collect(c.left(), out);
                collect(c.right(), out);
            }
            case PExpr.InList i -> {
                collect(i.left(), out);
                i.items().forEach(x -> collect(x, out));
            }
            case PExpr.Row r -> r.items().forEach(x -> collect(x, out));
            case PExpr.Between b -> {
                collect(b.value(), out);
                collect(b.low(), out);
                collect(b.high(), out);
            }
            case PExpr.Contains c -> {
                collect(c.text(), out);
                collect(c.needle(), out);
            }
            case PExpr.Logic l -> l.terms().forEach(x -> collect(x, out));
            case PExpr.Not n -> collect(n.inner(), out);
            case PExpr.Arg a -> { }
            case PExpr.Inline i -> { }
        }
    }

    /** E901: a temporary code while v1 is built in stages (docs/decisions.md). It goes away in Milestone 5. */
    private PExpr unsupported(String what, Span span, String when) {
        Diagnostic d = new Diagnostic("E901", "Not supported by this build yet: " + what + ".",
                "It arrives in " + when + ".", span);
        if (!errors.contains(d)) {
            errors.add(d);
        }
        return new PExpr.Inline("NULL");
    }
}
