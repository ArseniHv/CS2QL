package io.github.arsenihv.cs2ql.ingest.liquipedia;

import io.github.arsenihv.cs2ql.ingest.liquipedia.RawMatch.MapSlot;
import io.github.arsenihv.cs2ql.ingest.liquipedia.RawMatch.Opponent;
import io.github.arsenihv.cs2ql.ingest.liquipedia.RawMatch.Status;
import io.github.arsenihv.cs2ql.ingest.liquipedia.TeamResolver.Team;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord.MapRecord;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;

/**
 * Turns one parsed match into a validated series, or names the reason it can't be one. Every rejection is
 * counted by the caller, so nothing is dropped silently.
 */
public final class SeriesBuilder {

    /** The result of validating one match. */
    public sealed interface Outcome permits Accepted, Rejected {
    }

    public record Accepted(SeriesRecord series) implements Outcome {
    }

    public record Rejected(String reason) implements Outcome {
    }

    private static final Map<Integer, String> FORMAT_BY_SLOTS = Map.of(1, "bo1", 3, "bo3", 5, "bo5");
    private static final Map<String, Integer> WINS_NEEDED = Map.of("bo1", 1, "bo3", 2, "bo5", 3);

    /**
     * The competitive map pool across the CS2 era (Active Duty maps since September 2023). Series on other maps,
     * aim, fun and showmatch maps, are out of scope. Keys are lower case without spaces, so "Dust 2", "Dust II"
     * and "dust2" all become Dust2.
     */
    static final Map<String, String> MAP_POOL = Map.ofEntries(
            Map.entry("ancient", "Ancient"), Map.entry("anubis", "Anubis"), Map.entry("cache", "Cache"),
            Map.entry("dust2", "Dust2"), Map.entry("dustii", "Dust2"), Map.entry("inferno", "Inferno"),
            Map.entry("mirage", "Mirage"), Map.entry("nuke", "Nuke"), Map.entry("overpass", "Overpass"),
            Map.entry("train", "Train"), Map.entry("vertigo", "Vertigo"));

    /** The pool name for a map, or null if it isn't a competitive map. */
    public static String canonicalMap(String name) {
        return MAP_POOL.get(name.toLowerCase(Locale.ROOT).replace(" ", ""));
    }

    private final Timezones zones;
    private final BiFunction<String, MatchTime, Optional<Team>> teams;

    /** {@code teams} resolves a team code at a match's time. */
    public SeriesBuilder(Timezones zones, BiFunction<String, MatchTime, Optional<Team>> teams) {
        this.zones = zones;
        this.teams = teams;
    }

    public Outcome build(RawMatch m, String event) {
        boolean anyPlayed = m.maps().stream().anyMatch(s -> s.status() == Status.PLAYED);
        if (!m.finished() && !anyPlayed) {
            return new Rejected("not finished");
        }
        if (m.opponents().size() != 2) {
            return new Rejected("not two opponents");
        }
        for (Opponent o : m.opponents()) {
            if (!o.template().equals("TeamOpponent")) {
                return new Rejected("not a team match (" + o.template() + ")");
            }
        }
        Optional<MatchTime> time = MatchTime.parse(m.dateText(), zones);
        if (time.isEmpty()) {
            return new Rejected("no usable date");
        }
        Opponent a = m.opponents().get(0);
        Opponent b = m.opponents().get(1);
        if (!TeamResolver.usableCode(a.code()) || !TeamResolver.usableCode(b.code())) {
            return new Rejected("team missing or placeholder");
        }
        Optional<Team> teamA = teams.apply(a.code(), time.get());
        Optional<Team> teamB = teams.apply(b.code(), time.get());
        if (teamA.isEmpty() || teamB.isEmpty()) {
            return new Rejected("team code unresolved");
        }
        if (teamA.get().page().equals(teamB.get().page())) {
            return new Rejected("same team on both sides");
        }
        if (!anyPlayed) {
            return new Rejected(a.forfeit() != null || b.forfeit() != null ? "forfeit" : "no played maps");
        }
        String format = FORMAT_BY_SLOTS.get(m.maps().size());
        if (format == null) {
            return new Rejected("format unclear (" + m.maps().size() + " map slots)");
        }

        List<MapSlot> slots = m.maps();
        int played = 0;
        while (played < slots.size() && slots.get(played).status() == Status.PLAYED) {
            played++;
        }
        for (int i = played; i < slots.size(); i++) {
            if (slots.get(i).status() == Status.PLAYED) {
                return new Rejected("played map after an unplayed one");
            }
        }
        String pageA = teamA.get().page();
        String pageB = teamB.get().page();
        List<MapRecord> maps = new ArrayList<>();
        int winsA = 0;
        int winsB = 0;
        int need = WINS_NEEDED.get(format);
        for (int i = 0; i < slots.size(); i++) {
            MapSlot s = slots.get(i);
            boolean decider = s.number() == slots.size();
            String map = canonicalMap(s.name());
            if (i < played) {
                if (s.name().equalsIgnoreCase("Default")) {
                    return new Rejected("default or advantage map");
                }
                if (s.forfeited()) {
                    // The halves, if present, show who won on the server, not who was awarded the map.
                    return new Rejected("map forfeited or overturned (W/FF score)");
                }
                if (s.name().isEmpty() || s.name().equalsIgnoreCase("Unknown") || s.roundsA() == null
                        || s.roundsB() == null) {
                    return new Rejected("map without name or rounds");
                }
                if (map == null) {
                    return new Rejected("map outside the competitive pool");
                }
                if (s.roundsA().equals(s.roundsB())) {
                    return new Rejected("map without a winner");
                }
                if (winsA == need || winsB == need) {
                    return new Rejected("map played after the series was decided");
                }
                boolean aWon = s.roundsA() > s.roundsB();
                winsA += aWon ? 1 : 0;
                winsB += aWon ? 0 : 1;
                maps.add(new MapRecord(i + 1, map, true, decider, aWon ? pageA : pageB, s.roundsA(), s.roundsB()));
            } else if (map != null) {
                maps.add(new MapRecord(i + 1, map, false, decider, null, null, null));  // unplayed, e.g. a 2-0's decider
            }
        }
        if (winsA != need && winsB != need) {
            return new Rejected("series not decided");
        }
        String winner = winsA == need ? pageA : pageB;
        return new Accepted(new SeriesRecord(m.matchId(), event, time.get().date(), time.get().startsAt(), format,
                pageA, pageB, winsA, winsB, winner, List.copyOf(maps)));
    }
}
