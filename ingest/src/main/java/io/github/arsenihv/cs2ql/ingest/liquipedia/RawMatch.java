package io.github.arsenihv.cs2ql.ingest.liquipedia;

import java.util.List;

/**
 * One {{Match}} as written on a page, before validation.
 *
 * @param page      the page it was found on
 * @param matchId   bracket id plus match key ("VcDzFNNP7x_R01-M001"), the same scheme as Liquipedia's match pages
 * @param dateText  the raw date field
 * @param finished  the match-level finished flag
 * @param opponents opponent1 and opponent2, in order (may be fewer if the page is malformed)
 * @param maps      every map slot in order, played or not
 */
public record RawMatch(String page, String matchId, String dateText, boolean finished,
                       List<Opponent> opponents, List<MapSlot> maps) {

    /** An opponent: its template ("TeamOpponent", "SoloOpponent", ...), team code and forfeit marker. */
    public record Opponent(String template, String code, String forfeit) {
    }

    /**
     * One map slot. Rounds are null when not given. {@code forfeited} is true when a score is W, FF, L or DQ: the
     * map was forfeited or overturned, so its round halves (if any) don't say who was awarded it.
     */
    public record MapSlot(int number, String name, Status status, Integer roundsA, Integer roundsB, boolean forfeited) {

        public MapSlot(int number, String name, Status status, Integer roundsA, Integer roundsB) {
            this(number, name, status, roundsA, roundsB, false);
        }
    }

    public enum Status { PLAYED, SKIPPED, OTHER }
}
