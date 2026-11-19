package io.github.arsenihv.cs2ql.core.plan;

import io.github.arsenihv.cs2ql.core.Format;
import io.github.arsenihv.cs2ql.core.Span;
import io.github.arsenihv.cs2ql.core.ast.Expr.CompareOp;
import io.github.arsenihv.cs2ql.core.ast.Query.Grain;
import io.github.arsenihv.cs2ql.core.ast.Role;
import io.github.arsenihv.cs2ql.core.check.CheckedQuery;
import io.github.arsenihv.cs2ql.core.check.Field;
import io.github.arsenihv.cs2ql.core.check.TExpr;
import io.github.arsenihv.cs2ql.core.check.Type;
import io.github.arsenihv.cs2ql.core.check.Values.Score;
import io.github.arsenihv.cs2ql.core.check.Values.TeamRef;
import io.github.arsenihv.cs2ql.core.model.ScenarioModel;
import io.github.arsenihv.cs2ql.core.plan.Plan.Column;
import io.github.arsenihv.cs2ql.core.plan.Plan.Key;
import io.github.arsenihv.cs2ql.core.plan.Plan.PExpr;
import io.github.arsenihv.cs2ql.core.plan.Plan.Param;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Checked query to logical plan: filters, rates, counts, averages, group keys, {@code map[n]} fields, {@code pov}
 * roles, team functions, patterns, history, {@code veto[k]} and {@code control strength}. For a rate it also plans
 * what the per-row query needs for the baseline model: the model columns and the model's inputs.
 *
 * <p>The role is bound in the scan as a lateral join, {@code pov(t)}, that gives two rows per series for
 * {@code any} and one otherwise. Team functions then read the team as {@code pov.t}. History functions join a
 * {@code history} CTE, computed with window functions over every format, once per team expression.
 */
public final class Planner {


    private static final String NO_PREVIOUS = "no previous series";
    private static final String NO_RATING = "no rating";
    private static final String RATING_A = "LEFT JOIN team_strength ra ON ra.series_id = s.id AND ra.team_id = s.team_a_id";
    private static final String RATING_B = "LEFT JOIN team_strength rb ON rb.series_id = s.id AND rb.team_id = s.team_b_id";

    /** Names the generated SQL uses itself, so a pov variable with one of them gets a prefix. */
    private static final Set<String> INTERNAL = Set.of("series_id", "date", "k", "n", "mean", "kept", "measure",
            "excluded", "first_date", "last_date", "key1", "key2", "s", "m", "e", "pov", "x", "v", "r", "ra", "rb");

    private final CheckedQuery query;
    private final Map<String, Column> columns = new LinkedHashMap<>();
    private final TreeSet<Integer> mapJoins = new TreeSet<>();
    private final List<String> joins = new ArrayList<>();
    private final List<String> filters = new ArrayList<>();
    private final TreeSet<String> historyMembers = new TreeSet<>();
    private final TreeSet<Integer> historyWindows = new TreeSet<>();
    private final Map<String, Plan.HistoryJoin> historyJoins = new LinkedHashMap<>();
    private final List<Param> params = new ArrayList<>();
    private final Map<String, Integer> paramNumbers = new LinkedHashMap<>();
    private boolean events;
    private boolean streak;
    private Column role;

    private Planner(CheckedQuery query) {
        this.query = query;
    }

    /** Plans a checked query with no baseline inputs (a test convenience). */
    public static Plan plan(CheckedQuery query) {
        return plan(query, List.of());
    }

    /** Plans a checked query, with the baseline model's inputs computed in the per-row query. */
    public static Plan plan(CheckedQuery query, List<ScenarioModel.Input> inputs) {
        return new Planner(query).run(inputs);
    }

    private Plan run(List<ScenarioModel.Input> modelInputs) {
        boolean maps = query.grain() == Grain.Kind.MAPS;
        column(new Column("series_id", maps ? "m.series_id" : "s.id", null));
        column(new Column("date", "s.played_on", null));
        if (query.pov() != null) {
            role(query.pov());
        }

        PExpr where = query.where() == null ? null : expr(query.where());
        List<Column> whereGaps = withoutRole(gaps(where));
        PExpr measure = query.measure() == null ? null : expr(query.measure());
        List<Column> measureGaps = new ArrayList<>(withoutRole(gaps(measure)));
        if (query.controlStrength()) {
            // Both teams need a rating. The difference is what the strength strata are cut by.
            join(RATING_A);
            join(RATING_B);
            measureGaps.add(column(new Column("elo_gap", "ra.rating_before - rb.rating_before", NO_RATING)));
        }

        List<Key> keys = new ArrayList<>();
        int alias = 0;
        for (CheckedQuery.Key k : query.keys()) {
            if (k.expr() instanceof TExpr.FieldRef f) {
                keys.add(new Key(k.label(), f.type(), fieldColumns(f), null, null));
            } else if (k.expr() instanceof TExpr.Call c && isScoreCall(c)) {
                keys.add(new Key(k.label(), c.type(), scoreCallColumns(c), null, null));
            } else {
                alias++;
                keys.add(new Key(k.label(), k.expr().type(), List.of(), expr(k.expr()), "key" + alias));
            }
        }
        // The per-row query: model columns, and the model's inputs. Every input is part of the query already, so
        // planning it adds no column, join or parameter to the SQL users see.
        int before = columns.size() + joins.size() + params.size() + mapJoins.size();
        List<Plan.ModelInput> inputs = new ArrayList<>();
        for (ScenarioModel.Input in : modelInputs) {
            inputs.add(new Plan.ModelInput(in.name(), expr(in.expr())));
        }
        if (columns.size() + joins.size() + params.size() + mapJoins.size() != before) {
            throw new IllegalStateException("A baseline input changed the query's own SQL");
        }
        List<Column> model = new ArrayList<>();
        if (query.measureKind() == CheckedQuery.MeasureKind.RATE) {
            model.add(new Column("model_team_a", "s.team_a_id", null));
            model.add(new Column("model_team_b", "s.team_b_id", null));
            model.add(new Column("model_format", "s.format", null));
            model.add(new Column("model_seq", "(SELECT string_agg(CASE WHEN x.winner_id = s.team_a_id THEN 'A' ELSE 'B'"
                    + " END, '' ORDER BY x.number) FROM maps x WHERE x.series_id = s.id AND x.played)", null));
            if (maps) {
                model.add(new Column("model_map", "m.number", null));
            }
            if (query.controlStrength()) {
                model.add(new Column("model_elo_a", "ra.rating_before", null));
                model.add(new Column("model_elo_b", "rb.rating_before", null));
            }
        }
        Plan.History history = historyJoins.isEmpty() ? null : new Plan.History(streak, List.copyOf(historyMembers),
                List.copyOf(historyWindows), List.copyOf(historyJoins.values()));
        Plan plan = new Plan(query.grain(), query.format(), List.copyOf(mapJoins), List.copyOf(joins), events,
                history, List.copyOf(filters), role, List.copyOf(columns.values()), where, whereGaps,
                query.measureKind(), measure, List.copyOf(measureGaps), List.copyOf(keys), List.copyOf(params),
                List.copyOf(model), List.copyOf(inputs));
        return plan;
    }

    private void join(String sql) {
        if (!joins.contains(sql)) {
            joins.add(sql);
        }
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
            case TExpr.Var v -> new PExpr.Col(role);
            case TExpr.Call c -> {
                if (isScoreCall(c)) {
                    yield unsupported("A score on its own", c.span(), "a later milestone");
                }
                yield new PExpr.Col(call(c));
            }
            // The pattern passed the pattern grammar (E204), so it's safe to bind. Anchoring makes it match whole.
            case TExpr.Match m -> new PExpr.Cmp("~", expr(m.left()), arg("TEXT", "^(" + m.pattern() + ")$"));
            case TExpr.Veto v -> new PExpr.Col(veto(v));
            case TExpr.SetLit s -> setValue(s);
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
            case ACTION -> new PExpr.Inline("'" + l.value() + "'");
            case BOOL -> new PExpr.Inline(l.value().toString());
            default -> unsupported("A " + l.type().describe() + " value here", l.span(), "a later milestone");
        };
    }

    private PExpr compare(TExpr.Compare c) {
        TExpr left = c.left();
        TExpr right = c.right();
        if (right instanceof TExpr.FieldRef rf && (rf.field() == Field.SCORE || rf.field() == Field.TEAMS)
                || right instanceof TExpr.Call rc && isScoreCall(rc)) {
            left = c.right();
            right = c.left();
        }
        if (left.type().kind() == Type.Kind.SCORE && !(left instanceof TExpr.Lit)) {
            boolean ordered = left instanceof TExpr.Call;
            PExpr same = new PExpr.Cmp("=", new PExpr.Row(scoreValue(left, ordered)),
                    new PExpr.Row(scoreValue(right, ordered)));
            if (right instanceof TExpr.Lit) {
                List<PExpr> l = scoreValue(left, ordered);
                List<PExpr> r = scoreValue(right, ordered);
                same = new PExpr.Logic(true, List.of(new PExpr.Cmp("=", l.get(0), r.get(0)),
                        new PExpr.Cmp("=", l.get(1), r.get(1))));
            }
            return c.op() == CompareOp.EQ ? same : new PExpr.Not(same);
        }
        if (left instanceof TExpr.FieldRef f && f.field() == Field.TEAMS && right instanceof TExpr.SetLit set) {
            PExpr same = teamsEqual(f, set);
            return c.op() == CompareOp.EQ ? same : new PExpr.Not(same);
        }
        if (c.left().type().isSet()) {
            PExpr same = new PExpr.SameSet(setValue(c.left()), setValue(c.right()));
            return c.op() == CompareOp.EQ ? same : new PExpr.Not(same);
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

    /**
     * A score as two values. {@code score = 2-1} is unordered: the winner's maps, then the loser's. {@code score(t)}
     * and {@code prev(t).score} are ordered from t's side, so a literal compared with them keeps its order.
     */
    private List<PExpr> scoreValue(TExpr e, boolean ordered) {
        if (e instanceof TExpr.Lit lit && lit.value() instanceof Score s) {
            return ordered ? List.of(arg("INT", s.first()), arg("INT", s.second()))
                    : List.of(arg("INT", s.high()), arg("INT", s.low()));
        }
        List<Column> cols = e instanceof TExpr.FieldRef f ? fieldColumns(f)
                : e instanceof TExpr.Call c && isScoreCall(c) ? scoreCallColumns(c) : null;
        if (cols == null) {
            return List.of(unsupported("This score", e.span(), "a later milestone"), new PExpr.Inline("NULL"));
        }
        return List.of(new PExpr.Col(cols.get(0)), new PExpr.Col(cols.get(1)));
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
            return new PExpr.AnyOf(expr(i.left()), setValue(i.right()));
        }
        if (i.left().type().kind() == Type.Kind.SCORE) {
            boolean ordered = i.left() instanceof TExpr.Call;
            List<PExpr> rows = new ArrayList<>();
            for (TExpr item : set.items()) {
                rows.add(new PExpr.Row(scoreValue(item, ordered)));
            }
            return new PExpr.InList(new PExpr.Row(scoreValue(i.left(), ordered)), rows);
        }
        return new PExpr.InList(expr(i.left()), set.items().stream().map(this::expr).toList());
    }

    /** A set as an array: a set literal, {@code teams}, {@code picks(t)} or {@code bans(t)}. */
    private PExpr setValue(TExpr e) {
        String type = e.type().element() == Type.Kind.TEAM ? "int" : "text";
        return switch (e) {
            case TExpr.SetLit s -> new PExpr.Array(s.items().stream().map(this::expr).toList(), type);
            case TExpr.FieldRef f when f.field() == Field.TEAMS -> new PExpr.Array(
                    fieldColumns(f).stream().<PExpr>map(PExpr.Col::new).toList(), type);
            default -> expr(e);
        };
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

    private String argSql(String kind, Object value) {
        return "$" + ((PExpr.Arg) arg(kind, value)).number();
    }

    // ---- roles --------------------------------------------------------------------------------------------------

    /**
     * Binds the role as {@code pov(t)}: the team (for {@code any}, both teams) of each row. A role the data can
     * leave undefined, such as an unknown picker or tied ratings, has a gap: those rows are excluded and counted.
     */
    private void role(CheckedQuery.Pov pov) {
        boolean maps = query.grain() == Grain.Kind.MAPS;
        String value;
        String gap = null;
        switch (pov.role()) {
            case Role.Any any -> value = null;
            case Role.Result r -> {
                String winner = maps ? "m.winner_id" : "s.winner_id";
                value = r.winner() ? winner : otherTeam(winner);
            }
            case Role.Strength st -> {
                join(RATING_A);
                join(RATING_B);
                String cmp = st.stronger() ? " > " : " < ";
                value = "CASE WHEN ra.rating_before" + cmp + "rb.rating_before THEN s.team_a_id"
                        + " WHEN rb.rating_before" + cmp + "ra.rating_before THEN s.team_b_id END";
                gap = st.stronger() ? "no stronger team" : "no weaker team";
            }
            case Role.Picker pk -> {
                value = "m.picker_team_id";
                gap = "no picker";
            }
            case Role.MapRole mr -> {
                mapJoins.add(mr.number());
                String m = "m" + mr.number();
                value = switch (mr.field()) {
                    case "winner" -> m + ".winner_id";
                    case "loser" -> otherTeam(m + ".winner_id");
                    default -> m + ".picker_team_id";
                };
                gap = mr.field().equals("picker") ? "no picker" : null;
            }
            case Role.Team t -> {
                value = argSql("TEAM", pov.team().id());
                filters.add(value + " IN (s.team_a_id, s.team_b_id)");
            }
        }
        String name = INTERNAL.contains(pov.variable()) ? "pov_" + pov.variable() : pov.variable();
        joins.add(value == null ? "CROSS JOIN LATERAL (VALUES (s.team_a_id), (s.team_b_id)) AS pov(" + name + ")"
                : "CROSS JOIN LATERAL (VALUES (" + value + ")) AS pov(" + name + ")");
        role = column(new Column(name, "pov." + name, gap));
    }

    /** The role's gap is counted on its own, before any other reason. */
    private List<Column> withoutRole(List<Column> gaps) {
        return gaps.stream().filter(c -> c != role).toList();
    }

    private static String otherTeam(String team) {
        return "CASE WHEN " + team + " = s.team_a_id THEN s.team_b_id ELSE s.team_a_id END";
    }

    // ---- team functions -----------------------------------------------------------------------------------------

    private static boolean isScoreCall(TExpr.Call c) {
        return c.function().equals("score") && c.member() == null || "score".equals(c.member());
    }

    /** {@code score(t)} or {@code prev(t).score}: t's maps, then the opponent's. */
    private List<Column> scoreCallColumns(TExpr.Call c) {
        TExpr team = c.args().get(0);
        String slug = slug(team);
        if (c.function().equals("prev")) {
            String h = history(team);
            historyMembers.add("prev_maps_for");
            historyMembers.add("prev_maps_against");
            return List.of(column(new Column("prev_" + slug + "_maps_for", h + ".prev_maps_for", NO_PREVIOUS)),
                    column(new Column("prev_" + slug + "_maps_against", h + ".prev_maps_against", NO_PREVIOUS)));
        }
        String t = teamSql(team);
        String gap = teamGap(team);
        return List.of(
                column(new Column("score_" + slug + "_for",
                        "CASE " + t + " WHEN s.team_a_id THEN s.maps_a WHEN s.team_b_id THEN s.maps_b END", gap)),
                column(new Column("score_" + slug + "_against",
                        "CASE " + t + " WHEN s.team_a_id THEN s.maps_b WHEN s.team_b_id THEN s.maps_a END", gap)));
    }

    /** A team function as one column. A function of a team that isn't in the series is missing, never guessed. */
    private Column call(TExpr.Call c) {
        if (c.function().equals("days_since")) {
            TExpr team = ((TExpr.Call) c.args().get(0)).args().get(0);
            String h = history(team);
            historyMembers.add("prev_played_on");
            return column(new Column("days_since_prev_" + slug(team), "s.played_on - " + h + ".prev_played_on",
                    NO_PREVIOUS));
        }
        TExpr team = c.args().get(0);
        String slug = slug(team);
        if (c.member() != null) {
            String member = switch (c.member()) {
                case "won", "lost" -> "prev_won";
                case "date" -> "prev_played_on";
                case "format" -> "prev_format";
                case "opponent" -> "prev_opponent_id";
                case "maps" -> "prev_map_seq";
                default -> throw new IllegalStateException("prev(t)." + c.member() + " has two columns");
            };
            historyMembers.add(member);
            String sql = (c.member().equals("lost") ? "NOT " : "") + history(team) + "." + member;
            return column(new Column("prev_" + slug + "_" + c.member(), sql, NO_PREVIOUS));
        }
        String t = teamSql(team);
        String gap = teamGap(team);
        String plays = t + " IN (s.team_a_id, s.team_b_id)";
        return switch (c.function()) {
            case "opponent" -> column(new Column("opponent_" + slug,
                    "CASE " + t + " WHEN s.team_a_id THEN s.team_b_id WHEN s.team_b_id THEN s.team_a_id END", gap));
            case "maps" -> column(new Column("maps_" + slug, "CASE WHEN " + plays + " THEN (SELECT string_agg(CASE "
                    + "WHEN x.winner_id = " + t + " THEN 'W' ELSE 'L' END, '' ORDER BY x.number) FROM maps x "
                    + "WHERE x.series_id = s.id AND x.played) END", gap));
            case "series" -> {
                int n = (Integer) ((TExpr.Lit) c.args().get(1)).value();
                historyWindows.add(n);
                String h = history(team);
                yield column(new Column("series_" + slug + "_" + n, "CASE WHEN " + h + ".last_" + n + "_len = " + n
                        + " THEN " + h + ".last_" + n + " END", "short history"));
            }
            case "streak" -> {
                streak = true;
                historyMembers.add("streak");
                yield column(new Column("streak_" + slug, history(team) + ".streak", gap));
            }
            case "elo" -> column(new Column("elo_" + slug, "(SELECT round(r.rating_before)::int FROM team_strength r "
                    + "WHERE r.series_id = s.id AND r.team_id = " + t + ")", "no rating"));
            case "picks" -> column(new Column("picks_" + slug, "CASE WHEN " + plays + " AND NOT EXISTS (SELECT 1 "
                    + "FROM maps x WHERE x.series_id = s.id AND x.played AND NOT x.is_decider AND x.picker_team_id "
                    + "IS NULL) THEN ARRAY(SELECT x.map_name FROM maps x WHERE x.series_id = s.id AND "
                    + "x.picker_team_id = " + t + " ORDER BY x.number) END", "no picker"));
            case "bans" -> column(new Column("bans_" + slug, "CASE WHEN " + plays + " AND EXISTS (SELECT 1 FROM "
                    + "veto_steps v WHERE v.series_id = s.id) THEN ARRAY(SELECT v.map_name FROM veto_steps v WHERE "
                    + "v.series_id = s.id AND v.team_id = " + t + " AND v.action = 'ban' ORDER BY v.step) END",
                    "no veto"));
            case "first_ban" -> column(new Column("first_ban_" + slug, "(SELECT v.map_name FROM veto_steps v WHERE "
                    + "v.series_id = s.id AND v.team_id = " + t + " AND v.action = 'ban' ORDER BY v.step LIMIT 1)",
                    "no ban"));
            case "rounds" -> column(new Column("rounds_" + slug,
                    "CASE " + t + " WHEN s.team_a_id THEN m.score_a WHEN s.team_b_id THEN m.score_b END", "no rounds"));
            default -> throw new IllegalStateException("Unknown team function " + c.function());
        };
    }

    /** The alias of the {@code history} join for this team, added on first use. */
    private String history(TExpr team) {
        String t = teamSql(team);
        Plan.HistoryJoin j = historyJoins.get(t);
        if (j == null) {
            j = new Plan.HistoryJoin("h" + (historyJoins.size() + 1), t);
            historyJoins.put(t, j);
        }
        return j.alias();
    }

    /** SQL over the scan's tables for a team expression. */
    private String teamSql(TExpr team) {
        return switch (team) {
            case TExpr.Var v -> role.sql();
            case TExpr.Lit l -> argSql("TEAM", ((TeamRef) l.value()).id());
            case TExpr.FieldRef f -> fieldColumns(f).get(0).sql();
            case TExpr.Call c -> call(c).sql();
            case TExpr.Veto v -> veto(v).sql();
            default -> throw new IllegalStateException("Not a team expression: " + team);
        };
    }

    /** Why a team expression can be missing. The role's own gap is counted separately, first. */
    private String teamGap(TExpr team) {
        return switch (team) {
            case TExpr.Var v -> null;
            case TExpr.Lit l -> "team not in series";
            case TExpr.FieldRef f -> fieldColumns(f).get(0).gap();
            case TExpr.Call c -> call(c).gap();
            case TExpr.Veto v -> veto(v).gap();
            default -> null;
        };
    }

    /** A short name for a team expression in column names: {@code t}, {@code vitality}, {@code map1_winner}. */
    private String slug(TExpr team) {
        return switch (team) {
            case TExpr.Var v -> role.name();
            case TExpr.Lit l -> ((TeamRef) l.value()).name().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_")
                    .replaceAll("^_|_$", "");
            case TExpr.FieldRef f -> fieldColumns(f).get(0).name();
            case TExpr.Call c -> call(c).name();
            case TExpr.Veto v -> veto(v).name();
            default -> "team";
        };
    }

    /** {@code veto[k].action}, {@code .team} or {@code .map}: step k of the series' veto. */
    private Column veto(TExpr.Veto v) {
        String col = switch (v.member()) {
            case "action" -> "action";
            case "team" -> "team_id";
            default -> "map_name";
        };
        return column(new Column("veto" + v.step() + "_" + v.member(), "(SELECT v." + col + " FROM veto_steps v "
                + "WHERE v.series_id = s.id AND v.step = " + v.step() + ")",
                v.member().equals("team") ? "no veto team" : "no veto step"));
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
            case PExpr.AnyOf a -> {
                collect(a.left(), out);
                collect(a.array(), out);
            }
            case PExpr.Array a -> a.items().forEach(x -> collect(x, out));
            case PExpr.SameSet s -> {
                collect(s.left(), out);
                collect(s.right(), out);
            }
            case PExpr.Arg a -> { }
            case PExpr.Inline i -> { }
        }
    }

    /** A shape semantic analysis rules out. Reaching it is a compiler bug, not a user error. */
    private PExpr unsupported(String what, Span span, String when) {
        throw new IllegalStateException("Can't plan " + what + " at " + span + " (semantic analysis should reject it)");
    }
}
