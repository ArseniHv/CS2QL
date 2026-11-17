package io.github.arsenihv.cs2ql.ingest.prototype;

import io.github.arsenihv.cs2ql.ingest.load.Dataset;
import io.github.arsenihv.cs2ql.ingest.load.Dataset.Alias;
import io.github.arsenihv.cs2ql.ingest.load.Dataset.EventInfo;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord.MapRecord;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord.VetoStep;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Loads the prototype CSV ({@code map_picks_last6m_top50.csv}: bo3.gg data, Mar to Sep 2025, research and tests
 * only) with the reference rules from docs/reference-results.md. It must give 904 BO3s, 510 at 2-0 and 394 at 2-1.
 *
 * <ul>
 *   <li>{@code map_order} is a veto step (3 and 4 are picks, 7 the decider, BO5 uses 3 to 7). Sorting by it gives
 *       play order.
 *   <li>Teams are identified by name, since the source has no ids worth trusting.
 *   <li>Strength is the source's rank, stored as -rank so that a higher rating means a stronger team. That gives
 *       an ordering for stronger/weaker, not calibrated Elo, so the capabilities say strength "rank", elo false.
 *   <li>No times: same-day order follows match_id, which is arbitrary but fixed.
 * </ul>
 */
public final class PrototypeIngest {

    public record Report(Dataset dataset, int rows, int matches) {
    }

    private record Row(String date, String map, int step, String pickedBy, String teamA, String teamB,
                       String rankA, String rankB, String winner) {
    }

    private PrototypeIngest() {
    }

    public static Report build(Path csv) throws IOException {
        List<Map<String, String>> raw = Csv.read(csv);
        SortedMap<Long, List<Row>> byMatch = new TreeMap<>();
        for (Map<String, String> r : raw) {
            byMatch.computeIfAbsent(Long.parseLong(r.get("match_id").trim()), k -> new ArrayList<>()).add(new Row(
                    r.get("date").trim(), r.get("map").trim(), (int) Double.parseDouble(r.get("map_order").trim()),
                    r.get("picked_by").trim(), r.get("team_A").trim(), r.get("team_B").trim(),
                    r.get("team_A_rank"), r.get("team_B_rank"), r.get("winner").trim()));
        }

        List<SeriesRecord> series = new ArrayList<>();
        List<Dataset.Strength> strength = new ArrayList<>();
        SortedMap<String, Integer> rejected = new TreeMap<>();
        Map<String, LocalDate[]> seen = new TreeMap<>();
        for (Map.Entry<Long, List<Row>> e : byMatch.entrySet()) {
            List<Row> rows = new ArrayList<>(e.getValue());
            rows.sort(Comparator.comparingInt(Row::step));
            List<Integer> steps = rows.stream().map(Row::step).toList();
            if (new HashSet<>(steps).size() != steps.size()) {
                rejected.merge("duplicate veto step", 1, Integer::sum);
                continue;
            }
            String format = format(steps);
            if (format == null) {
                rejected.merge("unknown format, steps " + steps, 1, Integer::sum);
                continue;
            }
            String a = rows.get(0).teamA();
            String b = rows.get(0).teamB();
            String reason = invalid(format, rows, a, b);
            if (reason != null) {
                rejected.merge(format + ": " + reason, 1, Integer::sum);
                continue;
            }
            String id = String.format(Locale.ROOT, "%09d", e.getKey());
            List<MapRecord> maps = new ArrayList<>();
            List<VetoStep> veto = new ArrayList<>();
            int mapsA = 0;
            for (int i = 0; i < rows.size(); i++) {
                Row r = rows.get(i);
                boolean decider = r.pickedBy().equalsIgnoreCase("decider");
                String picker = r.pickedBy().equals(a) || r.pickedBy().equals(b) ? r.pickedBy() : null;
                maps.add(new MapRecord(i + 1, r.map(), true, decider, r.winner(), null, null, picker));
                if (decider) {
                    veto.add(new VetoStep(r.step(), null, "decider", r.map()));
                } else if (picker != null) {
                    veto.add(new VetoStep(r.step(), picker, "pick", r.map()));
                }
                mapsA += r.winner().equals(a) ? 1 : 0;
            }
            int mapsB = rows.size() - mapsA;
            LocalDate date = LocalDate.parse(rows.get(0).date());
            series.add(new SeriesRecord(id, null, date, null, format, a, b, mapsA, mapsB, mapsA > mapsB ? a : b,
                    List.copyOf(maps), List.copyOf(veto)));
            addRank(strength, id, a, rows.get(0).rankA());
            addRank(strength, id, b, rows.get(0).rankB());
            for (String team : List.of(a, b)) {
                seen.merge(team, new LocalDate[] {date, date}, (x, y) -> new LocalDate[] {
                        x[0].isBefore(y[0]) ? x[0] : y[0], x[1].isAfter(y[1]) ? x[1] : y[1]});
            }
        }

        SortedMap<String, List<Alias>> teams = new TreeMap<>();
        seen.forEach((name, range) -> teams.put(name, List.of(new Alias(name, range[0], range[1]))));
        LocalDate from = series.stream().map(SeriesRecord::playedOn).min(LocalDate::compareTo).orElse(null);
        LocalDate to = series.stream().map(SeriesRecord::playedOn).max(LocalDate::compareTo).orElse(null);
        Map<String, Object> capabilities = new LinkedHashMap<>();
        capabilities.put("results", true);
        capabilities.put("map_order", true);
        capabilities.put("rounds", false);
        capabilities.put("picks", true);
        capabilities.put("bans", false);
        capabilities.put("veto_order", false);
        capabilities.put("unplayed_maps", false);
        capabilities.put("strength", "rank");
        capabilities.put("elo", false);
        capabilities.put("events", false);
        capabilities.put("tier", false);
        capabilities.put("lan", false);
        Map<String, String> coverage = new LinkedHashMap<>();
        coverage.put("from", String.valueOf(from));
        coverage.put("to", String.valueOf(to));
        capabilities.put("coverage", coverage);
        Map<String, String> source = new LinkedHashMap<>();
        source.put("name", "lc-leonardo/cs2-match-prediction map_picks_last6m_top50.csv");
        source.put("data_from", "bo3.gg");
        source.put("use", "research and tests only");
        source.put("sha256", sha256(csv));
        SortedMap<String, EventInfo> events = new TreeMap<>();
        Dataset dataset = new Dataset("prototype", events, teams, series, strength, rejected, capabilities,
                List.of(source));
        return new Report(dataset, raw.size(), byMatch.size());
    }

    static String format(List<Integer> steps) {
        if (steps.equals(List.of(7))) {
            return "bo1";
        }
        if (steps.contains(5) || steps.contains(6)) {
            return "bo5";
        }
        if (List.of(3, 4, 7).containsAll(steps) && (steps.size() == 2 || steps.size() == 3)) {
            return "bo3";
        }
        return null;
    }

    /** The reference rules for BO3, and the equivalent checks for BO1 and BO5. Null means valid. */
    static String invalid(String format, List<Row> rows, String a, String b) {
        List<String> winners = rows.stream().map(Row::winner).toList();
        List<Boolean> deciders = rows.stream().map(r -> r.pickedBy().equalsIgnoreCase("decider")).toList();
        if (winners.stream().anyMatch(w -> !w.equals(a) && !w.equals(b))) {
            return "winner not a participant";
        }
        switch (format) {
            case "bo1" -> {
                return deciders.equals(List.of(true)) ? null : "BO1 map not labelled decider";
            }
            case "bo3" -> {
                if (rows.size() == 2) {
                    if (deciders.contains(true)) {
                        return "decider before map 3";
                    }
                    return winners.get(0).equals(winners.get(1)) ? null : "2 maps split 1-1";
                }
                if (winners.get(0).equals(winners.get(1))) {
                    return "3 maps, not a valid 2-1 order";
                }
                return !deciders.get(2) || deciders.get(0) || deciders.get(1) ? "map 3 not the only decider" : null;
            }
            default -> {
                Map<String, Integer> wins = new TreeMap<>();
                for (int i = 0; i < winners.size(); i++) {
                    int n = wins.merge(winners.get(i), 1, Integer::sum);
                    if (n == 3 && i != winners.size() - 1) {
                        return "BO5 decided before the last map";
                    }
                }
                if (wins.values().stream().mapToInt(Integer::intValue).max().orElse(0) != 3) {
                    return "BO5 without 3 map wins";
                }
                boolean early = deciders.subList(0, Math.min(4, deciders.size())).contains(true);
                boolean lastNotDecider = deciders.size() == 5 && !deciders.get(4);
                return early || lastNotDecider ? "BO5 decider in the wrong place" : null;
            }
        }
    }

    private static void addRank(List<Dataset.Strength> out, String id, String team, String rank) {
        if (rank == null || rank.isBlank()) {
            return;
        }
        try {
            out.add(Dataset.Strength.of(id, team, -(int) Double.parseDouble(rank.trim())));
        } catch (NumberFormatException e) {
            // an unreadable rank is missing, like an empty one
        }
    }

    private static String sha256(Path file) throws IOException {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
