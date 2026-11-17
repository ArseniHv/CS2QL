package io.github.arsenihv.cs2ql.core.check;

import java.util.Locale;

/**
 * Fields from docs/language.md ("Fields"). Series fields describe a whole series. Map fields describe one played
 * map: {@code map[n].name} at series grain, plain {@code name} at maps grain. {@code capability} is what the
 * dataset must declare for the field to exist, or null when every dataset has it.
 */
public enum Field {
    DATE("date", Level.SERIES, Type.DATE, null),
    YEAR("year", Level.SERIES, Type.INT, null),
    FORMAT("format", Level.SERIES, Type.FORMAT, null),
    SCORE("score", Level.SERIES, Type.SCORE, null),
    MAPS_PLAYED("maps_played", Level.SERIES, Type.INT, null),
    WINNER("winner", Level.SERIES, Type.TEAM, null),
    LOSER("loser", Level.SERIES, Type.TEAM, null),
    TEAMS("teams", Level.SERIES, Type.setOf(Type.Kind.TEAM), null),
    EVENT("event", Level.SERIES, Type.TEXT, "events"),
    TIER("tier", Level.SERIES, Type.TIER, "tier"),
    LAN("lan", Level.SERIES, Type.BOOL, "lan"),
    DECIDER_MAP("decider_map", Level.SERIES, Type.MAP, "unplayed_maps"),
    MAP_NAME("name", Level.MAP, Type.MAP, null),
    MAP_NUMBER("number", Level.MAP, Type.INT, null),
    MAP_WINNER("winner", Level.MAP, Type.TEAM, null),
    MAP_LOSER("loser", Level.MAP, Type.TEAM, null),
    PICKER("picker", Level.MAP, Type.TEAM, "picks"),
    DECIDER("decider", Level.MAP, Type.BOOL, null),
    MARGIN("margin", Level.MAP, Type.INT, "rounds"),
    OVERTIME("overtime", Level.MAP, Type.BOOL, "rounds");

    public enum Level { SERIES, MAP }

    private final String word;
    private final Level level;
    private final Type type;
    private final String capability;

    Field(String word, Level level, Type type, String capability) {
        this.word = word;
        this.level = level;
        this.type = type;
        this.capability = capability;
    }

    public String word() {
        return word;
    }

    public Level level() {
        return level;
    }

    public Type type() {
        return type;
    }

    public String capability() {
        return capability;
    }

    /**
     * Series fields that maps grain has without the {@code series.} prefix, because a map and its series share
     * them. The others ({@code score}, {@code maps_played}, {@code decider_map}, and {@code winner}/{@code loser},
     * which mean the map's) need {@code series.} there.
     */
    public boolean sharedWithMaps() {
        return switch (this) {
            case DATE, YEAR, FORMAT, EVENT, TIER, LAN, TEAMS -> true;
            default -> false;
        };
    }

    public static Field series(String word) {
        return find(word, Level.SERIES);
    }

    public static Field map(String word) {
        return find(word, Level.MAP);
    }

    private static Field find(String word, Level level) {
        String w = word.toLowerCase(Locale.ROOT);
        for (Field f : values()) {
            if (f.level == level && f.word.equals(w)) {
                return f;
            }
        }
        return null;
    }
}
