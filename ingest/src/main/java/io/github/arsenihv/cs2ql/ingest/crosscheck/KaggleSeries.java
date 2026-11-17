package io.github.arsenihv.cs2ql.ingest.crosscheck;

import io.github.arsenihv.cs2ql.ingest.liquipedia.SeriesBuilder;
import io.github.arsenihv.cs2ql.ingest.prototype.Csv;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Complete series from the Kaggle {@code ektarr} CSV, for cross-checking only. The rules follow
 * research/kaggle_check.py, except that map order isn't validated, because order is one of the things compared.
 *
 * <ul>
 *   <li>Map winners come from round scores, never {@code team1_win}, whose meaning changes in March 2026.
 *   <li>Maps are ordered by {@code game_id}, since all maps of a match share one timestamp.
 *   <li>A series counts only if every map row is present with a name and rounds, the map wins add up to the match
 *       score, and the format is BO1, BO3 or BO5.
 * </ul>
 */
public record KaggleSeries(String matchId, LocalDate date, String tournament, String format, String team1, String team2,
                           List<KaggleMap> maps, Integer tier) {

    /** One map in game_id order. {@code winner} is team1 or team2. */
    public record KaggleMap(String name, int rounds1, int rounds2, String winner) {
    }

    /** Series plus counts of matches that couldn't be used, by reason. */
    public record Read(List<KaggleSeries> series, SortedMap<String, Integer> skipped) {
    }

    private static final Set<String> COLUMNS = Set.of("match_id", "game_id", "tournament", "team1", "team2",
            "score1_match", "score2_match", "is_total", "bestOf", "score1_game", "score2_game", "map_name", "datetime");

    public static Read read(Path allTiersCsv) throws IOException {
        Map<String, List<Map<String, String>>> totals = new HashMap<>();
        Map<String, List<Map<String, String>>> maps = new HashMap<>();
        for (Map<String, String> r : Csv.read(allTiersCsv, COLUMNS)) {
            (r.get("is_total").equals("True") ? totals : maps).computeIfAbsent(r.get("match_id"), k -> new ArrayList<>()).add(r);
        }
        Map<String, Integer> tiers = tiers(allTiersCsv.getParent());
        SortedMap<String, Integer> skipped = new TreeMap<>();
        List<KaggleSeries> out = new ArrayList<>();
        for (Map.Entry<String, List<Map<String, String>>> e : new TreeMap<>(totals).entrySet()) {
            if (e.getValue().size() > 1) {
                skipped.merge("duplicate match_id", 1, Integer::sum);
                continue;
            }
            Map<String, String> t = e.getValue().get(0);
            Integer bestOf = toInt(t.get("bestOf"));
            Integer s1 = toInt(t.get("score1_match"));
            Integer s2 = toInt(t.get("score2_match"));
            List<Map<String, String>> rows = new ArrayList<>(maps.getOrDefault(e.getKey(), List.of()));
            rows.sort(Comparator.comparingLong(r -> Long.parseLong(r.get("game_id"))));
            String reason = null;
            if (bestOf == null || (bestOf != 1 && bestOf != 3 && bestOf != 5)) {
                reason = "format not BO1, BO3 or BO5";
            } else if (rows.isEmpty()) {
                reason = "no map rows";
            } else if (s1 == null || s2 == null || rows.size() != s1 + s2) {
                reason = "map rows missing or extra";
            }
            List<KaggleMap> km = new ArrayList<>();
            if (reason == null) {
                for (Map<String, String> r : rows) {
                    Integer a = toInt(r.get("score1_game"));
                    Integer b = toInt(r.get("score2_game"));
                    String name = r.get("map_name") == null ? null : SeriesBuilder.canonicalMap(r.get("map_name"));
                    if (a == null || b == null || name == null || a.equals(b)) {
                        reason = "map without pool name or a winner";
                        break;
                    }
                    km.add(new KaggleMap(name, a, b, a > b ? t.get("team1") : t.get("team2")));
                }
            }
            if (reason == null) {
                long w1 = km.stream().filter(m -> m.winner().equals(t.get("team1"))).count();
                if (w1 != s1 || km.size() - w1 != s2) {
                    reason = "map winners disagree with match score";
                }
            }
            if (reason != null) {
                skipped.merge(reason, 1, Integer::sum);
                continue;
            }
            out.add(new KaggleSeries(e.getKey(), LocalDate.parse(t.get("datetime").substring(0, 10)), t.get("tournament"),
                    "bo" + bestOf, t.get("team1"), t.get("team2"), List.copyOf(km), tiers.get(e.getKey())));
        }
        return new Read(out, skipped);
    }

    /** Match id to tier from the sibling cs2_tier{1,2,3}_games.csv files, if present. */
    static Map<String, Integer> tiers(Path folder) throws IOException {
        Map<String, Integer> out = new HashMap<>();
        for (int tier = 1; tier <= 3; tier++) {
            Path f = folder.resolve("cs2_tier" + tier + "_games.csv");
            if (!Files.exists(f)) {
                return Map.of();
            }
            for (Map<String, String> r : Csv.read(f, Set.of("match_id"))) {
                out.put(r.get("match_id"), tier);
            }
        }
        return out;
    }

    static Integer toInt(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return (int) Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
