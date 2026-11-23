package io.github.arsenihv.cs2ql.core.model;

import io.github.arsenihv.cs2ql.core.Format;
import io.github.arsenihv.cs2ql.core.ast.Expr.CompareOp;
import io.github.arsenihv.cs2ql.core.ast.Query.Grain;
import io.github.arsenihv.cs2ql.core.ast.Role;
import io.github.arsenihv.cs2ql.core.check.CheckedQuery;
import io.github.arsenihv.cs2ql.core.check.CheckedQuery.MeasureKind;
import io.github.arsenihv.cs2ql.core.check.Field;
import io.github.arsenihv.cs2ql.core.check.TExpr;
import io.github.arsenihv.cs2ql.core.check.Type;
import io.github.arsenihv.cs2ql.core.check.Values.Score;
import io.github.arsenihv.cs2ql.core.check.Values.TeamRef;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The baseline model from docs/language.md ("Baselines"): each map is won independently, team A of the series with
 * probability p. For one row, the model enumerates every map-result sequence the format allows (at most 20, for a
 * BO5) and gives P(measure | where, group key, role), where only the parts that depend on this series' map results
 * vary. Outcome-dependent group keys and a {@code pov} role taken from results are held at the row's real values.
 *
 * <p>An expression <em>depends on the outcome</em> when it reads map results: {@code winner}, {@code loser},
 * {@code score}, {@code maps_played}, any {@code map[n]} field (map n may not be played), the map winner at maps
 * grain, {@code maps(t)}, {@code score(t)}, and a {@code pov} role taken from results. Everything else (dates, teams,
 * pickers, history, ratings, rounds) is fixed for the row. The fixed parts that sit inside an outcome-dependent
 * expression are <em>inputs</em>: the planner computes each one as a column ({@code bx1}, {@code bx2}, ...) of the
 * per-row query, and this class reads them back. Rounds are treated as fixed, since the model has no rounds.
 *
 * <p>Some queries have no model baseline: a measure that doesn't depend on the outcome (such as
 * {@code prev(t).won}), and the few shapes the model can't evaluate, such as a history function of a team that
 * comes from the results. {@link #noBaseline()} then says why.
 */
public final class ScenarioModel {

    /** A fixed expression the per-row query computes as column {@code name}. */
    public record Input(String name, TExpr expr) {
    }

    /**
     * One eligible row as the model sees it: the series' teams, format, played-map winners in play order as
     * {@code A}/{@code B} ({@code seq}), the map number at maps grain, ratings, and the input values by name.
     */
    public record Row(long teamA, long teamB, Format format, String seq, Integer mapNumber, Double eloA, Double eloB,
                      Map<String, Object> inputs) {
    }

    /** Row values a score takes: (high, low) for {@code score}, (t's maps, opponent's) for {@code score(t)}. */
    record Pair(long first, long second) {
    }

    private final CheckedQuery query;
    private final boolean maps;
    private final boolean roleDepends;
    private final Map<TExpr, Input> inputs = new IdentityHashMap<>();
    private final List<Input> inputList = new ArrayList<>();
    private final List<TExpr> outcomeKeys = new ArrayList<>();
    private String noBaseline;

    private ScenarioModel(CheckedQuery query) {
        this.query = query;
        this.maps = query.grain() == Grain.Kind.MAPS;
        Role role = query.pov() == null ? null : query.pov().role();
        this.roleDepends = role instanceof Role.Result
                || role instanceof Role.MapRole mr && !mr.field().equals("picker");
    }

    public static ScenarioModel of(CheckedQuery query) {
        ScenarioModel m = new ScenarioModel(query);
        m.build();
        return m;
    }

    private void build() {
        if (query.measureKind() != MeasureKind.RATE) {
            noBaseline = "`" + query.measureKind().word() + "` has no baseline in v1";
            return;
        }
        if (!depends(query.measure())) {
            noBaseline = "the measure doesn't depend on this series' map results";
            return;
        }
        collect(query.measure());
        collect(query.where());
        for (CheckedQuery.Key k : query.keys()) {
            if (depends(k.expr())) {
                outcomeKeys.add(k.expr());
                collect(k.expr());
            }
        }
        if (noBaseline != null) {
            inputs.clear();
            inputList.clear();
            outcomeKeys.clear();
        }
    }

    /** Null when the query has a model baseline, otherwise why not, as a clause ("the measure doesn't ..."). */
    public String noBaseline() {
        return noBaseline;
    }

    public boolean hasBaseline() {
        return noBaseline == null;
    }

    /** The fixed expressions the per-row query must compute, in order of first use. */
    public List<Input> inputs() {
        return List.copyOf(inputList);
    }

    // ---- classification -----------------------------------------------------------------------------------------

    /** Whether the value can change with this series' map results. */
    boolean depends(TExpr e) {
        return switch (e) {
            case null -> false;
            case TExpr.FieldRef f -> f.map() != null || switch (f.field()) {
                case WINNER, LOSER, SCORE, MAPS_PLAYED, MAP_WINNER, MAP_LOSER -> true;
                default -> false;
            };
            case TExpr.Var v -> roleDepends;
            case TExpr.Call c -> modelled(c) ? (c.function().equals("opponent") ? depends(c.args().get(0)) : true)
                    : c.args().stream().anyMatch(this::depends);
            case TExpr.Compare c -> depends(c.left()) || depends(c.right());
            case TExpr.In i -> depends(i.left()) || depends(i.right());
            case TExpr.Match m -> depends(m.left());
            case TExpr.Contains c -> depends(c.left());
            case TExpr.Between b -> depends(b.value()) || depends(b.low()) || depends(b.high());
            case TExpr.And a -> a.terms().stream().anyMatch(this::depends);
            case TExpr.Or o -> o.terms().stream().anyMatch(this::depends);
            case TExpr.Not n -> depends(n.inner());
            case TExpr.SetLit s -> s.items().stream().anyMatch(this::depends);
            case TExpr.Lit l -> false;
            case TExpr.Veto v -> false;
            case TExpr.Invalid i -> false;
        };
    }

    /** Team functions the model evaluates itself from the map results. */
    private static boolean modelled(TExpr.Call c) {
        return c.member() == null && List.of("maps", "score", "opponent").contains(c.function());
    }

    /** Evaluable from the model's own row columns, with no input: literals, teams, format, map number at maps grain. */
    private boolean constant(TExpr e) {
        return switch (e) {
            case TExpr.Lit l -> true;
            case TExpr.SetLit s -> s.items().stream().allMatch(this::constant);
            case TExpr.FieldRef f -> f.map() == null && (f.field() == Field.TEAMS || f.field() == Field.FORMAT
                    || maps && (f.field() == Field.MAP_NUMBER || f.field() == Field.DECIDER));
            default -> false;
        };
    }

    /** Finds the inputs under an outcome-dependent expression, and marks what the model can't evaluate. */
    private void collect(TExpr e) {
        if (e == null) {
            return;
        }
        if (!depends(e)) {
            input(e);
            return;
        }
        switch (e) {
            case TExpr.FieldRef f -> {
                // map[n].name and friends: fixed when map n is played, so read from an input.
                if (f.map() != null && switch (f.field()) {
                    case MAP_NAME, PICKER, MARGIN, OVERTIME -> true;
                    default -> false;
                }) {
                    addInput(e);
                }
            }
            case TExpr.Var v -> { }
            case TExpr.Call c -> {
                if (!modelled(c)) {
                    unsupported("`" + c.function() + "(...)` of a team that comes from the results");
                }
                c.args().forEach(this::collect);
            }
            case TExpr.Compare c -> {
                if (c.op() != CompareOp.EQ && c.op() != CompareOp.NEQ && c.left().type().kind() != Type.Kind.INT) {
                    unsupported("an ordering comparison of " + c.left().type().describe() + " values");
                }
                collect(c.left());
                collect(c.right());
            }
            case TExpr.In i -> {
                collect(i.left());
                collect(i.right());
            }
            case TExpr.Match m -> collect(m.left());
            case TExpr.Contains c -> collect(c.left());
            case TExpr.Between b -> {
                collect(b.value());
                collect(b.low());
                collect(b.high());
            }
            case TExpr.And a -> a.terms().forEach(this::collect);
            case TExpr.Or o -> o.terms().forEach(this::collect);
            case TExpr.Not n -> collect(n.inner());
            case TExpr.SetLit s -> s.items().forEach(this::collect);
            default -> { }
        }
    }

    private void input(TExpr e) {
        if (constant(e)) {
            return;
        }
        Type.Kind kind = e.type().kind();
        if (kind == Type.Kind.SCORE || kind == Type.Kind.PREV || kind == Type.Kind.SET) {
            unsupported("a fixed " + e.type().describe() + " compared with map results");
            return;
        }
        addInput(e);
    }

    private void addInput(TExpr e) {
        if (!inputs.containsKey(e)) {
            Input in = new Input("bx" + (inputList.size() + 1), e);
            inputs.put(e, in);
            inputList.add(in);
        }
    }

    private void unsupported(String what) {
        if (noBaseline == null) {
            noBaseline = "the baseline model can't evaluate " + what;
        }
    }

    // ---- evaluation ---------------------------------------------------------------------------------------------

    /** Every map-result sequence a format allows, as {@code A}/{@code B} strings, in a fixed order. */
    public static List<String> sequences(Format format) {
        List<String> out = new ArrayList<>();
        extend("", format.minMaps(), out);
        return List.copyOf(out);
    }

    private static void extend(String prefix, int needed, List<String> out) {
        long a = prefix.chars().filter(ch -> ch == 'A').count();
        long b = prefix.length() - a;
        if (a == needed || b == needed) {
            out.add(prefix);
            return;
        }
        extend(prefix + "A", needed, out);
        extend(prefix + "B", needed, out);
    }

    /** Probability of a sequence when team A wins each map with probability {@code pA}. */
    public static double probability(String seq, double pA) {
        double p = 1;
        for (int i = 0; i < seq.length(); i++) {
            p *= seq.charAt(i) == 'A' ? pA : 1 - pA;
        }
        return p;
    }

    /** The map win probability of team A from pre-series Elo: 1 / (1 + 10^((B − A) / 400)). */
    public static double eloProbability(double eloA, double eloB) {
        return 1 / (1 + Math.pow(10, (eloB - eloA) / 400));
    }

    /**
     * P(measure | where, outcome-dependent group keys) for this row when team A wins each map with probability
     * {@code pA}. NaN if no sequence satisfies the conditions, which can't happen for a row the data really has.
     */
    public double conditional(Row row, double pA) {
        return conditional(row, pA, false);
    }

    /**
     * {@link #conditional(Row, double)}, also holding the {@link #measuredTeam(Row) measured team} at the row's
     * real one. Strength strata group rows by that team's Elo gap, and in {@code winner = map[1].winner} the
     * measured team is whoever won map 1, so a stratum's expected rate must be that team's chance after winning
     * map 1, not an average over both possible map 1 winners. A no-op when the measured team doesn't depend on
     * the results.
     */
    public double conditionalOnMeasuredTeam(Row row, double pA) {
        return conditional(row, pA, true);
    }

    private double conditional(Row row, double pA, boolean holdMeasured) {
        requireBaseline();
        Format format = row.format();
        Scenario actual = new Scenario(row, row.seq());
        List<Object> keys = keyValues(actual);
        // A role taken from the results is held at the row's team: Q12 asks about this map 2 winner, so its
        // baseline is that team's chance, not an average over whoever might have won map 2.
        Long team = roleDepends ? role(actual) : null;
        Long measured = holdMeasured ? measuredTeam(actual) : null;
        double num = 0;
        double den = 0;
        for (String seq : sequences(format)) {
            if (maps && seq.length() < row.mapNumber()) {
                continue;  // this map isn't played in this sequence, so the row doesn't exist
            }
            Scenario s = new Scenario(row, seq);
            if (!isTrue(eval(query.where(), s, true)) || !keyValues(s).equals(keys)
                    || roleDepends && !java.util.Objects.equals(role(s), team)
                    || holdMeasured && !java.util.Objects.equals(measuredTeam(s), measured)) {
                continue;
            }
            double p = probability(seq, pA);
            den += p;
            if (isTrue(eval(query.measure(), s, false))) {
                num += p;
            }
        }
        return den == 0 ? Double.NaN : num / den;
    }

    /**
     * Evaluates the measure on the row's real map results, or null if {@code where} doesn't hold there. The runner
     * compares it with the SQL measure for every row, so the model and the SQL can't silently disagree.
     */
    public Boolean actualMeasure(Row row) {
        requireBaseline();
        Scenario s = new Scenario(row, row.seq());
        if (!isTrue(eval(query.where(), s, true))) {
            return null;
        }
        return isTrue(eval(query.measure(), s, false));
    }

    /**
     * For {@code control strength}: the team the measure is about (the X in {@code winner = X}), on the row's real
     * results, or null when it isn't one of the series' teams.
     */
    public Long measuredTeam(Row row) {
        requireBaseline();
        return measuredTeam(new Scenario(row, row.seq()));
    }

    private Long measuredTeam(Scenario s) {
        if (!(query.measure() instanceof TExpr.Compare c)) {
            return null;
        }
        Row row = s.row();
        TExpr team = isWinner(c.left()) ? c.right() : c.left();
        Object v = eval(team, s, false);
        return v instanceof Long id && (id == row.teamA() || id == row.teamB()) ? id : null;
    }

    private static boolean isWinner(TExpr e) {
        return e instanceof TExpr.FieldRef f && (f.field() == Field.WINNER || f.field() == Field.MAP_WINNER);
    }

    private void requireBaseline() {
        if (noBaseline != null) {
            throw new IllegalStateException("No baseline: " + noBaseline);
        }
    }

    private List<Object> keyValues(Scenario s) {
        List<Object> out = new ArrayList<>();
        for (TExpr k : outcomeKeys) {
            out.add(eval(k, s, false));
        }
        return out;
    }

    private static boolean isTrue(Object v) {
        return Boolean.TRUE.equals(v);
    }

    /** One row under one map-result sequence. */
    private record Scenario(Row row, String seq) {

        Long team(char slot) {
            return slot == 'A' ? row.teamA() : row.teamB();
        }

        Long other(Long team) {
            if (team == null) {
                return null;
            }
            return team == row.teamA() ? row.teamB() : team == row.teamB() ? row.teamA() : null;
        }

        long won(char slot) {
            return seq.chars().filter(c -> c == slot).count();
        }

        Long seriesWinner() {
            return team(won('A') > won('B') ? 'A' : 'B');
        }

        /** Winner of map n (1-based), or null when this sequence doesn't play it. */
        Long mapWinner(int n) {
            return n <= seq.length() ? team(seq.charAt(n - 1)) : null;
        }
    }

    /** Kleene three-valued evaluation: null is unknown or undefined. {@code where} is null-safe: no where is true. */
    private Object eval(TExpr e, Scenario s, boolean where) {
        if (e == null) {
            return where ? Boolean.TRUE : null;
        }
        Input in = inputs.get(e);
        if (in != null && !depends(e)) {
            return normalise(s.row().inputs().get(in.name()));
        }
        return switch (e) {
            case TExpr.Lit l -> literal(l.value());
            case TExpr.SetLit set -> {
                Set<Object> out = new LinkedHashSet<>();
                for (TExpr item : set.items()) {
                    out.add(eval(item, s, false));
                }
                yield out;
            }
            case TExpr.FieldRef f -> field(f, s);
            case TExpr.Var v -> role(s);
            case TExpr.Call c -> call(c, s);
            case TExpr.Compare c -> compare(c, s);
            case TExpr.In i -> in(i, s);
            case TExpr.Match m -> {
                Object v = eval(m.left(), s, false);
                yield v == null ? null : Pattern.compile("^(" + m.pattern() + ")$").matcher((String) v).matches();
            }
            case TExpr.Between b -> {
                Object v = eval(b.value(), s, false);
                Object lo = eval(b.low(), s, false);
                Object hi = eval(b.high(), s, false);
                if (v == null || lo == null || hi == null) {
                    yield null;
                }
                long x = (Long) v;
                yield x >= (Long) lo && x <= (Long) hi;
            }
            case TExpr.And a -> {
                boolean unknown = false;
                for (TExpr t : a.terms()) {
                    Object v = eval(t, s, false);
                    if (Boolean.FALSE.equals(v)) {
                        yield false;
                    }
                    unknown |= v == null;
                }
                yield unknown ? null : Boolean.TRUE;
            }
            case TExpr.Or o -> {
                boolean unknown = false;
                for (TExpr t : o.terms()) {
                    Object v = eval(t, s, false);
                    if (Boolean.TRUE.equals(v)) {
                        yield true;
                    }
                    unknown |= v == null;
                }
                yield unknown ? null : Boolean.FALSE;
            }
            case TExpr.Not n -> {
                Object v = eval(n.inner(), s, false);
                yield v == null ? null : !(Boolean) v;
            }
            case TExpr.Contains c -> throw new IllegalStateException("A fixed text test should be an input");
            case TExpr.Veto v -> throw new IllegalStateException("A veto step should be an input");
            case TExpr.Invalid i -> throw new IllegalStateException("Evaluating an expression with errors");
        };
    }

    private Object field(TExpr.FieldRef f, Scenario s) {
        Row row = s.row();
        Integer n = f.map();
        if (n != null && n > s.seq().length()) {
            return null;  // map n isn't played in this sequence
        }
        int number = n != null ? n : maps ? row.mapNumber() : 0;
        return switch (f.field()) {
            case WINNER -> s.seriesWinner();
            case LOSER -> s.other(s.seriesWinner());
            case SCORE -> new Pair(Math.max(s.won('A'), s.won('B')), Math.min(s.won('A'), s.won('B')));
            case MAPS_PLAYED -> (long) s.seq().length();
            case TEAMS -> new LinkedHashSet<Object>(List.of(row.teamA(), row.teamB()));
            case FORMAT -> row.format();
            case MAP_WINNER -> s.mapWinner(number);
            case MAP_LOSER -> s.other(s.mapWinner(number));
            case MAP_NUMBER -> (long) number;
            case DECIDER -> number == row.format().maxMaps();
            default -> {
                Input in = inputs.get(f);
                if (in == null) {
                    throw new IllegalStateException("No input for " + f.field());
                }
                yield normalise(row.inputs().get(in.name()));
            }
        };
    }

    private Long role(Scenario s) {
        Role role = query.pov().role();
        return switch (role) {
            case Role.Result r -> {
                Long winner = maps ? s.mapWinner(s.row().mapNumber()) : s.seriesWinner();
                yield r.winner() ? winner : s.other(winner);
            }
            case Role.MapRole mr -> mr.field().equals("winner") ? s.mapWinner(mr.number())
                    : s.other(s.mapWinner(mr.number()));
            default -> throw new IllegalStateException("A fixed role should be an input");
        };
    }

    private Object call(TExpr.Call c, Scenario s) {
        Object t = eval(c.args().get(0), s, false);
        if (!(t instanceof Long team) || team != s.row().teamA() && team != s.row().teamB()) {
            return null;
        }
        char slot = team == s.row().teamA() ? 'A' : 'B';
        return switch (c.function()) {
            case "opponent" -> s.other(team);
            case "maps" -> {
                StringBuilder out = new StringBuilder();
                for (int i = 0; i < s.seq().length(); i++) {
                    out.append(s.seq().charAt(i) == slot ? 'W' : 'L');
                }
                yield out.toString();
            }
            case "score" -> new Pair(s.won(slot), s.seq().length() - s.won(slot));
            default -> throw new IllegalStateException("Unmodelled function " + c.function());
        };
    }

    private Object compare(TExpr.Compare c, Scenario s) {
        TExpr left = c.left();
        TExpr right = c.right();
        if (left.type().kind() == Type.Kind.SCORE) {
            if (left instanceof TExpr.Lit) {
                TExpr swap = left;
                left = right;
                right = swap;
            }
            Pair a = scorePair(left, s, left instanceof TExpr.Call);
            Pair b = scorePair(right, s, left instanceof TExpr.Call);
            if (a == null || b == null) {
                return null;
            }
            return c.op() == CompareOp.EQ ? a.equals(b) : !a.equals(b);
        }
        Object a = eval(left, s, false);
        Object b = eval(right, s, false);
        if (a == null || b == null) {
            return null;
        }
        if (a instanceof Set<?> x && b instanceof Set<?> y) {
            return c.op() == CompareOp.EQ ? x.equals(y) : !x.equals(y);
        }
        return switch (c.op()) {
            case EQ -> a.equals(b);
            case NEQ -> !a.equals(b);
            case LT -> (Long) a < (Long) b;
            case LE -> (Long) a <= (Long) b;
            case GT -> (Long) a > (Long) b;
            case GE -> (Long) a >= (Long) b;
        };
    }

    /** A score literal is read in the order of the other side: ordered for {@code score(t)}, else (high, low). */
    private Pair scorePair(TExpr e, Scenario s, boolean ordered) {
        if (e instanceof TExpr.Lit l && l.value() instanceof Score sc) {
            return ordered ? new Pair(sc.first(), sc.second()) : new Pair(sc.high(), sc.low());
        }
        return (Pair) eval(e, s, false);
    }

    private Object in(TExpr.In i, Scenario s) {
        if (i.left().type().kind() == Type.Kind.SCORE && i.right() instanceof TExpr.SetLit set) {
            boolean ordered = i.left() instanceof TExpr.Call;
            Pair a = scorePair(i.left(), s, ordered);
            if (a == null) {
                return null;
            }
            for (TExpr item : set.items()) {
                if (a.equals(scorePair(item, s, ordered))) {
                    return true;
                }
            }
            return false;
        }
        Object a = eval(i.left(), s, false);
        Object b = eval(i.right(), s, false);
        if (a == null || b == null) {
            return null;
        }
        return ((Set<?>) b).contains(a);
    }

    private static Object literal(Object v) {
        return switch (v) {
            case TeamRef t -> (long) t.id();
            case Integer i -> (long) i;
            default -> v;
        };
    }

    /** JDBC values to the model's: whole numbers as Long, arrays as sets. */
    static Object normalise(Object v) {
        return switch (v) {
            case null -> null;
            case Integer i -> (long) i;
            case Short x -> (long) x;
            case Long l -> l;
            case Object[] array -> {
                Set<Object> out = new LinkedHashSet<>();
                for (Object o : array) {
                    out.add(normalise(o));
                }
                yield out;
            }
            default -> v;
        };
    }

    @Override
    public String toString() {
        return "ScenarioModel[" + (noBaseline == null ? inputList : noBaseline) + "]";
    }
}
