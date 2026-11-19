package io.github.arsenihv.cs2ql.core;

import io.github.arsenihv.cs2ql.core.check.SimpleCatalog;
import io.github.arsenihv.cs2ql.core.check.SimpleCatalog.Team;
import java.util.List;

/** Small catalogs shaped like the real datasets, for compiler tests without a database. */
public final class TestCatalogs {

    public static final List<String> MAPS = List.of("Ancient", "Anubis", "Dust2", "Inferno", "Mirage", "Nuke",
            "Overpass", "Train");

    public static final List<Team> TEAMS = List.of(
            new Team(1, "Vitality", List.of("vit", "Team Vitality")),
            new Team(2, "Spirit", List.of("Team Spirit")),
            new Team(3, "Natus Vincere", List.of("NaVi", "navi")),
            new Team(4, "G2", List.of("G2 Esports")),
            new Team(5, "FaZe", List.of("FaZe Clan")),
            new Team(6, "MOUZ", List.of("mousesports")),
            new Team(7, "Team Liquid", List.of("Liquid")),
            new Team(8, "Liquid Academy", List.of("Liquid")),
            new Team(9, "500", List.of()));

    private TestCatalogs() {
    }

    /** Like Liquipedia: rounds, unplayed maps, events, tiers, LAN and Elo, but no picks, bans or veto order. */
    public static SimpleCatalog liquipedia() {
        return new SimpleCatalog("lp_test", List.of("map_order", "rounds", "unplayed_maps", "elo", "events", "tier", "lan"),
                "elo", TEAMS, MAPS, List.of("S", "A", "B", "C"));
    }

    /** Every capability, with Elo: for golden SQL of features no single real dataset has all of. */
    public static SimpleCatalog full() {
        return new SimpleCatalog("full_test", List.of("map_order", "rounds", "picks", "bans", "veto_order",
                "unplayed_maps", "elo", "events", "tier", "lan"), "elo", TEAMS, MAPS, List.of("S", "A", "B", "C"));
    }

    /** Like the prototype CSV: picks and rank strength, nothing else. */
    public static SimpleCatalog prototype() {
        return new SimpleCatalog("prototype_test", List.of("map_order", "picks"), "rank", TEAMS, MAPS, List.of());
    }
}
