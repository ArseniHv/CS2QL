package io.github.arsenihv.cs2ql.core;

import java.util.Locale;
import java.util.Map;

/**
 * Hints for things visitors try that the language doesn't have, such as players, rankings or event stages, so an
 * error says why and what to ask instead, not only what went wrong. Used by the parser (syntax errors) and the
 * analyzer (unknown words, fields and functions). Hints only: no error code changes because of this class.
 */
public final class OutOfScope {

    public static final String ARITHMETIC = "Arithmetic isn't in the language. To compare ratings, write "
            + "`elo(t) > elo(opponent(t))`; `control strength` already splits a result by Elo gap. "
            + "Scores are written without spaces: `2-1`.";
    public static final String TWO_MEASURES = "A query has one measure. Run a second query, or split this one "
            + "with `group by`.";
    public static final String ROLE_AS_VALUE = "`stronger` and `weaker` are pov roles, not values: write "
            + "`pov t = stronger`. To compare a team you name with its opponent, write `elo(opponent(t)) > elo(t)` "
            + "(the opponent is rated higher).";
    public static final String TEAM_IN_TEAMS = "`contains` matches part of an event name: `event contains \"Major\"`. "
            + "For a team playing in the series, write `\"Vitality\" in teams`.";
    public static final String POV_FIRST = "`pov` comes right after the first line, before `where`: "
            + "`maps pov t = \"Spirit\" where name = Mirage measure winner = t`.";
    static final String ORDERING = "Ordering and top-N lists aren't in the language. `group by` gives each group "
            + "its own row and interval, so compare the groups there.";

    private static final String PLAYERS = "Player statistics aren't in the data: it holds series and map results "
            + "only.";
    private static final String ROUNDS = "Round-level data (pistols, sides, economy, clutches) isn't in the data. "
            + "`rounds(t)` counts the rounds t won on a map.";
    private static final String STAGES = "Event stages aren't in the data: only `event`, `tier` and `lan`. "
            + "`event contains \"...\"` matches part of an event name.";
    private static final String RANKING = "There are no rankings: ratings stay hidden. Use `pov t = stronger`, "
            + "`elo(t) > elo(opponent(t))` or `control strength`.";
    private static final String FAVOURITE = "The favourite is the higher-rated team before the series: "
            + "`pov t = stronger` (or `weaker` for the underdog).";
    private static final String ODDS = "There are no odds or predictions: CS2QL only describes past series.";
    private static final String MEETING = "There's no last-meeting function. For a head-to-head, filter with "
            + "`teams = {\"A\", \"B\"}`; `prev(t).opponent = opponent(t)` finds back-to-back meetings.";
    private static final String RATE = "A rate is the measure of a condition: `measure winner = t` gives t's "
            + "win rate.";

    // Looked up by key only, never iterated, so Map.of's order can't reach the output.
    private static final Map<String, String> WORDS = Map.ofEntries(
            Map.entry("player", PLAYERS), Map.entry("players", PLAYERS), Map.entry("kills", PLAYERS),
            Map.entry("deaths", PLAYERS), Map.entry("adr", PLAYERS), Map.entry("kast", PLAYERS),
            Map.entry("kd", PLAYERS), Map.entry("headshots", PLAYERS), Map.entry("awp", PLAYERS),
            Map.entry("pistol", ROUNDS), Map.entry("pistols", ROUNDS), Map.entry("side", ROUNDS),
            Map.entry("sides", ROUNDS), Map.entry("economy", ROUNDS), Map.entry("eco", ROUNDS),
            Map.entry("clutch", ROUNDS), Map.entry("clutches", ROUNDS), Map.entry("round", ROUNDS),
            Map.entry("half", ROUNDS),
            Map.entry("stage", STAGES), Map.entry("stages", STAGES), Map.entry("playoff", STAGES),
            Map.entry("playoffs", STAGES), Map.entry("final", STAGES), Map.entry("finals", STAGES),
            Map.entry("semifinal", STAGES), Map.entry("semifinals", STAGES), Map.entry("bracket", STAGES),
            Map.entry("grand", STAGES), Map.entry("elimination", STAGES),
            Map.entry("rank", RANKING), Map.entry("ranking", RANKING), Map.entry("rankings", RANKING),
            Map.entry("rating", RANKING), Map.entry("ratings", RANKING), Map.entry("hltv", RANKING),
            Map.entry("favourite", FAVOURITE), Map.entry("favorite", FAVOURITE), Map.entry("underdog", FAVOURITE),
            Map.entry("order", ORDERING), Map.entry("sort", ORDERING), Map.entry("limit", ORDERING),
            Map.entry("top", ORDERING), Map.entry("best", ORDERING),
            Map.entry("odds", ODDS), Map.entry("bet", ODDS), Map.entry("betting", ODDS),
            Map.entry("prediction", ODDS), Map.entry("predict", ODDS),
            Map.entry("h2h", MEETING), Map.entry("meeting", MEETING), Map.entry("rematch", MEETING),
            Map.entry("head_to_head", MEETING),
            Map.entry("rate", RATE), Map.entry("winrate", RATE), Map.entry("win_rate", RATE), Map.entry("wins", RATE));

    private OutOfScope() {
    }

    /**
     * The hint for a word, or null. The whole word is tried first, then each part between underscores, so
     * {@code pistol_won} and {@code grand_final} find theirs.
     */
    public static String hint(String word) {
        String w = word.toLowerCase(Locale.ROOT);
        String whole = WORDS.get(w);
        if (whole != null) {
            return whole;
        }
        for (String part : w.split("_")) {
            String h = WORDS.get(part);
            if (h != null) {
                return h;
            }
        }
        return null;
    }
}
