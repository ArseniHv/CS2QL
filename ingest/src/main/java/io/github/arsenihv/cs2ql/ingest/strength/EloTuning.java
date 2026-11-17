package io.github.arsenihv.cs2ql.ingest.strength;

import io.github.arsenihv.cs2ql.ingest.load.Dataset;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord;
import io.github.arsenihv.cs2ql.ingest.strength.Elo.Params;
import io.github.arsenihv.cs2ql.ingest.strength.Elo.Prediction;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * Picks Elo settings from evidence. Settings are scored on map predictions between established teams in a tuning
 * window, then the best one is reported on a later test window it never saw. Only the first months are left out, as
 * burn-in. The provisional threshold and the new-team period are fixed in advance, not tuned, so the scored set of
 * predictions is the same for every candidate.
 */
public final class EloTuning {

    public static final LocalDate TUNE_FROM = LocalDate.of(2024, 3, 1);
    public static final LocalDate TUNE_TO = LocalDate.of(2025, 8, 31);
    public static final LocalDate TEST_FROM = LocalDate.of(2025, 9, 1);

    private record Scored(Params params, Calibration.Summary tune, Calibration.Summary test) {
    }

    private EloTuning() {
    }

    public static void report(Dataset dataset) {
        List<SeriesRecord> ordered = dataset.orderedSeries();
        Map<String, String> tiers = new TreeMap<>();
        dataset.events().forEach((title, e) -> tiers.put(title, e.tier()));

        List<Scored> scored = new ArrayList<>();
        for (double k : new double[] {8, 12, 16, 24, 32, 48}) {
            for (double factor : new double[] {1, 1.5, 2, 3}) {
                for (double spread : new double[] {0, 100, 150, 200, 250, 300}) {
                    Params p = new Params(k, factor, Params.DEFAULT.newTeamMaps(), spread, Params.DEFAULT.provisionalMaps());
                    List<Prediction> all = Elo.compute(ordered, tiers, p).predictions();
                    scored.add(new Scored(p,
                            Calibration.of(filter(all, d -> !d.isBefore(TUNE_FROM) && !d.isAfter(TUNE_TO))),
                            Calibration.of(filter(all, d -> !d.isBefore(TEST_FROM)))));
                }
            }
        }
        scored.sort(Comparator.comparingDouble(s -> s.tune().logLoss()));
        System.out.printf("Elo tuning: %d settings; tune %s..%s, test from %s; established teams only%n",
                scored.size(), TUNE_FROM, TUNE_TO, TEST_FROM);
        System.out.printf("  %-5s %-7s %-7s %12s %12s %12s%n", "K", "newK", "spread", "tune logloss", "test logloss", "test brier");
        for (Scored s : scored.subList(0, Math.min(10, scored.size()))) {
            System.out.printf("  %-5.0f %-7.1f %-7.0f %12.4f %12.4f %12.4f%n", s.params().k(), s.params().newTeamFactor(),
                    s.params().tierSpread(), s.tune().logLoss(), s.test().logLoss(), s.test().brier());
        }
        Scored worst = scored.get(scored.size() - 1);
        System.out.printf("  worst on tune: K %.0f, newK %.1f, spread %.0f -> tune %.4f%n", worst.params().k(),
                worst.params().newTeamFactor(), worst.params().tierSpread(), worst.tune().logLoss());
        Scored best = scored.get(0);
        System.out.printf("Best on tune: %s%n  tune: n %d, log loss %.4f; test: n %d, log loss %.4f, Brier %.4f "
                        + "(coin flip: 0.6931 and 0.2500)%n", best.params(), best.tune().n(), best.tune().logLoss(),
                best.test().n(), best.test().logLoss(), best.test().brier());
        System.out.println("Test-window calibration, each map counted from both teams' side (predicted vs actual):");
        List<Prediction> testBoth = new ArrayList<>();
        for (Prediction pr : filter(Elo.compute(ordered, tiers, best.params()).predictions(), d -> !d.isBefore(TEST_FROM))) {
            testBoth.add(pr);
            testBoth.add(new Prediction(pr.date(), pr.tier(), 1 - pr.p(), !pr.won(), pr.established()));
        }
        for (Calibration.Bin b : Calibration.of(testBoth).bins()) {
            System.out.printf("  p %.1f-%.1f  n %6d  predicted %.3f  actual %.3f%n", b.lo(), b.hi(), b.n(),
                    b.meanPredicted(), b.observed());
        }
        List<Prediction> all = Elo.compute(ordered, tiers, best.params()).predictions();
        System.out.println("Test window by event tier:");
        for (String tier : List.of("S", "A", "B", "C")) {
            Calibration.Summary s = Calibration.of(all.stream()
                    .filter(pr -> pr.established() && !pr.date().isBefore(TEST_FROM) && tier.equals(pr.tier())).toList());
            System.out.printf("  %s  n %6d  log loss %.4f  Brier %.4f%n", tier, s.n(), s.logLoss(), s.brier());
        }
        long established = all.stream().filter(Prediction::established).count();
        System.out.printf("Maps predicted between established teams: %d of %d (%.1f%%)%n", established, all.size(),
                100.0 * established / all.size());
    }

    private static List<Prediction> filter(List<Prediction> all, Predicate<LocalDate> window) {
        return all.stream().filter(p -> p.established() && window.test(p.date())).toList();
    }
}
