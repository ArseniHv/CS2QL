package io.github.arsenihv.cs2ql.stats;

/**
 * Two-sided tests of an observed count against a model that gives each row its own probability.
 *
 * <p>Independent rows: k is Poisson-binomial with the rows' probabilities (binomial when they're all equal). The
 * p-value is exact, summing every outcome no more likely than k, as R's {@code binom.test} does. Above
 * {@link #EXACT_LIMIT} rows with unequal probabilities it uses the normal approximation with a continuity correction.
 *
 * <p>Rows in clusters (two rows per series with {@code pov t = any}, or maps of one series): a cluster-robust score
 * test, z = Σ(y − p) / √Σ_c (Σ_{i∈c} (y − p))², which needs no resampling and so is deterministic.
 */
public final class Significance {

    /** Poisson-binomial rows up to which the exact O(n²) distribution is computed. */
    public static final int EXACT_LIMIT = 20_000;

    private static final double SAME = 1e-12;
    private static final double TIE = 1 + 1e-7;

    private Significance() {
    }

    /** Exact two-sided p-value of k successes in n independent rows, row i succeeding with probability p[i]. */
    public static double independent(long k, double[] p) {
        int n = p.length;
        if (n == 0) {
            throw new IllegalArgumentException("No rows");
        }
        boolean equal = true;
        for (double x : p) {
            equal &= Math.abs(x - p[0]) < SAME;
        }
        if (equal) {
            return binomial(k, n, p[0]);
        }
        if (n > EXACT_LIMIT) {
            double mean = 0;
            double variance = 0;
            for (double x : p) {
                mean += x;
                variance += x * (1 - x);
            }
            double gap = Math.max(0, Math.abs(k - mean) - 0.5);
            return variance == 0 ? (gap == 0 ? 1 : 0) : Normal.twoSided(gap / Math.sqrt(variance));
        }
        double[] pmf = new double[n + 1];
        pmf[0] = 1;
        for (int i = 0; i < n; i++) {
            double x = p[i];
            for (int j = i + 1; j >= 1; j--) {
                pmf[j] = pmf[j] * (1 - x) + pmf[j - 1] * x;
            }
            pmf[0] *= 1 - x;
        }
        return minLike(pmf, (int) k);
    }

    /** Exact two-sided binomial test of k in n against p. */
    public static double binomial(long k, long n, double p) {
        if (p <= 0 || p >= 1) {
            long expected = p <= 0 ? 0 : n;
            return k == expected ? 1 : 0;
        }
        double[] pmf = new double[(int) n + 1];
        double log = n * Math.log1p(-p);
        double odds = Math.log(p) - Math.log1p(-p);
        for (int x = 0; x <= n; x++) {
            pmf[x] = Math.exp(log);
            if (x < n) {
                log += Math.log((double) (n - x) / (x + 1)) + odds;
            }
        }
        return minLike(pmf, (int) k);
    }

    private static double minLike(double[] pmf, int k) {
        double limit = pmf[k] * TIE;
        double sum = 0;
        for (double d : pmf) {
            if (d <= limit) {
                sum += d;
            }
        }
        return Math.min(1, sum);
    }

    /**
     * Cluster-robust score test. {@code residuals[c]} is Σ(y − p) over cluster c's rows. With no variation at all
     * (every residual 0), the observed count equals the model's, and the p-value is 1.
     */
    public static double clustered(double[] residuals) {
        double sum = 0;
        double squares = 0;
        for (double r : residuals) {
            sum += r;
            squares += r * r;
        }
        if (squares < 1e-18) {
            return 1;
        }
        return Normal.twoSided(sum / Math.sqrt(squares));
    }
}
