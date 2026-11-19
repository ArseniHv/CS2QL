package io.github.arsenihv.cs2ql.ingest.refresh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.arsenihv.cs2ql.db.DatasetVersions;
import io.github.arsenihv.cs2ql.ingest.load.Dataset;
import io.github.arsenihv.cs2ql.ingest.load.DatasetLoader;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord;
import io.github.arsenihv.cs2ql.ingest.testing.SyntheticData;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The change report against a loaded version, and promotion of the default version. */
class ChangeReportTest {

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18");
    private static Dataset old;
    private static String oldSchema;

    @BeforeAll
    static void start() throws Exception {
        POSTGRES.start();
        old = renamed(SyntheticData.build(5, 400));
        oldSchema = loader().load(old).schema();
    }

    @AfterAll
    static void stop() {
        POSTGRES.stop();
    }

    private static DatasetLoader loader() {
        return new DatasetLoader(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static Connection connect() throws Exception {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    /** As Liquipedia would name them, so the comparison sees the "liquipedia:" source prefix. */
    private static Dataset renamed(Dataset d) {
        return new Dataset("liquipedia", d.events(), d.teams(), d.series(), d.strength(), d.rejected(),
                d.capabilities(), d.sources());
    }

    private static Dataset with(List<SeriesRecord> series) {
        return new Dataset("liquipedia", old.events(), old.teams(), series, List.of(), old.rejected(),
                old.capabilities(), old.sources());
    }

    @Test
    void theSameContentChangesNothing() throws Exception {
        try (Connection c = connect()) {
            ChangeReport.Report r = ChangeReport.compare(c, oldSchema, old, ChangeReport.SAME, ChangeReport.SAME);
            assertEquals(400, r.oldSeries());
            assertTrue(r.added().isEmpty() && r.removed().isEmpty() && r.changed().isEmpty(), r.changed().toString());
            assertEquals(r.oldHeadline(), r.newHeadline());
            assertFalse(r.stop());
        }
    }

    @Test
    void findsAddedRemovedAndChangedSeriesWithTheirFields() throws Exception {
        List<SeriesRecord> series = new ArrayList<>(old.series());
        SeriesRecord gone = series.remove(0);
        SeriesRecord s = series.get(0);
        String otherEvent = s.event().equals("Cup A") ? "Cup B" : "Cup A";
        series.set(0, new SeriesRecord(s.sourceId(), otherEvent, s.playedOn(), s.startsAt(), s.format(), s.teamA(),
                s.teamB(), s.mapsA(), s.mapsB(), s.winner(), s.maps(), s.veto()));
        series.add(new SeriesRecord("new-series", gone.event(), gone.playedOn(), gone.startsAt(), gone.format(),
                gone.teamA(), gone.teamB(), gone.mapsA(), gone.mapsB(), gone.winner(), gone.maps(), gone.veto()));
        try (Connection c = connect()) {
            ChangeReport.Report r = ChangeReport.compare(c, oldSchema, with(series), ChangeReport.SAME, ChangeReport.SAME);
            assertEquals(List.of(gone.sourceId()), r.removed());
            assertEquals(List.of("new-series"), r.added());
            assertEquals(List.of(s.sourceId()), List.copyOf(r.changed().keySet()));
            assertEquals(1, r.changedByField().get("event"));
            assertEquals(1, r.changedByField().size());
            assertEquals(2.0 / 400, r.changedShare(), 1e-12);
            assertFalse(r.stop());
        }
    }

    @Test
    void renamesAreListedButDontCountTowardTheStop() throws Exception {
        String team = old.series().get(0).teamA();
        String current = team + " (renamed)";
        UnaryOperator<String> teams = t -> t.equals(team) ? current : t;
        List<SeriesRecord> series = new ArrayList<>();
        int touched = 0;
        for (SeriesRecord s : old.series()) {
            if (s.teamA().equals(team) || s.teamB().equals(team)) {
                touched++;
            }
            List<SeriesRecord.MapRecord> maps = new ArrayList<>();
            for (SeriesRecord.MapRecord m : s.maps()) {
                maps.add(new SeriesRecord.MapRecord(m.number(), m.name(), m.played(), m.decider(),
                        m.winner() == null ? null : teams.apply(m.winner()), m.roundsA(), m.roundsB(),
                        m.picker() == null ? null : teams.apply(m.picker())));
            }
            series.add(new SeriesRecord(s.sourceId(), s.event(), s.playedOn(), s.startsAt(), s.format(),
                    teams.apply(s.teamA()), teams.apply(s.teamB()), s.mapsA(), s.mapsB(), teams.apply(s.winner()),
                    maps, s.veto()));
        }
        try (Connection c = connect()) {
            ChangeReport.Report without = ChangeReport.compare(c, oldSchema, with(series), ChangeReport.SAME,
                    ChangeReport.SAME);
            assertEquals(touched, without.changed().size(), "without the rename, every touched series changed");
            ChangeReport.Report r = ChangeReport.compare(c, oldSchema, with(series), ChangeReport.SAME, teams);
            assertTrue(r.changed().isEmpty(), r.changed().toString());
            assertEquals(touched, r.renamed().size());
            assertEquals(touched, r.renames().get("team " + team + " -> " + current));
            assertEquals(0.0, r.changedShare());
            assertFalse(r.stop());
        }
    }

    @Test
    void stopsWhenManySeriesChange() throws Exception {
        List<SeriesRecord> series = new ArrayList<>(old.series().subList(10, old.series().size()));
        try (Connection c = connect()) {
            assertTrue(ChangeReport.compare(c, oldSchema, with(series), ChangeReport.SAME, ChangeReport.SAME).stop());
        }
    }

    @Test
    void promotingMakesAVersionTheDefaultAndPromotingBackRollsBack() throws Exception {
        String newer = loader().load(with(old.series().subList(0, 50))).schema();
        try (Connection c = connect()) {
            assertEquals(newer, DatasetVersions.defaultVersion(DatasetVersions.list(c)), "newest lp_ without promotion");
            DatasetVersions.promote(c, oldSchema);
            assertEquals(oldSchema, DatasetVersions.defaultVersion(DatasetVersions.list(c)));
            Thread.sleep(5);
            DatasetVersions.promote(c, newer);
            assertEquals(newer, DatasetVersions.defaultVersion(DatasetVersions.list(c)));
            Thread.sleep(5);
            DatasetVersions.promote(c, oldSchema);
            assertEquals(oldSchema, DatasetVersions.defaultVersion(DatasetVersions.list(c)), "rolled back");
        }
    }
}
