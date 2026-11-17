package io.github.arsenihv.cs2ql.ingest.liquipedia;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A match's date and, when known, its start instant.
 *
 * @param writtenDate the date as written on the page. Team templates resolve by this date, as on the wiki
 * @param date        the UTC date when the start time and zone are known, otherwise the written date
 * @param startsAt    the UTC start, or null when the time or zone is missing or unknown
 * @param zone        the abbreviation as written, or null
 */
public record MatchTime(LocalDate writtenDate, LocalDate date, Instant startsAt, String zone) {

    private static final Pattern WORDY = Pattern.compile(
            "^([A-Z][a-z]+)\\.? (\\d{1,2}),? (\\d{4})(?:\\s*-\\s*(\\d{1,2}):(\\d{2}))?");
    private static final Pattern ISO = Pattern.compile("^(\\d{4})-(\\d{2})-(\\d{2})(?:[ T](\\d{1,2}):(\\d{2}))?");
    private static final Pattern ZONE = Pattern.compile("\\{\\{Abbr/([A-Za-z0-9+\\-]+)}}");
    private static final Map<String, Integer> MONTHS = Map.ofEntries(
            Map.entry("jan", 1), Map.entry("feb", 2), Map.entry("mar", 3), Map.entry("apr", 4),
            Map.entry("may", 5), Map.entry("jun", 6), Map.entry("jul", 7), Map.entry("aug", 8),
            Map.entry("sep", 9), Map.entry("oct", 10), Map.entry("nov", 11), Map.entry("dec", 12));

    /**
     * Parses Liquipedia's date field: "January 29, 2025 - 18:55 {{Abbr/CET}}", "Oct 12, 2026", "Sept 3, 2025" or
     * "2025-01-29". Returns empty when there's no usable date.
     */
    public static Optional<MatchTime> parse(String raw, Timezones zones) {
        if (raw == null) {
            return Optional.empty();
        }
        String text = raw.trim();
        Integer year = null;
        Integer month = null;
        Integer day = null;
        Integer hour = null;
        Integer minute = null;
        Matcher w = WORDY.matcher(text);
        Matcher iso = ISO.matcher(text);
        if (w.find()) {
            month = MONTHS.get(w.group(1).substring(0, Math.min(3, w.group(1).length())).toLowerCase(Locale.ROOT));
            day = Integer.parseInt(w.group(2));
            year = Integer.parseInt(w.group(3));
            if (w.group(4) != null) {
                hour = Integer.parseInt(w.group(4));
                minute = Integer.parseInt(w.group(5));
            }
        } else if (iso.find()) {
            year = Integer.parseInt(iso.group(1));
            month = Integer.parseInt(iso.group(2));
            day = Integer.parseInt(iso.group(3));
            if (iso.group(4) != null) {
                hour = Integer.parseInt(iso.group(4));
                minute = Integer.parseInt(iso.group(5));
            }
        }
        if (year == null || month == null) {
            return Optional.empty();
        }
        LocalDate date;
        try {
            date = LocalDate.of(year, month, day);
        } catch (DateTimeException e) {
            return Optional.empty();
        }
        Matcher z = ZONE.matcher(text);
        String zone = z.find() ? z.group(1) : null;
        if (hour == null || zone == null) {
            return Optional.of(new MatchTime(date, date, null, zone));
        }
        Optional<ZoneOffset> offset = zones.offset(zone);
        if (offset.isEmpty() || hour > 23 || minute > 59) {
            return Optional.of(new MatchTime(date, date, null, zone));
        }
        Instant start = LocalDateTime.of(date, LocalTime.of(hour, minute)).toInstant(offset.get());
        return Optional.of(new MatchTime(date, start.atOffset(ZoneOffset.UTC).toLocalDate(), start, zone));
    }
}
