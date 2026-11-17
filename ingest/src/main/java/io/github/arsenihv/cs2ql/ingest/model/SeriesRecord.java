package io.github.arsenihv.cs2ql.ingest.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * A validated series, ready to load. Teams are identified by their source identity (a Liquipedia page title, or a
 * team name in the prototype).
 *
 * @param sourceId  stable id in the source, e.g. bracket id plus match key
 * @param event     the event's title, or null when the source has no events
 * @param playedOn  UTC date when the start time is known, otherwise the date as written
 * @param startsAt  UTC start, or null when unknown
 * @param format    "bo1", "bo3" or "bo5"
 * @param maps      played maps in play order, then unplayed ones
 * @param veto      veto steps when the source has them, otherwise empty
 */
public record SeriesRecord(String sourceId, String event, LocalDate playedOn, Instant startsAt, String format,
                           String teamA, String teamB, int mapsA, int mapsB, String winner, List<MapRecord> maps,
                           List<VetoStep> veto) {

    /** A series from a source without veto data. */
    public SeriesRecord(String sourceId, String event, LocalDate playedOn, Instant startsAt, String format,
                        String teamA, String teamB, int mapsA, int mapsB, String winner, List<MapRecord> maps) {
        this(sourceId, event, playedOn, startsAt, format, teamA, teamB, mapsA, mapsB, winner, maps, List.of());
    }

    /**
     * One map. {@code winner} is null when the map wasn't played. {@code picker} is null for the decider, or when
     * the source doesn't say who picked.
     */
    public record MapRecord(int number, String name, boolean played, boolean decider, String winner,
                            Integer roundsA, Integer roundsB, String picker) {

        /** A map from a source without pick data. */
        public MapRecord(int number, String name, boolean played, boolean decider, String winner,
                         Integer roundsA, Integer roundsB) {
            this(number, name, played, decider, winner, roundsA, roundsB, null);
        }
    }

    /** One veto step. {@code team} is null for the decider. {@code action} is "pick", "ban" or "decider". */
    public record VetoStep(int step, String team, String action, String map) {
    }
}
