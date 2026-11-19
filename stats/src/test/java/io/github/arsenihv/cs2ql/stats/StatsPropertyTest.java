package io.github.arsenihv.cs2ql.stats;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import net.jqwik.api.Assume;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.DoubleRange;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;

/** Properties every interval and test must have, whatever the input (docs/verification.md). */
class StatsPropertyTest {

    @Property
    void wilsonContainsTheRateAndStaysInsideZeroToOne(@ForAll @IntRange(min = 1, max = 100_000) int n,
                                                       @ForAll @DoubleRange(min = 0, max = 1) double share) {
        long k = Math.round(share * n);
        Interval ci = Wilson.interval(k, n);
        double rate = (double) k / n;
        assertTrue(0 <= ci.low() && ci.low() <= rate + 1e-12 && rate <= ci.high() + 1e-12 && ci.high() <= 1, ci::toString);
    }

    @Property
    void wilsonIsSymmetricInWinsAndLosses(@ForAll @IntRange(min = 1, max = 5_000) int n,
                                          @ForAll @DoubleRange(min = 0, max = 1) double share) {
        long k = Math.round(share * n);
        Interval wins = Wilson.interval(k, n);
        Interval losses = Wilson.interval(n - k, n);
        assertEquals(wins.low(), 1 - losses.high(), 1e-12);
        assertEquals(wins.high(), 1 - losses.low(), 1e-12);
    }

    @Property
    void wilsonNarrowsWithMoreRowsAtTheSameRate(@ForAll @IntRange(min = 1, max = 2_000) int n,
                                                @ForAll @DoubleRange(min = 0, max = 1) double share) {
        long k = Math.round(share * n);
        Interval small = Wilson.interval(k, n);
        Interval large = Wilson.interval(4 * k, 4L * n);
        assertTrue(large.high() - large.low() < small.high() - small.low());
    }

    @Property
    void binomialPValueIsAProbabilityAndSymmetric(@ForAll @IntRange(min = 1, max = 400) int n,
                                                  @ForAll @DoubleRange(min = 0, max = 1) double share,
                                                  @ForAll @DoubleRange(min = 0.01, max = 0.99) double p) {
        long k = Math.round(share * n);
        double value = Significance.binomial(k, n, p);
        assertTrue(0 <= value && value <= 1);
        assertEquals(value, Significance.binomial(n - k, n, 1 - p), 1e-9);
    }

    @Property
    void binomialPValueIsOneAtTheMostLikelyCount(@ForAll @IntRange(min = 1, max = 400) int n,
                                                 @ForAll @DoubleRange(min = 0.01, max = 0.99) double p) {
        // The mode of the binomial is floor((n + 1) p); nothing is more likely, so every outcome counts.
        long mode = (long) Math.floor((n + 1) * p);
        Assume.that(mode <= n);
        assertEquals(1, Significance.binomial(mode, n, p), 1e-9);
    }

    /**
     * Two independent routes to the same number: the binomial pmf by its log recurrence, and the Poisson-binomial
     * pmf by dynamic programming, forced by nudging one row's probability.
     */
    @Property
    void poissonBinomialAgreesWithBinomialForEqualRows(@ForAll @IntRange(min = 1, max = 300) int n,
                                                       @ForAll @DoubleRange(min = 0, max = 1) double share,
                                                       @ForAll @DoubleRange(min = 0.02, max = 0.98) double p) {
        long k = Math.round(share * n);
        double[] rows = new double[n];
        Arrays.fill(rows, p);
        rows[0] = p + 1e-9;
        assertEquals(Significance.binomial(k, n, p), Significance.independent(k, rows), 1e-6);
    }

    @Property
    void benjaminiHochbergNeverLowersAndKeepsTheOrder(
            @ForAll @Size(min = 1, max = 40) List<@DoubleRange(min = 0, max = 1) Double> raw) {
        double[] p = raw.stream().mapToDouble(Double::doubleValue).toArray();
        double[] q = BenjaminiHochberg.adjust(p);
        for (int i = 0; i < p.length; i++) {
            assertTrue(p[i] <= q[i] + 1e-15 && q[i] <= 1);
            for (int j = 0; j < p.length; j++) {
                if (p[i] <= p[j]) {
                    assertTrue(q[i] <= q[j] + 1e-15);
                }
            }
        }
        double[] reversed = new double[p.length];
        for (int i = 0; i < p.length; i++) {
            reversed[i] = p[p.length - 1 - i];
        }
        double[] qr = BenjaminiHochberg.adjust(reversed);
        for (int i = 0; i < p.length; i++) {
            assertEquals(q[i], qr[p.length - 1 - i], 1e-15, "the order of the inputs must not matter");
        }
    }

    /** The fast draw must be the JDK's draw, call for call, so bootstrap intervals didn't change. */
    @Property
    void fastBoundedDrawIsTheJdkDraw(@ForAll @IntRange(min = 1, max = Integer.MAX_VALUE) int bound, @ForAll long seed) {
        java.util.SplittableRandom jdk = new java.util.SplittableRandom(seed);
        java.util.SplittableRandom ours = new java.util.SplittableRandom(seed);
        ClusterBootstrap.Bounded draw = new ClusterBootstrap.Bounded(bound);
        for (int i = 0; i < 200; i++) {
            assertEquals(jdk.nextInt(bound), draw.next(ours));
        }
        assertEquals(jdk.nextLong(), ours.nextLong(), "both generators must be in the same state");
    }

    @Property
    void fastRemainderIsExact(@ForAll @IntRange(min = 1, max = Integer.MAX_VALUE) int bound,
                              @ForAll @IntRange(min = 0, max = Integer.MAX_VALUE) int u) {
        assertEquals(u % bound, new ClusterBootstrap.Bounded(bound).remainder(u));
    }

    /** A resample's rate is a weighted mean of cluster rates, so the interval lies between the extreme clusters. */
    @Property(tries = 200)
    void bootstrapIsDeterministicAndBoundedByTheClusters(
            @ForAll @Size(min = 1, max = 60) List<@IntRange(min = 1, max = 6) Integer> sizes,
            @ForAll long seed) {
        double[] num = new double[sizes.size()];
        double[] den = new double[sizes.size()];
        double lo = 1;
        double hi = 0;
        java.util.SplittableRandom r = new java.util.SplittableRandom(seed ^ 0x5DEECE66DL);
        for (int i = 0; i < num.length; i++) {
            den[i] = sizes.get(i);
            num[i] = r.nextInt(sizes.get(i) + 1);
            lo = Math.min(lo, num[i] / den[i]);
            hi = Math.max(hi, num[i] / den[i]);
        }
        Interval a = ClusterBootstrap.interval(num, den, seed, 300);
        Interval b = ClusterBootstrap.interval(num, den, seed, 300);
        assertArrayEquals(new double[] {a.low(), a.high()}, new double[] {b.low(), b.high()});
        assertTrue(lo - 1e-12 <= a.low() && a.low() <= a.high() && a.high() <= hi + 1e-12, a::toString);
    }
}
