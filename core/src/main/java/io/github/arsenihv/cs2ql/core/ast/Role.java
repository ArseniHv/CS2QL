package io.github.arsenihv.cs2ql.core.ast;

import io.github.arsenihv.cs2ql.core.Span;

/** The right-hand side of {@code pov t = ...}: which team {@code t} is in each row. */
public sealed interface Role {

    Span span();

    /** Each team in turn, two rows per series or map. */
    record Any(Span span) implements Role {
    }

    /** The series winner or loser; at maps grain, the map's. */
    record Result(boolean winner, Span span) implements Role {
    }

    /** The team with the higher or lower rating before the series. */
    record Strength(boolean stronger, Span span) implements Role {
    }

    /** At maps grain, the team that picked the map. */
    record Picker(Span span) implements Role {
    }

    /** {@code map[n].winner}, {@code map[n].loser} or {@code map[n].picker}. */
    record MapRole(int number, Span indexSpan, String field, Span span) implements Role {
    }

    /** A team by name: {@code pov t = Vitality}. */
    record Team(String name, boolean quoted, Span span) implements Role {
    }
}
