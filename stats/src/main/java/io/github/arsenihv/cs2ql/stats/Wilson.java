package io.github.arsenihv.cs2ql.stats;

/**
 * The Wilson score interval for k successes in n independent trials. Unlike the textbook p ± z·se interval it stays
 * inside [0, 1] and behaves well near 0 and 1 and for small n. The reference results use it with z = 1.96.
 */
public final class Wilson {

    public static final double Z95 = 1.96;

    private Wilson() {
    }

    public static Interval interval(long k, long n) {
        if (n <= 0 || k < 0 || k > n) {
            throw new IllegalArgumentException("Need 0 <= k <= n and n > 0, got k = " + k + ", n = " + n);
        }
        double z = Z95;
        double p = (double) k / n;
        double z2 = z * z;
        double denominator = 1 + z2 / n;
        double centre = (p + z2 / (2.0 * n)) / denominator;
        double half = z / denominator * Math.sqrt(p * (1 - p) / n + z2 / (4.0 * n * n));
        return new Interval(Math.max(0, centre - half), Math.min(1, centre + half), 0.95);
    }
}
