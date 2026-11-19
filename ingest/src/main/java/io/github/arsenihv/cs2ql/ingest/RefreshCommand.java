package io.github.arsenihv.cs2ql.ingest;

import io.github.arsenihv.cs2ql.db.DatasetVersions;
import io.github.arsenihv.cs2ql.ingest.crosscheck.KaggleCrossCheck;
import io.github.arsenihv.cs2ql.ingest.crosscheck.KaggleSeries;
import io.github.arsenihv.cs2ql.ingest.liquipedia.HttpTransport;
import io.github.arsenihv.cs2ql.ingest.liquipedia.LiquipediaClient;
import io.github.arsenihv.cs2ql.ingest.load.Dataset;
import io.github.arsenihv.cs2ql.ingest.load.DatasetLoader;
import io.github.arsenihv.cs2ql.ingest.refresh.ChangeReport;
import io.github.arsenihv.cs2ql.ingest.refresh.Refresh;
import io.github.arsenihv.cs2ql.ingest.refresh.RevisionStore;
import io.github.arsenihv.cs2ql.ingest.refresh.Snapshot;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;

/**
 * {@code ingest refresh}: the monthly refresh, ending with a change report (docs/ingest.md, "Monthly refresh").
 * It loads the new version but never makes it the default; {@code ingest promote} does that.
 *
 * <p>Exit codes: 0 done (loaded, or nothing changed), 2 usage or database problems, 3 stopped for a look because
 * more than 1% of the series accepted before changed or vanished (rerun with {@code --accept-changes} once the
 * examples check out).
 */
final class RefreshCommand {

    static final int STOPPED = 3;

    private RefreshCommand() {
    }

    static int run(List<String> a, String url, String user, String password, PrintStream out)
            throws SQLException, IOException {
        Refresh.Paths paths = Refresh.Paths.defaults();
        int si = a.indexOf("--snapshot");
        Path snapshotFile = si >= 0 && si + 1 < a.size() ? Path.of(a.get(si + 1)) : null;
        // A rebuild from a snapshot is offline: every revision and team expansion it needs must be stored already.
        LiquipediaClient client = new LiquipediaClient(Path.of("data", "liquipedia_cache"), new HttpTransport(),
                snapshotFile != null, IngestMain.env("CS2QL_CONTACT", LiquipediaClient.DEFAULT_CONTACT));

        Refresh.Built built;
        if (snapshotFile != null) {
            out.println("rebuilding offline from " + snapshotFile);
            built = Refresh.build(client, paths, Snapshot.read(snapshotFile));
        } else {
            Refresh.Plan plan = Refresh.plan(client, paths, Clock.systemUTC());
            int toFetch = plan.newPages() + plan.changedPages();
            out.printf("live listing: %,d match pages, %,d of them owned by finished CS2 events (%,d new, %,d changed,"
                    + " %,d stored), in %d requests%n", plan.listedPages(), plan.pages(), plan.newPages(),
                    plan.changedPages(), plan.storedRevisions(), plan.listingRequests());
            out.printf("move log: %,d new moves in %d requests%n", plan.newMoves(), plan.moveRequests());
            out.printf("to fetch: %,d revisions, %,d requests of %d%n", toFetch,
                    (toFetch + RevisionStore.BATCH - 1) / RevisionStore.BATCH, RevisionStore.BATCH);
            if (a.contains("--list-only")) {
                out.println("list only: nothing fetched, built or loaded");
                return 0;
            }
            built = Refresh.fetchAndBuild(client, paths, plan, out);
        }
        Dataset d = built.dataset();
        IngestMain.print(d);
        Path written = paths.snapshots().resolve(d.schemaName() + ".json");
        built.snapshot().write(written);
        out.println("snapshot: " + written + " (rebuild offline with --snapshot " + written + ")");
        out.println("network requests in total: " + client.networkRequests());

        try (Connection c = DriverManager.getConnection(url, user, password)) {
            List<DatasetVersions.Version> versions = DatasetVersions.list(c);
            String current = DatasetVersions.defaultVersion(versions);
            if (d.schemaName().equals(current)) {
                out.println("no change: the build is the default version " + current + ". Nothing loaded.");
                return 0;
            }
            if (versions.stream().anyMatch(v -> v.schema().equals(d.schemaName()))) {
                out.println("already loaded as " + d.schemaName() + " (not the default). Promote it with: promote "
                        + d.schemaName());
                return 0;
            }
            if (current != null && current.startsWith("lp_")) {
                ChangeReport.Report report = ChangeReport.compare(c, current, d, built.pageTitles(), built.teamTitles());
                ChangeReport.print(report, out);
                kaggle(versions, current, d, out);
                if (report.stop() && !a.contains("--accept-changes")) {
                    out.println("not loaded. Rerun with --accept-changes once the changes check out.");
                    return STOPPED;
                }
            } else {
                out.println("no Liquipedia default version to compare against");
            }
        }
        if (a.contains("--dry-run")) {
            out.println("dry run: nothing loaded");
            return 0;
        }
        keepDefault(url, user, password, out);
        DatasetLoader.Result result = new DatasetLoader(url, user, password).load(d);
        out.println("loaded " + result.schema() + " (sha256 " + result.hash() + "), not the default yet. Check it with"
                + " the CLI (-d " + result.schema() + "), then: ./gradlew :ingest:run --args=\"promote "
                + result.schema() + "\"");
        return 0;
    }

    /**
     * With no version promoted yet, the newest Liquipedia version is the default, so loading a new one would make it
     * the default before anyone checked it. Promoting the current default first records the status quo.
     */
    static void keepDefault(String url, String user, String password, PrintStream out) throws SQLException {
        try (Connection c = DriverManager.getConnection(url, user, password)) {
            List<DatasetVersions.Version> versions = DatasetVersions.list(c);
            String current = DatasetVersions.defaultVersion(versions);
            if (current != null && versions.stream().allMatch(v -> v.promotedAt() == null)) {
                DatasetVersions.promote(c, current);
                out.println("promoted the current default " + current + " first, so the new version doesn't replace it"
                        + " on load");
            }
        }
    }

    /** The Kaggle cross-check, when the Kaggle file in data/ is newer than the default version. */
    private static void kaggle(List<DatasetVersions.Version> versions, String current, Dataset d, PrintStream out)
            throws IOException {
        Path csv = Path.of("data", "cs2_all_tiers_games.csv");
        if (!Files.exists(csv)) {
            out.println("  Kaggle cross-check: skipped (no " + csv + ")");
            return;
        }
        var loaded = versions.stream().filter(v -> v.schema().equals(current)).findFirst().orElseThrow().createdAt();
        if (Files.getLastModifiedTime(csv).toInstant().isBefore(loaded.toInstant())) {
            out.println("  Kaggle cross-check: skipped (" + csv + " is older than " + current + ")");
            return;
        }
        KaggleSeries.Read kaggle = KaggleSeries.read(csv);
        KaggleCrossCheck.print(KaggleCrossCheck.run(d, kaggle.series()), kaggle, out);
    }
}
