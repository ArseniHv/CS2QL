package io.github.arsenihv.cs2ql.ingest.load;

import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Everything one dataset version holds, in a fixed order, with a content hash. The same input always gives the
 * same ids, the same hash and so the same schema name.
 *
 * @param source       short source name, e.g. "liquipedia"
 * @param events       event title to its details, sorted by title
 * @param teams        team identity (page title) to its aliases, sorted
 * @param series       validated series
 * @param strength     team ratings before series, established ones only (missing means excluded at query time)
 * @param rejected     rejection reason to count
 * @param capabilities what the language may ask of this dataset (see docs/language.md)
 * @param sources      attribution for each source
 */
public record Dataset(String source, SortedMap<String, EventInfo> events, SortedMap<String, List<Alias>> teams,
                      List<SeriesRecord> series, List<Strength> strength, SortedMap<String, Integer> rejected,
                      Map<String, Object> capabilities, List<Map<String, String>> sources) {

    /** Event details. {@code tier} is a label such as "S"; {@code lan} may be null when unknown. */
    public record EventInfo(String tier, Boolean lan) {
    }

    /** A team's rating before a series, rounded to 3 decimals so stored and hashed values agree. */
    public record Strength(String sourceId, String team, BigDecimal ratingBefore) {

        public static Strength of(String sourceId, String team, double rating) {
            return new Strength(sourceId, team, BigDecimal.valueOf(rating).setScale(3, RoundingMode.HALF_EVEN));
        }
    }

    /** A name or code a team went by, and when. */
    public record Alias(String alias, LocalDate from, LocalDate to) {
    }

    /** Series in their canonical order: date, start time (unknown last), event, source id. */
    public List<SeriesRecord> orderedSeries() {
        return canonicalOrder(series);
    }

    /** Canonical order for any list of series. */
    public static List<SeriesRecord> canonicalOrder(List<SeriesRecord> series) {
        List<SeriesRecord> out = new ArrayList<>(series);
        out.sort(Comparator.comparing(SeriesRecord::playedOn)
                .thenComparing(SeriesRecord::startsAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(SeriesRecord::event, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(SeriesRecord::sourceId));
        return out;
    }

    /** SHA-256 over a canonical text form of every row, in canonical order. */
    public String hash() {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            update(md, "source|" + source);
            events.forEach((title, e) -> update(md, "event|" + title + "|" + e.tier() + "|" + e.lan()));
            teams.forEach((page, aliases) -> {
                update(md, "team|" + page);
                aliases.forEach(a -> update(md, "alias|" + page + "|" + a.alias() + "|" + a.from() + "|" + a.to()));
            });
            for (SeriesRecord s : orderedSeries()) {
                update(md, "series|" + s.sourceId() + "|" + s.event() + "|" + s.playedOn() + "|" + s.startsAt() + "|"
                        + s.format() + "|" + s.teamA() + "|" + s.teamB() + "|" + s.mapsA() + "|" + s.mapsB() + "|"
                        + s.winner());
                for (SeriesRecord.MapRecord m : s.maps()) {
                    update(md, "map|" + m.number() + "|" + m.name() + "|" + m.played() + "|" + m.decider() + "|"
                            + m.winner() + "|" + m.roundsA() + "|" + m.roundsB()
                            + (m.picker() == null ? "" : "|picker=" + m.picker()));
                }
                for (SeriesRecord.VetoStep v : s.veto()) {
                    update(md, "veto|" + v.step() + "|" + v.team() + "|" + v.action() + "|" + v.map());
                }
            }
            strength.stream()
                    .sorted(Comparator.comparing(Strength::sourceId).thenComparing(Strength::team))
                    .forEach(x -> update(md, "strength|" + x.sourceId() + "|" + x.team() + "|"
                            + x.ratingBefore().toPlainString()));
            new TreeMap<>(rejected).forEach((reason, n) -> update(md, "rejected|" + reason + "|" + n));
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Schema name for this version: the source prefix plus the first 12 hex digits of the hash. */
    public String schemaName() {
        String prefix = source.equals("liquipedia") ? "lp" : source.replaceAll("[^a-z0-9]", "");  // e.g. "prototype"
        return prefix + "_" + hash().substring(0, 12);
    }

    private static void update(MessageDigest md, String line) {
        md.update(line.getBytes(StandardCharsets.UTF_8));
        md.update((byte) '\n');
    }
}
