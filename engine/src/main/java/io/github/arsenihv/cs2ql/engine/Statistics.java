package io.github.arsenihv.cs2ql.engine;

import io.github.arsenihv.cs2ql.core.Format;
import io.github.arsenihv.cs2ql.core.ast.Query.Grain;
import io.github.arsenihv.cs2ql.core.check.CheckedQuery;
import io.github.arsenihv.cs2ql.core.check.CheckedQuery.MeasureKind;
import io.github.arsenihv.cs2ql.core.check.Field;
import io.github.arsenihv.cs2ql.core.check.TExpr;
import io.github.arsenihv.cs2ql.core.model.ScenarioModel;
import io.github.arsenihv.cs2ql.stats.BenjaminiHochberg;
import io.github.arsenihv.cs2ql.stats.ClusterBootstrap;
import io.github.arsenihv.cs2ql.stats.Interval;
import io.github.arsenihv.cs2ql.stats.Seeds;
import io.github.arsenihv.cs2ql.stats.Significance;
import io.github.arsenihv.cs2ql.stats.Wilson;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * The statistics layer: from the per-row query's rows to each result's interval, baselines, p-value and verdict
 * (CLAUDE.md "Statistics rules", docs/result-json.md).
 * <ul>
 *   <li>Intervals: Wilson for a rate over independent rows; otherwise, and for every average, a percentile cluster
 *   bootstrap over series with {@value ClusterBootstrap#RESAMPLES} resamples, seeded from the query hash and dataset
 *   version (group i, counted from 1, adds {@code ":i"}).</li>
 *   <li>Baselines: the mean over rows of the baseline model's conditional probability, with every map a coin flip,
 *   and with {@code control strength} also from pre-series Elo.</li>
 *   <li>p-value: two-sided, against the strength rate if present, otherwise the coin flip. Exact Poisson-binomial
 *   for independent rows, a cluster-robust score test otherwise. With several groups, Benjamini-Hochberg adjusted.</li>
 *   <li>Strength strata: rows by the measured team's Elo gap, observed against expected.</li>
 * </ul>
 */
final class Statistics {

    static final double ALPHA = 0.05;
    static final int[] GAP_EDGES = {-200, -100, -50, 0, 50, 100, 200};

    /** One included row: its series, group key (null for the missing-key group), measure and model view. */
    record Obs(long seriesId, Map<String, Object> key, Boolean hit, BigDecimal value, ScenarioModel.Row model) {
    }

    /** The totals' stats, each group's in the order given, and facts the runner turns into warnings. */
    record Computed(Result.Stats totals, List<Result.Stats> groups, int adjustedGroups, long disagreements) {
    }

    private record Partial(Result.Ci ci, double coin, double strength, double p, String noBaseline,
                           List<Result.Stratum> strata, double rate, long disagreements) {
    }

    private final CheckedQuery query;
    private final ScenarioModel model;
    private final String version;

    Statistics(CheckedQuery query, ScenarioModel model, String version) {
        this.query = query;
        this.model = model;
        this.version = version;
    }

    Computed compute(List<Obs> rows, List<Map<String, Object>> groupKeys) {
        if (query.measureKind() == MeasureKind.COUNT) {
            List<Result.Stats> none = groupKeys.stream().map(k -> Result.Stats.NONE).toList();
            return new Computed(Result.Stats.NONE, none, 0, 0);
        }
        // The totals and each group are independent, each with its own seed, so they run in parallel and give the
        // same numbers as one after another. The bootstrap is most of a query's time (docs/verification.md).
        Map<Map<String, Object>, List<Obs>> byKey = new java.util.HashMap<>();
        for (Obs o : rows) {
            byKey.computeIfAbsent(o.key(), k -> new ArrayList<>()).add(o);
        }
        Partial[] computed = new Partial[groupKeys.size() + 1];
        java.util.stream.IntStream.rangeClosed(0, groupKeys.size()).parallel().forEach(i -> computed[i] = i == 0
                ? partial(rows, Seeds.of(query.hash(), version))
                : partial(byKey.getOrDefault(groupKeys.get(i - 1), List.of()),
                        Seeds.of(query.hash(), version, String.valueOf(i))));
        Partial total = computed[0];
        List<Partial> parts = java.util.Arrays.asList(computed).subList(1, computed.length);
        // Benjamini-Hochberg across the real groups; the missing-key group isn't a finding.
        double[] p = new double[parts.size()];
        for (int i = 0; i < p.length; i++) {
            p[i] = groupKeys.get(i) == null || parts.get(i) == null ? Double.NaN : parts.get(i).p();
        }
        int tested = (int) java.util.Arrays.stream(p).filter(x -> !Double.isNaN(x)).count();
        double[] adjusted = tested > 1 ? BenjaminiHochberg.adjust(p) : p;
        List<Result.Stats> groups = new ArrayList<>();
        long disagreements = total == null ? 0 : total.disagreements();
        for (int i = 0; i < parts.size(); i++) {
            Partial g = parts.get(i);
            double pi = groupKeys.get(i) == null ? (g == null ? Double.NaN : g.p()) : adjusted[i];
            groups.add(finish(g, pi, tested > 1 && groupKeys.get(i) != null));
        }
        return new Computed(finish(total, total == null ? Double.NaN : total.p(), false), List.copyOf(groups),
                tested > 1 ? tested : 0, disagreements);
    }

    private Partial partial(List<Obs> rows, long seed) {
        if (rows.isEmpty()) {
            return null;
        }
        boolean rate = query.measureKind() == MeasureKind.RATE;
        long n = rows.size();
        long k = rate ? rows.stream().filter(o -> o.hit()).count() : 0;

        // Clusters: rows arrive ordered by series, so each series' rows are next to each other.
        List<double[]> clusters = new ArrayList<>();  // {numerator, rows}
        long last = Long.MIN_VALUE;
        for (Obs o : rows) {
            if (clusters.isEmpty() || o.seriesId() != last) {
                clusters.add(new double[2]);
                last = o.seriesId();
            }
            double[] c = clusters.get(clusters.size() - 1);
            c[0] += rate ? (o.hit() ? 1 : 0) : o.value().doubleValue();
            c[1] += 1;
        }
        double[] num = clusters.stream().mapToDouble(c -> c[0]).toArray();
        double[] den = clusters.stream().mapToDouble(c -> c[1]).toArray();

        Result.Ci ci;
        if (rate && query.rowsIndependent()) {
            Interval w = Wilson.interval(k, n);
            ci = new Result.Ci(Result.round(w.low()), Result.round(w.high()), "wilson", null, null);
        } else {
            Interval b = ClusterBootstrap.interval(num, den, seed);
            ci = new Result.Ci(Result.round(b.low()), Result.round(b.high()), "cluster_bootstrap",
                    ClusterBootstrap.RESAMPLES, String.format(Locale.ROOT, "%016x", seed));
        }
        double observed = rate ? (double) k / n : Double.NaN;
        if (!rate) {
            return new Partial(ci, Double.NaN, Double.NaN, Double.NaN, "`avg` has no baseline in v1", List.of(),
                    observed, 0);
        }
        if (!model.hasBaseline()) {
            return new Partial(ci, Double.NaN, Double.NaN, Double.NaN, model.noBaseline(), List.of(), observed, 0);
        }

        boolean strength = query.controlStrength();
        double[] coin = new double[rows.size()];
        double[] elo = new double[rows.size()];
        long disagreements = 0;
        for (int i = 0; i < rows.size(); i++) {
            Obs o = rows.get(i);
            ScenarioModel.Row m = o.model();
            if (!Objects.equals(model.actualMeasure(m), o.hit())) {
                disagreements++;
            }
            coin[i] = model.conditional(m, 0.5);
            if (strength) {
                elo[i] = model.conditional(m, ScenarioModel.eloProbability(m.eloA(), m.eloB()));
            }
            if (Double.isNaN(coin[i]) || strength && Double.isNaN(elo[i])) {
                disagreements++;
            }
        }
        if (disagreements > 0) {
            return new Partial(ci, Double.NaN, Double.NaN, Double.NaN, "the baseline model and the SQL disagree on "
                    + disagreements + " rows, which is a bug in CS2QL", List.of(), observed, disagreements);
        }
        double[] tested = strength ? elo : coin;
        double p;
        if (query.rowsIndependent()) {
            p = Significance.independent(k, tested);
        } else {
            double[] residuals = new double[clusters.size()];
            int c = -1;
            last = Long.MIN_VALUE;
            for (int i = 0; i < rows.size(); i++) {
                Obs o = rows.get(i);
                if (c < 0 || o.seriesId() != last) {
                    c++;
                    last = o.seriesId();
                }
                residuals[c] += (o.hit() ? 1 : 0) - tested[i];
            }
            p = Significance.clustered(residuals);
        }
        return new Partial(ci, mean(coin), strength ? mean(elo) : Double.NaN, p, null,
                strength ? strata(rows) : List.of(), observed, 0);
    }

    /**
     * Rows by the measured team's Elo gap over its opponent, cut at {@link #GAP_EDGES}. A stratum's expected rate
     * holds the measured team fixed ({@link ScenarioModel#conditionalOnMeasuredTeam}): when it comes from the
     * results, as the map 1 winner does, the row is in the stratum because that team won map 1.
     */
    private List<Result.Stratum> strata(List<Obs> rows) {
        int buckets = GAP_EDGES.length + 1;
        long[] n = new long[buckets];
        long[] k = new long[buckets];
        double[] sum = new double[buckets];
        for (int i = 0; i < rows.size(); i++) {
            Obs o = rows.get(i);
            ScenarioModel.Row m = o.model();
            Long team = model.measuredTeam(m);
            if (team == null) {
                continue;
            }
            double gap = team == m.teamA() ? m.eloA() - m.eloB() : m.eloB() - m.eloA();
            int b = 0;
            while (b < GAP_EDGES.length && gap >= GAP_EDGES[b]) {
                b++;
            }
            n[b]++;
            k[b] += o.hit() ? 1 : 0;
            sum[b] += model.conditionalOnMeasuredTeam(m, ScenarioModel.eloProbability(m.eloA(), m.eloB()));
        }
        List<Result.Stratum> out = new ArrayList<>();
        for (int b = 0; b < buckets; b++) {
            if (n[b] == 0) {
                continue;
            }
            out.add(new Result.Stratum(b == 0 ? null : GAP_EDGES[b - 1], b == GAP_EDGES.length ? null : GAP_EDGES[b],
                    n[b], k[b], Result.rate(k[b], n[b]), Result.round(sum[b] / n[b])));
        }
        return List.copyOf(out);
    }

    private Result.Stats finish(Partial part, double p, boolean adjusted) {
        if (part == null) {
            return Result.Stats.NONE;
        }
        if (query.measureKind() != MeasureKind.RATE) {
            return new Result.Stats(part.ci(), null, List.of());
        }
        String verdict = verdict(part, p, adjusted);
        Result.Baseline baseline = new Result.Baseline(Result.round(part.coin()), Result.round(part.strength()),
                Result.round(p), verdict);
        return new Result.Stats(part.ci(), baseline, part.strata());
    }

    /** Plain-language reading. It says what the numbers are consistent with, never why. */
    static String verdict(double observed, double baseline, boolean strength, double p, boolean adjusted) {
        String name = (strength ? "the strength-expected rate of " : "the coin-flip baseline of ") + percent(baseline);
        if (p >= ALPHA) {
            return "consistent with " + name;
        }
        return (observed > baseline ? "higher" : "lower") + " than " + name + "; chance alone rarely gives a gap"
                + " this large (" + (adjusted ? "adjusted " : "") + pText(p) + ")";
    }

    /** {@code p = 0.0123}, or {@code p < 0.0001} where 4 decimal places would show 0. */
    static String pText(double p) {
        return p < 0.00005 ? "p < 0.0001" : "p = " + Result.round(p).toPlainString();
    }

    private String verdict(Partial part, double p, boolean adjusted) {
        if (part.noBaseline() != null) {
            return "no baseline: " + part.noBaseline();
        }
        boolean strength = query.controlStrength();
        if (strength && seriesWinnerBias(query)) {
            return biasedStrengthVerdict(part.rate(), part.strength(), p, adjusted);
        }
        return verdict(part.rate(), strength ? part.strength() : part.coin(), strength, p, adjusted);
    }

    /** The known error of the strength rate for series results (W111): 64.5% observed against 66.5% expected. */
    static final double W111_BIAS = 0.02;

    /**
     * The verdict for a series result under {@code control strength}, where the strength rate itself is off by about
     * {@link #W111_BIAS} (docs/decisions.md, "Verdicts within the W111 bias"). A gap smaller than that bias isn't
     * read as a finding, however small its p-value: the p-value assumes the strength rate is exact.
     */
    static String biasedStrengthVerdict(double observed, double expected, double p, boolean adjusted) {
        double gap = Math.abs(observed - expected);
        if (p < ALPHA && gap < W111_BIAS) {
            return "no clear sign of a difference from the strength-expected rate of " + percent(expected) + ": the gap ("
                    + String.format(Locale.ROOT, "%.1f", gap * 100) + " points) is within that rate's known error of"
                    + " about 2 points for series results (W111). " + (adjusted ? "Adjusted " : "") + pText(p)
                    + " would hold only if the strength rate were exact";
        }
        return verdict(observed, expected, true, p, adjusted) + ". The strength rate itself overstates favourites in"
                + " series results by about 2 points (W111)";
    }

    /**
     * Whether the strength rate is for a series result, which the independent-maps model overstates for favourites
     * (CLAUDE.md "Gotchas", docs/elo.md): {@code winner = X} at series grain, in a format with more than one map.
     */
    static boolean seriesWinnerBias(CheckedQuery q) {
        return q.controlStrength() && q.grain() == Grain.Kind.SERIES && q.format() != Format.BO1
                && q.measure() instanceof TExpr.Compare c && (isSeriesWinner(c.left()) || isSeriesWinner(c.right()));
    }

    private static boolean isSeriesWinner(TExpr e) {
        return e instanceof TExpr.FieldRef f && f.field() == Field.WINNER;
    }

    private static String percent(double x) {
        return String.format(Locale.ROOT, "%.1f%%", x * 100);
    }

    private static double mean(double[] xs) {
        double sum = 0;
        for (double x : xs) {
            sum += x;
        }
        return sum / xs.length;
    }
}
