package io.github.arsenihv.cs2ql.ingest.refresh;

import io.github.arsenihv.cs2ql.ingest.liquipedia.EventCatalog;
import io.github.arsenihv.cs2ql.ingest.liquipedia.LiquipediaClient;
import io.github.arsenihv.cs2ql.ingest.liquipedia.LiquipediaIngest;
import io.github.arsenihv.cs2ql.ingest.liquipedia.TeamResolver;
import io.github.arsenihv.cs2ql.ingest.load.Dataset;
import java.io.PrintStream;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.UnaryOperator;

/**
 * The monthly refresh (PLAN.md, Milestone 7; docs/ingest.md, "Monthly refresh"). It never edits a loaded version:
 *
 * <ol>
 *   <li>A live listing of events and match pages with their latest revision ids, and the move log since the last
 *       refresh.
 *   <li>Only revisions not stored yet are fetched, by revision id; team codes are expanded only for new (code, date)
 *       pairs.
 *   <li>The whole version is built offline from the snapshot, with Elo over the full history and the same settings.
 * </ol>
 *
 * The caller compares the result with the default version and loads it without promoting it.
 */
public final class Refresh {

    /** Where the refresh keeps its files, all under the gitignored {@code data/}. */
    public record Paths(Path snapshots, Path revisions, Path teamCache) {

        public static Paths defaults() {
            return new Paths(Path.of("data", "liquipedia_snapshots"), Path.of("data", "liquipedia_revisions"),
                    Path.of("data", "liquipedia_team_expansions.json"));
        }
    }

    /**
     * The built dataset and the snapshot it came from, with the requests each step took. {@code pageTitles} maps old
     * page titles to current ones by the move log (match pages, events); {@code teamTitles} maps team titles by the
     * checked redirects.
     */
    public record Built(Dataset dataset, Snapshot snapshot, UnaryOperator<String> pageTitles,
                        UnaryOperator<String> teamTitles, int listingRequests,
                        int moveRequests, int revisionRequests, int newRevisions, int networkRequests) {
    }

    /** What a listing-only run found: enough to size the request budget before fetching anything. */
    public record Plan(Snapshot snapshot, int listingRequests, int moveRequests, int listedPages, int pages,
                       int newPages, int changedPages, int storedRevisions, int newMoves) {
    }

    /** CS2's release: the first refresh reads the move log from here. */
    static final String FIRST_MOVES = LiquipediaIngest.CS2_RELEASE + "T00:00:00Z";

    private Refresh() {
    }

    /** Lists live and works out what would be fetched, without fetching any page. */
    public static Plan plan(LiquipediaClient client, Paths paths, Clock clock) {
        Snapshot previous = Snapshot.latest(paths.snapshots());
        String now = Instant.now(clock).truncatedTo(ChronoUnit.SECONDS).toString();
        int before = client.networkRequests();
        Listing.Result listing = Listing.fetch(client);
        int afterListing = client.networkRequests();
        List<Moves.Move> moves = new ArrayList<>(previous == null ? List.of() : previous.moves());
        List<Moves.Move> fresh = Moves.fetch(client, previous == null ? FIRST_MOVES : previous.movesUntil(), now);
        moves.addAll(fresh);
        // The hidden match category also holds CS:GO-era pages (19,619 pages in November 2026, against about 4,700
        // owned by finished CS2 events). Only owned pages go into the snapshot, so only they are ever fetched.
        SortedMap<String, Snapshot.Page> owned = new TreeMap<>();
        for (String page : EventCatalog.of(listing.events(), listing.pages().keySet()).matchPages()) {
            owned.put(page, listing.pages().get(page));
        }
        Snapshot snapshot = new Snapshot(now, now, listing.events(), owned, listing.timezones(),
                List.copyOf(moves), null, null);

        RevisionStore store = new RevisionStore(paths.revisions());
        int newPages = 0;
        int changed = 0;
        int stored = 0;
        for (Map.Entry<String, Snapshot.Page> e : owned.entrySet()) {
            if (store.has("counterstrike", e.getValue().revId())) {
                stored++;
            } else if (previous == null || !previous.pages().containsKey(e.getKey())) {
                newPages++;
            } else {
                changed++;
            }
        }
        return new Plan(snapshot, afterListing - before, client.networkRequests() - afterListing,
                listing.pages().size(), owned.size(), newPages, changed, stored, fresh.size());
    }

    /** Fetches what the plan's snapshot lacks, then builds the version from it. */
    public static Built fetchAndBuild(LiquipediaClient client, Paths paths, Plan plan, PrintStream out) {
        Snapshot s = plan.snapshot();
        RevisionStore store = new RevisionStore(paths.revisions());
        List<Long> pages = store.missing("counterstrike", s.pages().values().stream().map(Snapshot.Page::revId).toList());
        out.printf("fetching %,d revisions in %,d requests of %d%n", pages.size(),
                (pages.size() + RevisionStore.BATCH - 1) / RevisionStore.BATCH, RevisionStore.BATCH);
        int before = client.networkRequests();
        int requests = store.fetch(client, LiquipediaClient.CS_API, "counterstrike", pages);
        List<Long> tz = store.missing("commons", List.of(s.timezones().revId()));
        requests += store.fetch(client, LiquipediaClient.COMMONS_API, "commons", tz);
        Built built = build(client, paths, s, true);
        int teamRequests = client.networkRequests() - before - requests;
        out.printf("revision requests %d, team-code and redirect requests %d; %d team titles renamed by redirects%n",
                requests, teamRequests, built.snapshot().teamRedirects().size());
        return new Built(built.dataset(), built.snapshot(), built.pageTitles(), built.teamTitles(),
                plan.listingRequests(),
                plan.moveRequests(), requests, pages.size() + tz.size(), client.networkRequests());
    }

    /**
     * Builds the version from a snapshot and the stored revisions, offline: a rebuild uses the team redirects the
     * snapshot recorded, and fails if a revision, a team expansion or the redirects are missing.
     */
    public static Built build(LiquipediaClient client, Paths paths, Snapshot s) {
        return build(client, paths, s, false);
    }

    /**
     * As {@link #build(LiquipediaClient, Paths, Snapshot)}; with {@code live}, team codes not expanded yet and the
     * team redirects of a new snapshot are fetched.
     */
    static Built build(LiquipediaClient client, Paths paths, Snapshot s, boolean live) {
        RevisionStore store = new RevisionStore(paths.revisions());
        EventCatalog catalog = EventCatalog.of(s.events(), s.pages().keySet());
        SortedMap<String, String> texts = new TreeMap<>();
        for (String page : catalog.matchPages()) {
            long rev = s.pages().get(page).revId();
            if (!store.has("counterstrike", rev)) {
                throw new IllegalStateException("Revision " + rev + " of " + page + " isn't stored; fetch it first");
            }
            texts.put(page, store.content("counterstrike", rev));
        }
        String zones = store.content("commons", s.timezones().revId());
        UnaryOperator<String> moves = Moves.resolver(s.moves());
        if (s.teamRedirects() == null && !live) {
            throw new IllegalStateException("The snapshot has no checked team redirects; run a live refresh instead");
        }
        SortedMap<String, String> redirects = new TreeMap<>();
        TeamResolver resolver = new TeamResolver(client, paths.teamCache());
        Dataset d = LiquipediaIngest.build(catalog, zones, texts, resolver, teams -> {
            redirects.putAll(s.teamRedirects() != null ? s.teamRedirects()
                    : Redirects.check(client, Redirects.candidates(teams, moves)));
            return Redirects.resolver(redirects);
        }).dataset();
        return new Built(d, s.withSchema(d.schemaName()).withTeamRedirects(redirects), moves,
                Redirects.resolver(redirects), 0, 0, 0, 0, client.networkRequests());
    }
}
