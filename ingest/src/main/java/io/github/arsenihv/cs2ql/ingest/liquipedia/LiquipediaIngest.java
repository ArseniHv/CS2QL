package io.github.arsenihv.cs2ql.ingest.liquipedia;

import io.github.arsenihv.cs2ql.ingest.liquipedia.EventCatalog.Event;
import io.github.arsenihv.cs2ql.ingest.liquipedia.RawMatch.Opponent;
import io.github.arsenihv.cs2ql.ingest.liquipedia.RawMatch.Status;
import io.github.arsenihv.cs2ql.ingest.liquipedia.SeriesBuilder.Accepted;
import io.github.arsenihv.cs2ql.ingest.liquipedia.SeriesBuilder.Outcome;
import io.github.arsenihv.cs2ql.ingest.liquipedia.SeriesBuilder.Rejected;
import io.github.arsenihv.cs2ql.ingest.load.Dataset;
import io.github.arsenihv.cs2ql.ingest.load.Dataset.Alias;
import io.github.arsenihv.cs2ql.ingest.load.Dataset.EventInfo;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord;
import io.github.arsenihv.cs2ql.ingest.strength.Elo;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/** Builds a dataset version from Liquipedia: events, match pages, team codes, validation, aliases. */
public final class LiquipediaIngest {

    /** Counter-Strike 2's release. Earlier pro matches were played on CS:GO, so they're out of scope. */
    public static final LocalDate CS2_RELEASE = LocalDate.of(2023, 9, 27);

    /** The dataset plus numbers worth reporting, and up to three example match ids per rejection reason. */
    public record Report(Dataset dataset, int pages, int rawMatches, int codesResolvedPerDate,
                         Map<String, List<String>> examples) {
    }

    private LiquipediaIngest() {
    }

    /** Builds from the request cache, or the network for what isn't cached: the original Milestone 2 path. */
    public static Report build(LiquipediaClient client, Path teamCacheFile) {
        EventCatalog catalog = EventCatalog.load(client);
        String zonesText = PageFetcher.one(client, LiquipediaClient.COMMONS_API, Timezones.MODULE_TITLE);
        Map<String, String> texts = new LinkedHashMap<>();
        PageFetcher.fetch(client, catalog.matchPages(), texts::put);
        return build(catalog, zonesText, texts, new TeamResolver(client, teamCacheFile),
                pages -> UnaryOperator.identity());
    }

    /**
     * Builds from given inputs, as the monthly refresh does from a snapshot. {@code pageTexts} holds the wikitext of
     * the catalog's match pages, in the order to parse them. Once every team code is resolved, {@code teamTitles} gets
     * the team page titles the expansions point to and returns the map from such a title to its current one, so a
     * renamed team page stays one team.
     */
    public static Report build(EventCatalog catalog, String timezonesText, Map<String, String> pageTexts,
                               TeamResolver resolver, Function<SortedSet<String>, UnaryOperator<String>> teamTitles) {
        Timezones zones = Timezones.parse(timezonesText);
        List<String> pages = catalog.matchPages();
        List<RawMatch> raw = new ArrayList<>();
        // In the map's order: the first of two matches with one id wins, so the order is part of the result.
        pageTexts.forEach((page, text) -> raw.addAll(MatchParser.parse(page, text)));

        for (RawMatch m : raw) {
            boolean result = m.finished() || m.maps().stream().anyMatch(s -> s.status() == Status.PLAYED);
            if (!result) {
                continue;
            }
            Optional<MatchTime> time = MatchTime.parse(m.dateText(), zones);
            if (time.isEmpty()) {
                continue;
            }
            for (Opponent o : m.opponents()) {
                if (o.template().equals("TeamOpponent") && TeamResolver.usableCode(o.code())) {
                    resolver.use(o.code(), time.get().writtenDate());
                }
            }
        }
        resolver.resolveAll();
        UnaryOperator<String> teamTitle = teamTitles.apply(resolver.pages());

        BiFunction<String, LocalDate, Optional<TeamResolver.Team>> team = (code, date) -> resolver.resolve(code, date)
                .map(t -> new TeamResolver.Team(teamTitle.apply(t.page()), t.name()));
        SeriesBuilder builder = new SeriesBuilder(zones, (code, t) -> team.apply(code, t.writtenDate()));
        SortedMap<String, Integer> rejected = new TreeMap<>();
        Map<String, SeriesRecord> byId = new LinkedHashMap<>();
        Set<String> contentKeys = new HashSet<>();
        Map<String, Map<String, LocalDate[]>> aliases = new TreeMap<>();
        Map<String, List<String>> examples = new TreeMap<>();
        for (RawMatch m : raw) {
            Event event = catalog.eventOf(m.page());
            Outcome outcome = builder.build(m, event.title());
            if (outcome instanceof Rejected r) {
                reject(rejected, examples, r.reason(), m);
                continue;
            }
            SeriesRecord s = ((Accepted) outcome).series();
            if (s.playedOn().isBefore(CS2_RELEASE)) {
                reject(rejected, examples, "before CS2's release (2023-09-27)", m);
                continue;
            }
            if (byId.containsKey(s.sourceId())) {
                reject(rejected, examples, "duplicate match id", m);
                continue;
            }
            if (!contentKeys.add(contentKey(s))) {
                reject(rejected, examples, "duplicate content (same date, teams and maps)", m);
                continue;
            }
            byId.put(s.sourceId(), s);
            LocalDate written = MatchTime.parse(m.dateText(), zones).orElseThrow().writtenDate();
            for (int side = 0; side < 2; side++) {
                Opponent o = m.opponents().get(side);
                String page = side == 0 ? s.teamA() : s.teamB();
                String name = team.apply(o.code(), written).map(TeamResolver.Team::name).orElse(page);
                addAlias(aliases, page, o.code(), s.playedOn());
                addAlias(aliases, page, name, s.playedOn());
                addAlias(aliases, page, page, s.playedOn());
            }
        }

        SortedMap<String, EventInfo> events = new TreeMap<>();
        for (SeriesRecord s : byId.values()) {
            Event e = catalog.events().get(s.event());
            events.putIfAbsent(e.title(), new EventInfo(e.tier() == null ? null : e.tier().replace("-Tier", ""), e.lan()));
        }
        SortedMap<String, List<Alias>> teams = new TreeMap<>();
        aliases.forEach((page, names) -> {
            List<Alias> list = new ArrayList<>();
            names.forEach((alias, range) -> list.add(new Alias(alias, range[0], range[1])));
            teams.put(page, list);
        });

        List<SeriesRecord> series = List.copyOf(byId.values());
        LocalDate from = series.stream().map(SeriesRecord::playedOn).min(LocalDate::compareTo).orElse(null);
        LocalDate to = series.stream().map(SeriesRecord::playedOn).max(LocalDate::compareTo).orElse(null);
        Map<String, Object> capabilities = new LinkedHashMap<>();
        capabilities.put("results", true);
        capabilities.put("map_order", true);
        capabilities.put("rounds", true);
        capabilities.put("picks", false);
        capabilities.put("bans", false);
        capabilities.put("veto_order", false);
        capabilities.put("unplayed_maps", true);
        capabilities.put("strength", "elo");
        capabilities.put("elo", true);
        Elo.Params elo = Elo.Params.DEFAULT;
        Map<String, Object> eloSettings = new LinkedHashMap<>();
        eloSettings.put("k", elo.k());
        eloSettings.put("new_team_factor", elo.newTeamFactor());
        eloSettings.put("new_team_maps", elo.newTeamMaps());
        eloSettings.put("tier_spread", elo.tierSpread());
        eloSettings.put("provisional_maps", elo.provisionalMaps());
        capabilities.put("elo_settings", eloSettings);
        capabilities.put("events", true);
        capabilities.put("tier", true);
        capabilities.put("lan", true);
        Map<String, String> coverage = new LinkedHashMap<>();
        coverage.put("from", String.valueOf(from));
        coverage.put("to", String.valueOf(to));
        capabilities.put("coverage", coverage);
        List<Map<String, String>> sources = List.of(Map.of(
                "name", "Liquipedia Counter-Strike wiki",
                "url", "https://liquipedia.net/counterstrike/",
                "licence", "CC BY-SA 3.0",
                "attribution", "Liquipedia contributors"));
        Map<String, String> tierOfEvent = new TreeMap<>();
        events.forEach((title, e) -> tierOfEvent.put(title, e.tier()));
        List<Dataset.Strength> strength = new ArrayList<>();
        for (Elo.Rating r : Elo.compute(Dataset.canonicalOrder(series), tierOfEvent, elo).ratings()) {
            if (r.mapsBefore() >= elo.provisionalMaps()) {  // provisional ratings count as missing
                strength.add(Dataset.Strength.of(r.sourceId(), r.team(), r.before()));
            }
        }
        Dataset dataset = new Dataset("liquipedia", events, teams, series, strength, rejected, capabilities,
                sources);
        return new Report(dataset, pages.size(), raw.size(), resolver.codesResolvedPerDate(), examples);
    }

    private static void reject(Map<String, Integer> counts, Map<String, List<String>> examples, String reason,
                               RawMatch m) {
        counts.merge(reason, 1, Integer::sum);
        List<String> list = examples.computeIfAbsent(reason, k -> new ArrayList<>());
        if (list.size() < 3) {
            list.add(m.page() + " :: " + m.matchId());
        }
    }

    private static String contentKey(SeriesRecord s) {
        List<String> sides = new ArrayList<>(List.of(s.teamA(), s.teamB()));
        sides.sort(String::compareTo);
        List<String> maps = new ArrayList<>();
        for (SeriesRecord.MapRecord m : s.maps()) {
            if (m.played()) {
                int lo = Math.min(m.roundsA(), m.roundsB());
                int hi = Math.max(m.roundsA(), m.roundsB());
                maps.add(m.name() + ":" + hi + "-" + lo);
            }
        }
        maps.sort(String::compareTo);
        return s.playedOn() + "|" + sides + "|" + maps;
    }

    private static void addAlias(Map<String, Map<String, LocalDate[]>> aliases, String page, String alias, LocalDate d) {
        aliases.computeIfAbsent(page, k -> new TreeMap<>()).merge(alias, new LocalDate[] {d, d}, (x, y) -> new LocalDate[] {
                x[0].isBefore(y[0]) ? x[0] : y[0], x[1].isAfter(y[1]) ? x[1] : y[1]});
    }
}
