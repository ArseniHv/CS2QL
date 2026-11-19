package io.github.arsenihv.cs2ql.stats;

import java.util.Arrays;
import java.util.SplittableRandom;

/**
 * Percentile bootstrap over clusters (series), for rows that aren't independent. Each resample draws as many
 * clusters as there are, with replacement, and computes the ratio Σ numerator / Σ denominator: hits over rows for a
 * rate, sum over rows for a mean. The 2.5th and 97.5th percentiles (linear interpolation) give the 95% interval.
 *
 * <p>Deterministic: {@link SplittableRandom}'s algorithm is fixed by its specification, so the same seed and the same
 * clusters in the same order give the same interval on every JVM.
 */
public final class ClusterBootstrap {

    public static final int RESAMPLES = 2000;

    private ClusterBootstrap() {
    }

    public static Interval interval(double[] numerator, double[] denominator, long seed) {
        return interval(numerator, denominator, seed, RESAMPLES);
    }

    public static Interval interval(double[] numerator, double[] denominator, long seed, int resamples) {
        int clusters = numerator.length;
        if (clusters == 0 || denominator.length != clusters) {
            throw new IllegalArgumentException("Need the same, non-zero number of numerators and denominators");
        }
        SplittableRandom random = new SplittableRandom(seed);
        double[] stats = new double[resamples];
        for (int b = 0; b < resamples; b++) {
            double num = 0;
            double den = 0;
            for (int i = 0; i < clusters; i++) {
                int c = random.nextInt(clusters);
                num += numerator[c];
                den += denominator[c];
            }
            stats[b] = num / den;
        }
        Arrays.sort(stats);
        return new Interval(quantile(stats, 0.025), quantile(stats, 0.975), 0.95);
    }

    /** Quantile of sorted values, by linear interpolation between order statistics (type 7). */
    static double quantile(double[] sorted, double q) {
        double h = (sorted.length - 1) * q;
        int lo = (int) Math.floor(h);
        int hi = Math.min(lo + 1, sorted.length - 1);
        return sorted[lo] + (h - lo) * (sorted[hi] - sorted[lo]);
    }
}
