package io.github.arsenihv.cs2ql.ingest.liquipedia;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class MatchTimeTest {

    /** Shaped like Commons Module:Timezone/Data, including a comment and an abbr alias. */
    static final Timezones ZONES = Timezones.parse("""
            return {
            \tATST = {
            \t\tabbr = 'AST',
            \t\tname = 'Atlantic Standard Time',
            \t\toffset = {-4, 0},
            \t},
            \tBRT = {
            \t\t--Brazil
            \t\tname = 'Brasilia Time',
            \t\toffset = {-3, 0},
            \t},
            \tCET = {
            \t\tname = 'Central European Time',
            \t\toffset = {1, 0},
            \t},
            \tCST = {
            \t\tname = 'China Standard Time',
            \t\toffset = {8, 0},
            \t},
            \tNST = {
            \t\tname = 'Newfoundland Standard Time',
            \t\toffset = {-3, 30},
            \t},
            }
            """);

    @Test
    void readsOffsetsAliasesAndNegativeHalfHours() {
        assertEquals(ZoneOffset.ofHours(8), ZONES.offset("CST").orElseThrow());
        assertEquals(ZoneOffset.ofHours(-4), ZONES.offset("AST").orElseThrow());
        assertEquals(ZoneOffset.ofHoursMinutes(-3, -30), ZONES.offset("NST").orElseThrow());
    }

    @Test
    void convertsToUtcAndKeepsTheWrittenDate() {
        MatchTime t = MatchTime.parse("March 1, 2025 - 22:30 {{Abbr/BRT}}", ZONES).orElseThrow();
        assertEquals(LocalDate.of(2025, 3, 1), t.writtenDate());
        assertEquals(LocalDate.of(2025, 3, 2), t.date());  // 22:30 in Brasilia is 01:30 UTC the next day
        assertEquals(Instant.parse("2025-03-02T01:30:00Z"), t.startsAt());
    }

    @Test
    void acceptsShortMonthsAndIsoDates() {
        assertEquals(LocalDate.of(2026, 10, 12), MatchTime.parse("Oct 12, 2026", ZONES).orElseThrow().date());
        assertEquals(LocalDate.of(2025, 9, 3), MatchTime.parse("Sept 3, 2025", ZONES).orElseThrow().date());
        assertEquals(LocalDate.of(2025, 1, 29), MatchTime.parse("2025-01-29", ZONES).orElseThrow().date());
    }

    @Test
    void unknownZoneOrNoTimeGivesADateWithoutAnInstant() {
        assertNull(MatchTime.parse("March 1, 2025 - 18:00 {{Abbr/XYZ}}", ZONES).orElseThrow().startsAt());
        assertNull(MatchTime.parse("March 1, 2025", ZONES).orElseThrow().startsAt());
    }

    @Test
    void rejectsMissingOrImpossibleDates() {
        assertTrue(MatchTime.parse("TBD", ZONES).isEmpty());
        assertTrue(MatchTime.parse("May 32, 2025", ZONES).isEmpty());
        assertTrue(MatchTime.parse(null, ZONES).isEmpty());
    }
}
