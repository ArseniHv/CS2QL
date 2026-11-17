package io.github.arsenihv.cs2ql.core.check;

import io.github.arsenihv.cs2ql.core.check.Values.TeamRef;
import java.util.List;

/**
 * What the compiler may know about a dataset version: its capabilities and its names. The compiler never sees the
 * database; the CLI and API build a catalog from it.
 */
public interface Catalog {

    /** The dataset version, e.g. {@code lp_9ca9818f5795}. */
    String version();

    /**
     * Whether the dataset declares a capability from docs/language.md ("Capabilities"): {@code results},
     * {@code map_order}, {@code rounds}, {@code picks}, {@code bans}, {@code veto_order}, {@code unplayed_maps},
     * {@code elo}, {@code events}, {@code tier} or {@code lan}.
     */
    boolean has(String capability);

    /** What team strength is: "elo", "rank", or null when the dataset has no ratings. */
    String strength();

    /** Looks a team up by name or alias, case-insensitively. */
    TeamLookup team(String text);

    /** The canonical name of a map in this dataset ("Dust II" gives "Dust2"), or null. */
    String map(String text);

    /** Every map name in the dataset, sorted. */
    List<String> maps();

    /** The canonical tier label ("s" gives "S"), or null. */
    String tier(String text);

    /** Every tier label, sorted. */
    List<String> tiers();

    /** The result of a team lookup. */
    sealed interface TeamLookup {

        record Found(TeamRef team) implements TeamLookup {
        }

        /** The text is an alias of several teams. */
        record Ambiguous(List<TeamRef> candidates) implements TeamLookup {
        }

        /** No team has this name; {@code suggestions} are close canonical names. */
        record Unknown(List<String> suggestions) implements TeamLookup {
        }
    }
}
