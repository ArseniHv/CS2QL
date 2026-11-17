package io.github.arsenihv.cs2ql.core;

import java.util.List;

/** A series format. Scores are written winner first. */
public enum Format {
    BO1(1, 1, List.of(new int[] {1, 0})),
    BO3(3, 2, List.of(new int[] {2, 0}, new int[] {2, 1})),
    BO5(5, 3, List.of(new int[] {3, 0}, new int[] {3, 1}, new int[] {3, 2}));

    private final int maxMaps;
    private final int winsNeeded;
    private final List<int[]> scores;

    Format(int maxMaps, int winsNeeded, List<int[]> scores) {
        this.maxMaps = maxMaps;
        this.winsNeeded = winsNeeded;
        this.scores = scores;
    }

    /** Maps a series of this format can have. */
    public int maxMaps() {
        return maxMaps;
    }

    /** Maps every series of this format plays: BO1 1, BO3 2, BO5 3. */
    public int minMaps() {
        return winsNeeded;
    }

    /** Whether a final score, winner's maps first, is possible in this format. */
    public boolean allows(int won, int lost) {
        return scores.stream().anyMatch(s -> s[0] == won && s[1] == lost);
    }

    /** The highest map number that can't be the decider: BO3 2, BO5 4, BO1 0 (its only map is the decider). */
    public int lastPickedMap() {
        return maxMaps - 1;
    }

    /** As written in queries and stored in the database: "bo3". */
    public String word() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }

    public static Format fromWord(String word) {
        for (Format f : values()) {
            if (f.word().equalsIgnoreCase(word)) {
                return f;
            }
        }
        return null;
    }
}
