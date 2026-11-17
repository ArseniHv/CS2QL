package io.github.arsenihv.cs2ql.ingest.strength;

import io.github.arsenihv.cs2ql.ingest.strength.Elo.Prediction;
import java.util.ArrayList;
import java.util.List;

/**
 * How well predicted map win chances match what happened. Log loss and Brier score are lower when better; a coin
 * flip scores log loss ln 2 = 0.6931 and Brier 0.25.
 */
public final class Calibration {

    /** Predictions in [lo, hi): how many, what they predicted on average, and how often the team actually won. */
    public record Bin(double lo, double hi, int n, double meanPredicted, double observed) {
    }

    public record Summary(int n, double logLoss, double brier, List<Bin> bins) {
    }

    private Calibration() {
    }

    public static Summary of(List<Prediction> predictions) {
        int n = predictions.size();
        double logLoss = 0;
        double brier = 0;
        int[] count = new int[10];
        double[] sumP = new double[10];
        int[] wins = new int[10];
        for (Prediction pr : predictions) {
            double p = Math.min(Math.max(pr.p(), 1e-12), 1 - 1e-12);
            double y = pr.won() ? 1 : 0;
            logLoss -= y * Math.log(p) + (1 - y) * Math.log(1 - p);
            brier += (p - y) * (p - y);
            int bin = Math.min((int) (pr.p() * 10), 9);
            count[bin]++;
            sumP[bin] += pr.p();
            wins[bin] += pr.won() ? 1 : 0;
        }
        List<Bin> bins = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            if (count[i] > 0) {
                bins.add(new Bin(i / 10.0, (i + 1) / 10.0, count[i], sumP[i] / count[i], (double) wins[i] / count[i]));
            }
        }
        return new Summary(n, n == 0 ? Double.NaN : logLoss / n, n == 0 ? Double.NaN : brier / n, bins);
    }
}
