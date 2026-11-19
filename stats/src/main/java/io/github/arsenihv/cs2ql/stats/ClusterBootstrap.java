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
        Bounded draw = new Bounded(clusters);
        double[] pairs = new double[2 * clusters];  // numerator and denominator side by side: one cache line per draw
        for (int i = 0; i < clusters; i++) {
            pairs[2 * i] = numerator[i];
            pairs[2 * i + 1] = denominator[i];
        }
        double[] stats = new double[resamples];
        for (int b = 0; b < resamples; b++) {
            double num = 0;
            double den = 0;
            for (int i = 0; i < clusters; i++) {
                int c = draw.next(random);
                num += pairs[2 * c];
                den += pairs[2 * c + 1];
            }
            stats[b] = num / den;
        }
        Arrays.sort(stats);
        return new Interval(quantile(stats, 0.025), quantile(stats, 0.975), 0.95);
    }

    /**
     * Exactly {@code random.nextInt(bound)}: the same calls to {@code nextInt()} and the same rejection rule as the
     * JDK's {@code RandomSupport.boundedNextInt}, but the remainder by a multiplication with a precomputed inverse
     * (Lemire, Kaser and Kurz, "Faster remainder by direct computation", 2019) instead of a division. The division
     * was most of the bootstrap's time; a test checks the draws are identical.
     */
    static final class Bounded {
        private final int bound;
        private final int mask;
        private final boolean powerOfTwo;
        private final long inverse;

        Bounded(int bound) {
            if (bound <= 0) {
                throw new IllegalArgumentException("bound must be positive");
            }
            this.bound = bound;
            this.mask = bound - 1;
            this.powerOfTwo = (bound & mask) == 0;
            this.inverse = Long.divideUnsigned(-1L, bound) + 1;
        }

        int next(SplittableRandom random) {
            int r = random.nextInt();
            if (powerOfTwo) {
                return r & mask;
            }
            for (int u = r >>> 1; u + mask - (r = remainder(u)) < 0; u = random.nextInt() >>> 1) {
                // rejected an over-represented candidate; draw again
            }
            return r;
        }

        /** {@code u % bound} for 0 <= u < 2^31. */
        int remainder(int u) {
            return (int) Math.unsignedMultiplyHigh(inverse * u, bound);
        }
    }

    /** Quantile of sorted values, by linear interpolation between order statistics (type 7). */
    static double quantile(double[] sorted, double q) {
        double h = (sorted.length - 1) * q;
        int lo = (int) Math.floor(h);
        int hi = Math.min(lo + 1, sorted.length - 1);
        return sorted[lo] + (h - lo) * (sorted[hi] - sorted[lo]);
    }
}
