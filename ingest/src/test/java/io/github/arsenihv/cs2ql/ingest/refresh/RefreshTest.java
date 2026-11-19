package io.github.arsenihv.cs2ql.ingest.refresh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.arsenihv.cs2ql.ingest.liquipedia.LiquipediaClient;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

/** The refresh against a fake Liquipedia: live listing, revisions by id, page moves, offline rebuild. */
class RefreshTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC);

    static final String PAGE = """
            {{Matchlist|id=AbCdEf1234|title=Group A
            |{{Match
                |opponent1={{TeamOpponent|alpha}}|opponent2={{TeamOpponent|bravo}}
                |date=March 1, 2025 - 18:00 {{Abbr/CET}} |finished=true
                |map1={{Map|map=Mirage|finished=true|t1t=8|t1ct=5|t2t=5|t2ct=4}}
                |map2={{Map|map=Nuke|finished=true|t1t=7|t1ct=6|t2t=6|t2ct=5}}
                |map3={{Map|map=Inferno|finished=skip}}
            }}
            }}
            """;
    static final String ZONES = """
            return {
            \tCET = {
            \t\tname = 'Central European Time',
            \t\toffset = {1, 0},
            \t},
            }
            """;

    /** Answers like Liquipedia for the handful of requests a refresh makes, and logs them. */
    static final class FakeWiki implements LiquipediaClient.Transport {
        final List<String> log = new ArrayList<>();
        long revision = 100;
        String content = PAGE;
        /** Whether "Old Alpha" redirects to "Alpha" today; false means a new page took the old title. */
        boolean redirected = true;

        @Override
        public byte[] send(String api, String query, boolean post, String userAgent) {
            String q = URLDecoder.decode(query, StandardCharsets.UTF_8);
            log.add(q);
            Object body;
            if (api.equals(LiquipediaClient.COMMONS_API) && q.contains("prop=info")) {
                body = Map.of("query", Map.of("pages", List.of(Map.of("pageid", 9, "title", "Module:Timezone/Data",
                        "lastrevid", 900))));
            } else if (api.equals(LiquipediaClient.COMMONS_API) && q.contains("revids=900")) {
                body = revisions(9, "Module:Timezone/Data", 900, ZONES);
            } else if (q.contains("gcmtitle=Category:CS2 Tournaments")) {
                body = Map.of("query", Map.of("pages", List.of(Map.of("title", "Cup", "categories", List.of(
                        Map.of("title", "Category:S-Tier Tournaments"), Map.of("title", "Category:Finished Tournaments"),
                        Map.of("title", "Category:Offline Tournaments"))))));
            } else if (q.contains("gcmtitle=Category:Pages storing")) {
                body = Map.of("query", Map.of("pages", List.of(Map.of("pageid", 1, "title", "Cup", "lastrevid",
                        revision))));
            } else if (api.equals(LiquipediaClient.CS_API) && q.contains("redirects=1") && q.contains("titles=")) {
                body = Map.of("query", redirected
                        ? Map.of("redirects", List.of(Map.of("from", "Old Alpha", "to", "Alpha")),
                                "pages", List.of(Map.of("pageid", 5, "title", "Alpha")))
                        : Map.of("pages", List.of(Map.of("pageid", 6, "title", "Old Alpha"))));
            } else if (q.contains("list=logevents")) {
                body = Map.of("query", Map.of("logevents", List.of(Map.of("title", "Old Alpha", "timestamp",
                        "2026-06-01T00:00:00Z", "params", Map.of("target_title", "Alpha", "target_ns", 0)))));
            } else if (q.contains("revids=" + revision)) {
                body = revisions(1, "Cup", revision, content);
            } else {
                throw new AssertionError("Unexpected request: " + q);
            }
            return JSON.writeValueAsString(body).getBytes(StandardCharsets.UTF_8);
        }

        private static Object revisions(int pageId, String title, long revId, String content) {
            return Map.of("query", Map.of("pages", List.of(Map.of("pageid", pageId, "title", title, "revisions",
                    List.of(Map.of("revid", revId, "slots", Map.of("main", Map.of("content", content))))))));
        }
    }

    private static Refresh.Paths paths(Path dir) throws Exception {
        Refresh.Paths p = new Refresh.Paths(dir.resolve("snapshots"), dir.resolve("revisions"), dir.resolve("teams.json"));
        // Cached expansions from before the move: alpha's page was "Old Alpha" then.
        Files.writeString(p.teamCache(), JSON.writeValueAsString(new TreeMap<>(Map.of(
                "alpha|2025-03-01", List.of("Old Alpha", "Alpha"), "bravo|2025-03-01", List.of("Bravo", "Bravo")))));
        return p;
    }

    private static LiquipediaClient client(Path dir, FakeWiki wiki, boolean offline) {
        return new LiquipediaClient(dir.resolve("cache"), wiki, offline, "test", false);
    }

    @Test
    void buildsFromLiveRevisionsAppliesMovesAndRebuildsOffline(@TempDir Path dir) throws Exception {
        Refresh.Paths paths = paths(dir);
        FakeWiki wiki = new FakeWiki();
        LiquipediaClient client = client(dir, wiki, false);
        PrintStream quiet = new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);

        Refresh.Plan plan = Refresh.plan(client, paths, CLOCK);
        assertEquals(1, plan.pages());
        assertEquals(1, plan.newPages());
        assertEquals(1, plan.newMoves());
        assertEquals(3, plan.listingRequests());  // events, match pages, time zone module
        Refresh.Built built = Refresh.fetchAndBuild(client, paths, plan, quiet);
        assertEquals(2, built.newRevisions());  // the match page and the time zone module
        List<SeriesRecord> series = built.dataset().series();
        assertEquals(1, series.size());
        assertEquals("Alpha", series.get(0).teamA(), "the move maps the cached old title to the current one");
        assertFalse(built.dataset().teams().containsKey("Old Alpha"));
        assertEquals(Map.of("Old Alpha", "Alpha"), built.snapshot().teamRedirects());
        assertEquals(1, wiki.log.stream().filter(q -> q.contains("titles=Old Alpha")).count(),
                "one redirect check for the one moved team title");

        Path file = dir.resolve("snapshot.json");
        built.snapshot().write(file);
        assertEquals(built.dataset().schemaName(), Snapshot.read(file).schema());

        // Rebuild with no network at all: every revision and team expansion is stored.
        int requests = wiki.log.size();
        Refresh.Built again = Refresh.build(client(dir, wiki, true), paths, Snapshot.read(file));
        assertEquals(built.dataset().schemaName(), again.dataset().schemaName());
        assertEquals(requests, wiki.log.size());
        assertTrue(wiki.log.stream().noneMatch(q -> q.contains("titles=Cup")), "pages are fetched by revision id");
    }

    @Test
    void secondRefreshFetchesOnlyChangedRevisionsAndReadsMovesOnFromTheLastOne(@TempDir Path dir) throws Exception {
        Refresh.Paths paths = paths(dir);
        FakeWiki wiki = new FakeWiki();
        PrintStream quiet = new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);
        Refresh.Built first = Refresh.fetchAndBuild(client(dir, wiki, false), paths,
                Refresh.plan(client(dir, wiki, false), paths, CLOCK), quiet);
        first.snapshot().write(paths.snapshots().resolve(first.dataset().schemaName() + ".json"));

        Refresh.Plan same = Refresh.plan(client(dir, wiki, false), paths, CLOCK);
        assertEquals(0, same.newPages() + same.changedPages());
        assertEquals(1, same.storedRevisions());
        assertTrue(wiki.log.get(wiki.log.size() - 1).contains("lestart=2026-12-01T00:00:00Z"));
        assertEquals(2, same.snapshot().moves().size(), "moves accumulate; the fake log repeats its one move");

        wiki.revision = 101;  // a bot edit: new revision, same content
        Refresh.Plan edited = Refresh.plan(client(dir, wiki, false), paths, CLOCK);
        assertEquals(1, edited.changedPages());
        Refresh.Built rebuilt = Refresh.fetchAndBuild(client(dir, wiki, false), paths, edited, quiet);
        assertEquals(first.dataset().schemaName(), rebuilt.dataset().schemaName(), "same content, same version");
    }

    @Test
    void aMovedTeamTitleThatIsALivePageAgainStaysItsOwnTeam(@TempDir Path dir) throws Exception {
        Refresh.Paths paths = paths(dir);
        FakeWiki wiki = new FakeWiki();
        wiki.redirected = false;  // as Metizport: moved aside in 2024, a live team page again now
        PrintStream quiet = new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);
        Refresh.Built built = Refresh.fetchAndBuild(client(dir, wiki, false), paths,
                Refresh.plan(client(dir, wiki, false), paths, CLOCK), quiet);
        assertEquals("Old Alpha", built.dataset().series().get(0).teamA());
        assertTrue(built.snapshot().teamRedirects().isEmpty());
    }

    @Test
    void offlineRebuildNeedsTheCheckedRedirects(@TempDir Path dir) throws Exception {
        Refresh.Paths paths = paths(dir);
        FakeWiki wiki = new FakeWiki();
        PrintStream quiet = new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);
        Refresh.Built built = Refresh.fetchAndBuild(client(dir, wiki, false), paths,
                Refresh.plan(client(dir, wiki, false), paths, CLOCK), quiet);
        Snapshot unchecked = built.snapshot().withTeamRedirects(null);
        assertThrows(IllegalStateException.class, () -> Refresh.build(client(dir, wiki, true), paths, unchecked));
    }

    @Test
    void offlineRebuildFailsWhenARevisionIsMissing(@TempDir Path dir) throws Exception {
        Refresh.Paths paths = paths(dir);
        FakeWiki wiki = new FakeWiki();
        Snapshot s = Refresh.plan(client(dir, wiki, false), paths, CLOCK).snapshot();
        assertThrows(IllegalStateException.class, () -> Refresh.build(client(dir, wiki, true), paths, s));
    }

    @Test
    void movesFollowChainsAndAMoveBackCancels() {
        UnaryOperator<String> r = Moves.resolver(List.of(
                new Moves.Move("A", "B", "1"), new Moves.Move("B", "C", "2"),
                new Moves.Move("X", "Y", "3"), new Moves.Move("Y", "X", "4"),
                new Moves.Move("P", "Q", "5"), new Moves.Move("Q", "P", "6"), new Moves.Move("P", "Q", "7")));
        assertEquals("C", r.apply("A"));
        assertEquals("C", r.apply("B"));
        assertEquals("X", r.apply("X"));
        assertEquals("X", r.apply("Y"));
        assertEquals("Q", r.apply("P"));
        assertEquals("Unmoved", r.apply("Unmoved"));
    }

    @Test
    void looseMatchIdsFollowTheirPageAndBracketIdsDont() {
        UnaryOperator<String> r = Moves.resolver(List.of(new Moves.Move("Old Cup", "New Cup", "1")));
        assertEquals("New Cup#loose1", ChangeReport.movedId("Old Cup#loose1", r));
        assertEquals("New Cup#2_M1", ChangeReport.movedId("Old Cup#2_M1", r));
        assertEquals("AbCdEf1234_M1", ChangeReport.movedId("AbCdEf1234_M1", r));
    }

    @Test
    void stopsAboveOnePercentChanged() {
        ChangeReport.Report ok = report(1000, 5, 5);
        ChangeReport.Report stop = report(1000, 6, 5);
        assertEquals(0.01, ok.changedShare(), 1e-12);
        assertFalse(ok.stop());
        assertTrue(stop.stop());
    }

    private static ChangeReport.Report report(int old, int changed, int removed) {
        Map<String, List<String>> c = new TreeMap<>();
        for (int i = 0; i < changed; i++) {
            c.put("id" + i, List.of("maps"));
        }
        List<String> r = new ArrayList<>();
        for (int i = 0; i < removed; i++) {
            r.add("gone" + i);
        }
        return new ChangeReport.Report("lp_000000000000", old, old, List.of(), r, c, new TreeMap<>(),
                List.of("renamed1", "renamed2"), new TreeMap<>(), new TreeMap<>(), new TreeMap<>(), null, null, null,
                null);
    }
}
