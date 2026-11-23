package io.github.arsenihv.cs2ql.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Verdict wording, including gaps within the strength model's known error for series results (W111). */
class VerdictTest {

    @Test
    void plainVerdicts() {
        assertEquals("consistent with the coin-flip baseline of 50.0%", Statistics.verdict(0.494, 0.5, false, 0.12,
                false));
        assertEquals("higher than the coin-flip baseline of 75.0%; chance alone rarely gives a gap this large"
                + " (p < 0.0001)", Statistics.verdict(0.8024, 0.75, false, 0.0, false));
    }

    @Test
    void aGapWithinTheW111BiasIsNoClearSign() {
        // The hot-streak query on lp_5786f7df2c0b: 54.62% against 55.86% expected, p = 0.0001.
        String v = Statistics.biasedStrengthVerdict(0.5462, 0.5586, 0.0001, false);
        assertTrue(v.startsWith("no clear sign of a difference from the strength-expected rate of 55.9%"), v);
        assertTrue(v.contains("gap (1.2 points)"), v);
        assertTrue(v.contains("W111") && v.contains("p = 0.0001 would hold only if"), v);
        // The fatigue query: higher than expected by 1.1 points, still within the bias.
        assertTrue(Statistics.biasedStrengthVerdict(0.5031, 0.4917, 0.0, false).startsWith("no clear sign"));
    }

    @Test
    void aGapBeyondTheBiasIsStillReported() {
        // The stronger team wins a BO3: 64.57% against 66.50% expected is 1.9 points, inside; 4 points is outside.
        assertTrue(Statistics.biasedStrengthVerdict(0.6457, 0.6650, 0.0, false).startsWith("no clear sign"));
        String v = Statistics.biasedStrengthVerdict(0.62, 0.66, 0.0, false);
        assertTrue(v.startsWith("lower than the strength-expected rate of 66.0%; chance alone"), v);
        assertTrue(v.endsWith("overstates favourites in series results by about 2 points (W111)"), v);
        // Not significant: consistent, with the caveat.
        assertTrue(Statistics.biasedStrengthVerdict(0.5042, 0.5052, 0.80, false)
                .startsWith("consistent with the strength-expected rate of 50.5%"));
    }

    @Test
    void adjustedPValuesSayAdjusted() {
        assertTrue(Statistics.biasedStrengthVerdict(0.55, 0.56, 0.001, true).contains("Adjusted p = 0.001"));
    }
}
