package io.github.arsenihv.cs2ql.stats;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class StatsTest {

    private static double r4(double x) {
        return Math.round(x * 10_000) / 10_000.0;
    }

    @Test
    void wilsonMatchesTheReferenceResults() {
        // docs/reference-results.md: 2-1 series won by the map 1 winner, map 1 winner won, series with a decider.
        Interval q01 = Wilson.interval(198, 394);
        assertEquals(0.4534, r4(q01.low()));
        assertEquals(0.5516, r4(q01.high()));
        Interval q02 = Wilson.interval(708, 904);
        assertEquals(0.755, Math.round(q02.low() * 1000) / 1000.0);
        assertEquals(0.809, Math.round(q02.high() * 1000) / 1000.0);
        Interval deciders = Wilson.interval(394, 904);
        assertEquals(0.404, Math.round(deciders.low() * 1000) / 1000.0);
        assertEquals(0.468, Math.round(deciders.high() * 1000) / 1000.0);
    }

    @Test
    void wilsonStaysInsideZeroAndOne() {
        assertEquals(0, Wilson.interval(0, 5).low());
        assertEquals(1, Wilson.interval(5, 5).high());
    }

    @Test
    void exactBinomialMatchesTheResultJsonExample() {
        assertEquals(0.9598, r4(Significance.binomial(198, 394, 0.5)));
        // Symmetric case: k and n - k give the same p-value.
        assertEquals(Significance.binomial(3, 20, 0.5), Significance.binomial(17, 20, 0.5), 1e-12);
        // Known value: 9 of 10 at 1/2 is 22/1024 two-sided.
        assertEquals(22.0 / 1024, Significance.binomial(9, 10, 0.5), 1e-12);
    }

    @Test
    void poissonBinomialAgreesWithBinomialAndHandlesUnequalRows() {
        double[] p = new double[50];
        Arrays.fill(p, 0.3);
        p[0] = 0.3 + 1e-9;  // not all equal, so the Poisson-binomial path runs
        assertEquals(Significance.binomial(22, 50, 0.3), Significance.independent(22, p), 1e-6);
        // Two rows that always succeed and one coin: k = 2 or 3 are equally likely, so both give p = 1.
        assertEquals(1, Significance.independent(2, new double[] {1, 1, 0.5}), 1e-12);
        assertEquals(0, Significance.independent(0, new double[] {1, 1, 0.5}), 1e-12);
    }

    @Test
    void clusteredTestIsOneWhenObservedEqualsExpected() {
        assertEquals(1, Significance.clustered(new double[] {0, 0, 0}));
        // Equal and opposite residuals cancel.
        assertEquals(1, Significance.clustered(new double[] {0.5, -0.5}), 1e-12);
        assertTrue(Significance.clustered(new double[] {0.5, 0.5, 0.5, 0.5, 0.5, 0.5, 0.5, 0.5, 0.5, 0.5}) < 0.01);
    }

    @Test
    void normal() {
        assertEquals(0.975, r4(Normal.cdf(1.96)), 1e-4);
        assertEquals(0.05, r4(Normal.twoSided(1.959964)), 1e-4);
        assertEquals(0.5, Normal.cdf(0), 1e-7);
    }

    @Test
    void benjaminiHochbergMatchesR() {
        // R: p.adjust(c(0.01, 0.04, 0.03, 0.005), "BH")
        assertArrayEquals(new double[] {0.02, 0.04, 0.04, 0.02},
                BenjaminiHochberg.adjust(new double[] {0.01, 0.04, 0.03, 0.005}), 1e-12);
        double[] withGap = BenjaminiHochberg.adjust(new double[] {0.5, Double.NaN});
        assertEquals(0.5, withGap[0]);
        assertTrue(Double.isNaN(withGap[1]));
    }

    @Test
    void bootstrapIsDeterministicAndNearWilsonForSingleRowClusters() {
        double[] hits = new double[400];
        double[] rows = new double[400];
        Arrays.fill(rows, 1);
        for (int i = 0; i < 200; i++) {
            hits[i] = 1;
        }
        long seed = Seeds.of("sha256:abc", "lp_test");
        Interval a = ClusterBootstrap.interval(hits, rows, seed);
        Interval b = ClusterBootstrap.interval(hits, rows, seed);
        assertEquals(a, b);
        Interval w = Wilson.interval(200, 400);
        assertEquals(w.low(), a.low(), 0.01);
        assertEquals(w.high(), a.high(), 0.01);
    }

    @Test
    void bootstrapWidensForCorrelatedRows() {
        // 100 series with two identical rows each: as uncertain as 100 rows, not 200.
        double[] hits = new double[100];
        double[] rows = new double[100];
        Arrays.fill(rows, 2);
        for (int i = 0; i < 50; i++) {
            hits[i] = 2;
        }
        Interval clustered = ClusterBootstrap.interval(hits, rows, 7);
        Interval naive = Wilson.interval(100, 200);
        assertTrue(clustered.high() - clustered.low() > (naive.high() - naive.low()) * 1.25);
    }

    @Test
    void seedsAreStable() {
        assertEquals(Seeds.of("a", "b"), Seeds.of("a:b"));
        assertTrue(Seeds.of("a", "b") != Seeds.of("a", "c"));
    }

    @Test
    void quantileInterpolates() {
        assertEquals(2.5, ClusterBootstrap.quantile(new double[] {1, 2, 3, 4}, 0.5), 1e-12);
    }
}
