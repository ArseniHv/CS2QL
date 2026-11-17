package io.github.arsenihv.cs2ql.ingest.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * A validated series, ready to load. Teams are identified by their source identity (a Liquipedia page title).
 *
 * @param sourceId  stable id in the source, e.g. bracket id plus match key
 * @param event     the event's title
 * @param playedOn  UTC date when the start time is known, otherwise the date as written
 * @param startsAt  UTC start, or null when unknown
 * @param format    "bo1", "bo3" or "bo5"
 * @param maps      played maps in play order, then unplayed ones
 */
public record SeriesRecord(String sourceId, String event, LocalDate playedOn, Instant startsAt, String format,
                           String teamA, String teamB, int mapsA, int mapsB, String winner, List<MapRecord> maps) {

    /** One map. {@code winner} is null when the map wasn't played. */
    public record MapRecord(int number, String name, boolean played, boolean decider, String winner,
                            Integer roundsA, Integer roundsB) {
    }
}
