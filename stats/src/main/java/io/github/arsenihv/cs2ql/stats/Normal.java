package io.github.arsenihv.cs2ql.stats;

/** The standard normal distribution. */
public final class Normal {

    private Normal() {
    }

    public static double cdf(double x) {
        return 0.5 * erfc(-x / Math.sqrt(2));
    }

    /** Two-sided p-value of a z statistic: 2·(1 − Φ(|z|)). */
    public static double twoSided(double z) {
        return Math.min(1, erfc(Math.abs(z) / Math.sqrt(2)));
    }

    /**
     * The complementary error function, by the Chebyshev fit in Numerical Recipes (erfcc), with a fractional error
     * below 1.2e-7 everywhere. That's ample for p-values rounded to 4 decimal places.
     */
    static double erfc(double x) {
        double z = Math.abs(x);
        double t = 1 / (1 + 0.5 * z);
        double r = t * Math.exp(-z * z - 1.26551223 + t * (1.00002368 + t * (0.37409196 + t * (0.09678418
                + t * (-0.18628806 + t * (0.27886807 + t * (-1.13520398 + t * (1.48851587
                + t * (-0.82215223 + t * 0.17087277)))))))));
        return x >= 0 ? r : 2 - r;
    }
}
