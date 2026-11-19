package io.github.arsenihv.cs2ql.ingest.testing;



import io.github.arsenihv.cs2ql.ingest.load.Dataset;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord.MapRecord;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * A seeded random dataset with the shapes real data has: every format and score, unplayed deciders listed for
 * most 2-0s but not all, maps without round scores, events with and without tier and LAN flags, and enough
 * Vitality vs Spirit series for example Q06, map pickers (a few unknown), seven-step vetoes for most series, and
 * whole-number ratings for every team, so some series have no stronger team. Small enough to load in a second, so differential tests run in CI.
 */
public final class SyntheticData {

    public static final List<String> TEAMS = List.of("Vitality", "Spirit", "Natus Vincere", "G2", "FaZe", "MOUZ",
            "Team Liquid", "Heroic");
    public static final List<String> MAPS = List.of("Ancient", "Anubis", "Dust2", "Inferno", "Mirage", "Nuke", "Train");
    public static final List<String> EVENTS = List.of("Cup A", "Cup B", "Major C", "League D");

    private SyntheticData() {
    }

    public static Dataset build(long seed, int count) {
        Random r = new Random(seed);
        LocalDate start = LocalDate.of(2024, 11, 1);
        LocalDate end = start.plusDays((count - 1) / 3);
        SortedMap<String, Dataset.EventInfo> events = new TreeMap<>();
        events.put("Cup A", new Dataset.EventInfo("A", true));
        events.put("Cup B", new Dataset.EventInfo("B", false));
        events.put("Major C", new Dataset.EventInfo("S", null));  // LAN unknown
        events.put("League D", new Dataset.EventInfo(null, false));  // tier unknown
        SortedMap<String, List<Dataset.Alias>> teams = new TreeMap<>();
        for (String t : TEAMS) {
            teams.put(t, List.of(new Dataset.Alias(t.toLowerCase(java.util.Locale.ROOT).replace(" ", ""), start, end)));
        }

        List<SeriesRecord> series = new ArrayList<>();
        List<Dataset.Strength> strength = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            LocalDate day = start.plusDays(i / 3);
            String format = pick(r, 25, 65);
            String a;
            String b;
            if (r.nextInt(100) < 8) {
                a = "Vitality";
                b = "Spirit";
                if (r.nextBoolean()) {
                    a = "Spirit";
                    b = "Vitality";
                }
            } else {
                a = TEAMS.get(r.nextInt(TEAMS.size()));
                do {
                    b = TEAMS.get(r.nextInt(TEAMS.size()));
                } while (b.equals(a));
            }
            String first = r.nextBoolean() ? a : b;
            String second = first.equals(a) ? b : a;
            int need = format.equals("bo1") ? 1 : format.equals("bo3") ? 2 : 3;
            int slots = need * 2 - 1;
            List<String> pool = new ArrayList<>(MAPS);
            java.util.Collections.shuffle(pool, r);
            List<MapRecord> maps = new ArrayList<>();
            int winsA = 0;
            int winsB = 0;
            int number = 0;
            while (winsA < need && winsB < need) {
                number++;
                boolean aWins = r.nextInt(100) < 55;
                winsA += aWins ? 1 : 0;
                winsB += aWins ? 0 : 1;
                Integer ra = null;
                Integer rb = null;
                if (r.nextInt(100) >= 8) {  // 8% of maps have no round score
                    int loser = r.nextInt(100) < 12 ? 14 + 3 * r.nextInt(3) : r.nextInt(12);
                    int winner = loser >= 14 ? loser + 2 + (r.nextInt(4) == 0 ? 1 : 0) : 13;
                    ra = aWins ? winner : loser;
                    rb = aWins ? loser : winner;
                }
                // The first team picks the odd maps, the other the even ones. 3% of pickers are unknown.
                String picker = number == slots || r.nextInt(100) < 3 ? null : number % 2 == 1 ? first : second;
                maps.add(new MapRecord(number, pool.get(number - 1), true, number == slots, aWins ? a : b, ra, rb,
                        picker));
            }
            if (number < slots && r.nextInt(100) < 80) {  // most sources list the unplayed decider
                maps.add(new MapRecord(slots, pool.get(slots - 1), false, true, null, null, null));
            }
            List<SeriesRecord.VetoStep> veto = r.nextInt(100) < 85 ? veto(format, pool, first, second) : List.of();
            String event = r.nextInt(100) < 10 ? null : EVENTS.get(r.nextInt(EVENTS.size()));
            String id = "syn" + i;
            series.add(new SeriesRecord(id, event, day, null, format, a, b, winsA, winsB,
                    winsA == need ? a : b, List.copyOf(maps), veto));
            // Whole-number ratings, so some series have tied teams and no stronger team.
            strength.add(Dataset.Strength.of(id, a, 1450 + r.nextInt(31)));
            strength.add(Dataset.Strength.of(id, b, 1450 + r.nextInt(31)));
        }
        Map<String, Object> capabilities = new LinkedHashMap<>();
        capabilities.put("results", true);
        capabilities.put("map_order", true);
        capabilities.put("rounds", true);
        capabilities.put("picks", true);
        capabilities.put("bans", true);
        capabilities.put("veto_order", true);
        capabilities.put("unplayed_maps", true);
        capabilities.put("strength", "elo");
        capabilities.put("elo", true);
        capabilities.put("events", true);
        capabilities.put("tier", true);
        capabilities.put("lan", true);
        Map<String, String> coverage = new LinkedHashMap<>();
        coverage.put("from", start.toString());
        coverage.put("to", end.toString());
        capabilities.put("coverage", coverage);
        Map<String, String> source = new LinkedHashMap<>();
        source.put("name", "synthetic test data, seed " + seed);
        source.put("licence", "test only");
        return new Dataset("synthetic", events, teams, series, strength, new TreeMap<>(), capabilities, List.of(source));
    }

    /**
     * A seven-map veto matching the maps: {@code pool} is in play order, the decider at index slots - 1, then the
     * bans. BO1: six bans, then the decider. BO3: ban, ban, pick, pick, ban, ban, decider. BO5: ban, ban, four picks,
     * decider.
     */
    private static List<SeriesRecord.VetoStep> veto(String format, List<String> pool, String first, String second) {
        List<SeriesRecord.VetoStep> out = new ArrayList<>();
        List<String> actions = switch (format) {
            case "bo1" -> List.of("ban", "ban", "ban", "ban", "ban", "ban");
            case "bo3" -> List.of("ban", "ban", "pick", "pick", "ban", "ban");
            default -> List.of("ban", "ban", "pick", "pick", "pick", "pick");
        };
        int slots = format.equals("bo1") ? 1 : format.equals("bo3") ? 3 : 5;
        int pick = 0;
        int ban = slots;
        for (int step = 1; step <= 6; step++) {
            String action = actions.get(step - 1);
            String map = action.equals("pick") ? pool.get(pick++) : pool.get(ban++);
            out.add(new SeriesRecord.VetoStep(step, step % 2 == 1 ? first : second, action, map));
        }
        out.add(new SeriesRecord.VetoStep(7, null, "decider", pool.get(slots - 1)));
        return List.copyOf(out);
    }

    private static String pick(Random r, int bo1, int bo3) {
        int x = r.nextInt(100);
        return x < bo1 ? "bo1" : x < bo1 + bo3 ? "bo3" : "bo5";
    }
}
