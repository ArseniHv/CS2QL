package io.github.arsenihv.cs2ql.ingest.strength;

import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord.MapRecord;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Team strength as one overall Elo rating per team, used only as a hidden statistical control
 * ({@code control strength}, {@code stronger}/{@code weaker}, {@code elo(t)}). It's never shown as a ranking.
 *
 * <ul>
 *   <li><b>No leakage:</b> a series' ratings come only from series earlier in canonical order, never its own maps.
 *   <li><b>Per map:</b> ratings predict a map win, p = 1 / (1 + 10^((opponent - team) / 400)), matching the
 *       baseline model in docs/language.md. Every played map updates both teams, and the updates are applied
 *       together after the series, so all its maps are predicted from the same pre-series ratings.
 *   <li><b>Start:</b> a team starts according to the tier of the first event it appears in, because tiers rarely
 *       play each other and ratings would otherwise take a long time to separate them.
 *   <li><b>New teams</b> move faster for their first maps, and their ratings count as provisional (missing) until
 *       they've played enough maps.
 * </ul>
 */
public final class Elo {

    /**
     * Settings.
     *
     * @param k               points moved per map, before the new-team factor
     * @param newTeamFactor   K multiplier for a team's first {@code newTeamMaps} maps
     * @param newTeamMaps     how long a team counts as new for K
     * @param tierSpread      start rating step between tiers: S, A, B and C start 1.5, 0.5, -0.5 and -1.5 steps from
     *                        1500
     * @param provisionalMaps a rating built on fewer maps than this counts as missing
     */
    public record Params(double k, double newTeamFactor, int newTeamMaps, double tierSpread, int provisionalMaps) {

        /**
         * Chosen by {@link EloTuning} on 2024-03 to 2025-08 (best of 144 settings by log loss, inside the grid);
         * test window 2025-09 onward: log loss 0.6478 against 0.6931 for a coin flip. See docs/elo.md.
         */
        public static final Params DEFAULT = new Params(16, 2, 20, 150, 10);
    }

    /** One team's rating before one series. {@code mapsBefore} counts the team's earlier maps. */
    public record Rating(String sourceId, String team, double before, int mapsBefore) {
    }

    /** One map, predicted from team A's side, for calibration. */
    public record Prediction(LocalDate date, String tier, double p, boolean won, boolean established) {
    }

    public record Result(List<Rating> ratings, List<Prediction> predictions) {
    }

    private static final double BASE = 1500;

    private Elo() {
    }

    public static double mapWinProbability(double rating, double opponent) {
        return 1 / (1 + Math.pow(10, (opponent - rating) / 400));
    }

    /** Start rating for a team first seen in an event of this tier (S, A, B, C, or null). */
    static double start(String tier, Params p) {
        double steps = switch (tier == null ? "" : tier) {
            case "S" -> 1.5;
            case "A" -> 0.5;
            case "B" -> -0.5;
            case "C" -> -1.5;
            default -> 0;
        };
        return BASE + steps * p.tierSpread();
    }

    /**
     * Ratings before every series, for both teams.
     *
     * @param ordered     series in canonical order (oldest first)
     * @param tierOfEvent event title to tier label
     */
    public static Result compute(List<SeriesRecord> ordered, Map<String, String> tierOfEvent, Params p) {
        Map<String, double[]> state = new HashMap<>();  // team -> {rating, maps played}
        List<Rating> ratings = new ArrayList<>(ordered.size() * 2);
        List<Prediction> predictions = new ArrayList<>();
        for (SeriesRecord s : ordered) {
            String tier = tierOfEvent.get(s.event());
            double[] a = state.computeIfAbsent(s.teamA(), t -> new double[] {start(tier, p), 0});
            double[] b = state.computeIfAbsent(s.teamB(), t -> new double[] {start(tier, p), 0});
            ratings.add(new Rating(s.sourceId(), s.teamA(), a[0], (int) a[1]));
            ratings.add(new Rating(s.sourceId(), s.teamB(), b[0], (int) b[1]));
            double pa = mapWinProbability(a[0], b[0]);
            boolean established = a[1] >= p.provisionalMaps() && b[1] >= p.provisionalMaps();
            double kA = a[1] < p.newTeamMaps() ? p.k() * p.newTeamFactor() : p.k();
            double kB = b[1] < p.newTeamMaps() ? p.k() * p.newTeamFactor() : p.k();
            double deltaA = 0;
            double deltaB = 0;
            int played = 0;
            for (MapRecord m : s.maps()) {
                if (!m.played()) {
                    continue;
                }
                played++;
                boolean aWon = m.winner().equals(s.teamA());
                predictions.add(new Prediction(s.playedOn(), tier, pa, aWon, established));
                deltaA += kA * ((aWon ? 1 : 0) - pa);
                deltaB += kB * ((aWon ? 0 : 1) - (1 - pa));
            }
            a[0] += deltaA;
            b[0] += deltaB;
            a[1] += played;
            b[1] += played;
        }
        return new Result(ratings, predictions);
    }
}
