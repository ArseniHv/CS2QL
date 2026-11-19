package io.github.arsenihv.cs2ql.stats;

import java.util.Arrays;
import java.util.Comparator;
import java.util.stream.IntStream;

/**
 * Benjamini-Hochberg adjusted p-values (false discovery rate), for results with several groups: sort the m p-values,
 * multiply the i-th smallest by m / i, then take the running minimum from the largest down, capped at 1.
 */
public final class BenjaminiHochberg {

    private BenjaminiHochberg() {
    }

    /** Adjusts every non-NaN value; NaN (a group without a test) stays NaN and doesn't count towards m. */
    public static double[] adjust(double[] p) {
        Integer[] order = IntStream.range(0, p.length).filter(i -> !Double.isNaN(p[i])).boxed()
                .toArray(Integer[]::new);
        Arrays.sort(order, Comparator.comparingDouble((Integer i) -> p[i]).thenComparingInt(i -> i));
        double[] out = new double[p.length];
        Arrays.fill(out, Double.NaN);
        int m = order.length;
        double running = 1;
        for (int r = m - 1; r >= 0; r--) {
            running = Math.min(running, p[order[r]] * m / (r + 1));
            out[order[r]] = running;
        }
        return out;
    }
}
