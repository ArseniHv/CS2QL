package io.github.arsenihv.cs2ql.ingest.crosscheck;

import io.github.arsenihv.cs2ql.ingest.crosscheck.KaggleSeries.KaggleMap;
import io.github.arsenihv.cs2ql.ingest.load.Dataset;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord.MapRecord;
import java.io.PrintStream;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Compares a Liquipedia dataset with Kaggle, series by series, and counts every disagreement by kind.
 *
 * <p>Series are joined without team names: same date within a day, and the same maps with the same unordered
 * round scores. Team names, map order, map winners and format are then compared. Kaggle series with no exact join
 * get a second, looser pass: same date, map names and teams, but different round scores.
 */
public final class KaggleCrossCheck {

    /** Counts by outcome, and up to five examples per outcome. */
    public record Result(SortedMap<String, Integer> counts, SortedMap<String, List<String>> examples) {

        public int count(String key) {
            return counts.getOrDefault(key, 0);
        }
    }

    public static final String JOINED = "joined";
    public static final String AMBIGUOUS = "ambiguous (several Liquipedia series fit)";
    public static final String SCORES_DIFFER = "not joined: same teams, date and maps, different round scores";
    public static final String NOT_FOUND = "not joined: no Liquipedia series";
    public static final String TEAMS_DIFFER = "joined, team names don't match";
    public static final String ORDER_DIFFERS = "joined, map order differs";
    public static final String WINNER_DIFFERS = "joined, a map winner differs";
    public static final String FORMAT_DIFFERS = "joined, format differs";
    public static final String KAGGLE_IMPOSSIBLE = "joined, Kaggle order impossible (one team won maps 1 and 2 of a 2-1)";
    public static final String KAGGLE_IMPOSSIBLE_FIXED = "joined, Kaggle order impossible, Liquipedia order valid";
    public static final String LIQUIPEDIA_ONLY = "Liquipedia series in Kaggle's date range with no Kaggle match";

    private KaggleCrossCheck() {
    }

    /**
     * Lower case, accents removed, letters and digits only, without "team" in front or "esports", "gaming" and
     * the like behind.
     */
    static String norm(String name) {
        String s = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        s = s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", "");
        s = s.replaceFirst("^team", "");
        return s.replaceFirst("(esports|esport|gaming|team|clan)$", "");
    }

    static String signature(List<String> names, List<int[]> rounds) {
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            int[] r = rounds.get(i);
            parts.add(names.get(i) + ":" + Math.max(r[0], r[1]) + "-" + Math.min(r[0], r[1]));
        }
        parts.sort(String::compareTo);
        return String.join(",", parts);
    }

    static String nameSignature(List<String> names) {
        List<String> sorted = new ArrayList<>(names);
        sorted.sort(String::compareTo);
        return String.join(",", sorted);
    }

    public static Result run(Dataset liquipedia, List<KaggleSeries> kaggle) {
        Map<String, Set<String>> aliases = new HashMap<>();
        liquipedia.teams().forEach((page, list) -> {
            Set<String> set = new HashSet<>();
            set.add(norm(page));
            list.forEach(a -> set.add(norm(a.alias())));
            aliases.put(page, set);
        });
        Map<String, List<SeriesRecord>> byScores = new HashMap<>();
        Map<String, List<SeriesRecord>> byNames = new HashMap<>();
        for (SeriesRecord s : liquipedia.series()) {
            List<String> names = new ArrayList<>();
            List<int[]> rounds = new ArrayList<>();
            for (MapRecord m : s.maps()) {
                if (m.played()) {
                    names.add(m.name());
                    rounds.add(new int[] {m.roundsA(), m.roundsB()});
                }
            }
            byScores.computeIfAbsent(signature(names, rounds), k -> new ArrayList<>()).add(s);
            byNames.computeIfAbsent(nameSignature(names), k -> new ArrayList<>()).add(s);
        }

        SortedMap<String, Integer> counts = new TreeMap<>();
        SortedMap<String, List<String>> examples = new TreeMap<>();
        Set<String> used = new HashSet<>();
        LocalDate from = null;
        LocalDate to = null;
        for (KaggleSeries k : kaggle) {
            from = from == null || k.date().isBefore(from) ? k.date() : from;
            to = to == null || k.date().isAfter(to) ? k.date() : to;
            List<String> names = k.maps().stream().map(KaggleMap::name).toList();
            List<int[]> rounds = k.maps().stream().map(m -> new int[] {m.rounds1(), m.rounds2()}).toList();
            List<SeriesRecord> near = near(byScores.get(signature(names, rounds)), k.date());
            if (near.size() > 1) {
                List<SeriesRecord> sameTeams = near.stream().filter(s -> teamsAgree(k, s, aliases)).toList();
                near = sameTeams.size() == 1 ? sameTeams : near;
            }
            if (near.size() > 1) {
                add(counts, examples, AMBIGUOUS, k, near.size() + " candidates");
                continue;
            }
            if (near.isEmpty()) {
                boolean scoresDiffer = near(byNames.get(nameSignature(names)), k.date()).stream()
                        .anyMatch(s -> teamsAgree(k, s, aliases));
                add(counts, examples, scoresDiffer ? SCORES_DIFFER : NOT_FOUND, k,
                        "tier " + k.tier() + ", " + k.tournament());
                if (!scoresDiffer) {
                    counts.merge(NOT_FOUND + " | tier " + k.tier() + " | " + k.date().getYear(), 1, Integer::sum);
                }
                continue;
            }
            SeriesRecord s = near.get(0);
            used.add(s.sourceId());
            counts.merge(JOINED, 1, Integer::sum);
            compare(k, s, aliases, counts, examples);
        }
        for (SeriesRecord s : liquipedia.series()) {
            if (from != null && !s.playedOn().isBefore(from) && !s.playedOn().isAfter(to) && !used.contains(s.sourceId())) {
                counts.merge(LIQUIPEDIA_ONLY, 1, Integer::sum);
            }
        }
        return new Result(counts, examples);
    }

    private static void compare(KaggleSeries k, SeriesRecord s, Map<String, Set<String>> aliases,
                                SortedMap<String, Integer> counts, SortedMap<String, List<String>> examples) {
        boolean teams = teamsAgree(k, s, aliases);
        if (!teams) {
            add(counts, examples, TEAMS_DIFFER, k, "Liquipedia: " + s.teamA() + " vs " + s.teamB());
        }
        if (!k.format().equals(s.format())) {
            add(counts, examples, FORMAT_DIFFERS, k, "Liquipedia " + s.format());
        }
        List<String> lpOrder = s.maps().stream().filter(MapRecord::played).map(MapRecord::name).toList();
        List<String> kOrder = k.maps().stream().map(KaggleMap::name).toList();
        if (!lpOrder.equals(kOrder)) {
            add(counts, examples, ORDER_DIFFERS, k, "Kaggle " + kOrder + ", Liquipedia " + lpOrder);
        }
        if (teams) {
            for (KaggleMap km : k.maps()) {
                MapRecord lm = s.maps().stream().filter(m -> m.played() && m.name().equals(km.name())).findFirst().orElseThrow();
                if (!aliases.get(lm.winner()).contains(norm(km.winner()))) {
                    add(counts, examples, WINNER_DIFFERS, k, km.name() + ": Kaggle " + km.winner() + ", Liquipedia " + lm.winner());
                    break;
                }
            }
        }
        if (k.format().equals("bo3") && k.maps().size() == 3
                && k.maps().get(0).winner().equals(k.maps().get(1).winner())) {
            add(counts, examples, KAGGLE_IMPOSSIBLE, k, "Kaggle " + kOrder + ", Liquipedia " + lpOrder);
            List<MapRecord> played = s.maps().stream().filter(MapRecord::played).toList();
            if (!played.get(0).winner().equals(played.get(1).winner())) {
                counts.merge(KAGGLE_IMPOSSIBLE_FIXED, 1, Integer::sum);
            }
        }
    }

    private static List<SeriesRecord> near(List<SeriesRecord> candidates, LocalDate date) {
        if (candidates == null) {
            return List.of();
        }
        return candidates.stream().filter(s -> Math.abs(ChronoUnit.DAYS.between(s.playedOn(), date)) <= 1).toList();
    }

    static boolean teamsAgree(KaggleSeries k, SeriesRecord s, Map<String, Set<String>> aliases) {
        Set<String> a = aliases.getOrDefault(s.teamA(), Set.of());
        Set<String> b = aliases.getOrDefault(s.teamB(), Set.of());
        String t1 = norm(k.team1());
        String t2 = norm(k.team2());
        return (a.contains(t1) && b.contains(t2)) || (a.contains(t2) && b.contains(t1));
    }

    private static void add(SortedMap<String, Integer> counts, SortedMap<String, List<String>> examples, String key,
                            KaggleSeries k, String detail) {
        counts.merge(key, 1, Integer::sum);
        List<String> list = examples.computeIfAbsent(key, x -> new ArrayList<>());
        if (list.size() < 8) {
            list.add(k.date() + " " + k.team1() + " vs " + k.team2() + " (Kaggle " + k.matchId() + "): " + detail);
        }
    }

    public static void print(Result r, KaggleSeries.Read kaggle, PrintStream out) {
        int k = kaggle.series().size();
        int joined = r.count(JOINED);
        out.printf("Kaggle complete series: %d (skipped %s)%n", k, kaggle.skipped());
        out.printf("Joined to Liquipedia: %d (%.1f%%)%n", joined, 100.0 * joined / k);
        for (String key : List.of(TEAMS_DIFFER, FORMAT_DIFFERS, ORDER_DIFFERS, WINNER_DIFFERS, KAGGLE_IMPOSSIBLE,
                KAGGLE_IMPOSSIBLE_FIXED)) {
            out.printf("  %-75s %6d (%.2f%% of joined)%n", key, r.count(key), 100.0 * r.count(key) / joined);
        }
        for (String key : List.of(SCORES_DIFFER, NOT_FOUND, AMBIGUOUS)) {
            out.printf("%-77s %6d (%.1f%% of Kaggle)%n", key, r.count(key), 100.0 * r.count(key) / k);
        }
        out.println("Not joined, by Kaggle tier and year:");
        r.counts().forEach((key, n) -> {
            if (key.startsWith(NOT_FOUND + " | ")) {
                out.printf("  %-30s %6d%n", key.substring(NOT_FOUND.length() + 3), n);
            }
        });
        out.printf("%s: %d%n", LIQUIPEDIA_ONLY, r.count(LIQUIPEDIA_ONLY));
        out.println("Examples:");
        r.examples().forEach((key, list) -> {
            out.println("  " + key);
            list.forEach(e -> out.println("    " + e));
        });
    }
}
