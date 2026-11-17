package io.github.arsenihv.cs2ql.ingest;

import io.github.arsenihv.cs2ql.ingest.liquipedia.HttpTransport;
import io.github.arsenihv.cs2ql.ingest.liquipedia.LiquipediaClient;
import io.github.arsenihv.cs2ql.ingest.liquipedia.LiquipediaIngest;
import io.github.arsenihv.cs2ql.ingest.load.Dataset;
import io.github.arsenihv.cs2ql.ingest.load.DatasetLoader;
import io.github.arsenihv.cs2ql.ingest.model.SeriesRecord;
import io.github.arsenihv.cs2ql.ingest.strength.EloTuning;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Command line: build a dataset version and load it.
 *
 * <pre>
 * gradlew.bat :ingest:run --args="liquipedia [--offline] [--dry-run] [--examples] [--tune-elo]"
 * </pre>
 *
 * <p>Database settings come from CS2QL_DB_URL, CS2QL_DB_USER and CS2QL_DB_PASSWORD, defaulting to the local
 * Docker Compose database. CS2QL_CONTACT overrides the contact in the User-Agent.
 */
public final class IngestMain {

    private IngestMain() {
    }

    public static void main(String[] args) throws Exception {
        List<String> a = List.of(args);
        if (a.isEmpty() || !a.get(0).equals("liquipedia")) {
            System.err.println("usage: ingest liquipedia [--offline] [--dry-run] [--examples] [--tune-elo]");
            System.exit(2);
        }
        boolean offline = a.contains("--offline");
        boolean dryRun = a.contains("--dry-run");
        String contact = env("CS2QL_CONTACT", LiquipediaClient.DEFAULT_CONTACT);
        LiquipediaClient client = new LiquipediaClient(Path.of("data", "liquipedia_cache"), new HttpTransport(),
                offline, contact);

        LiquipediaIngest.Report report = LiquipediaIngest.build(client,
                Path.of("data", "liquipedia_team_expansions.json"));
        Dataset d = report.dataset();
        print(report, client.networkRequests());
        if (a.contains("--examples")) {
            report.examples().forEach((reason, ids) -> System.out.println("  e.g. " + reason + ": " + ids));
        }
        if (a.contains("--tune-elo")) {
            EloTuning.report(d);
        }
        if (dryRun) {
            System.out.println("dry run: nothing loaded");
            return;
        }
        DatasetLoader loader = new DatasetLoader(
                env("CS2QL_DB_URL", "jdbc:postgresql://localhost:5432/cs2ql"),
                env("CS2QL_DB_USER", "cs2ql"),
                env("CS2QL_DB_PASSWORD", "cs2ql"));
        DatasetLoader.Result result = loader.load(d);
        System.out.println((result.alreadyLoaded() ? "already loaded: " : "loaded: ") + result.schema()
                + " (sha256 " + result.hash() + ")");
    }

    private static void print(LiquipediaIngest.Report r, int networkRequests) {
        Dataset d = r.dataset();
        Map<String, Integer> formats = new TreeMap<>();
        for (SeriesRecord s : d.series()) {
            formats.merge(s.format(), 1, Integer::sum);
        }
        int rejected = d.rejected().values().stream().mapToInt(Integer::intValue).sum();
        System.out.printf("pages %d, matches parsed %d, network requests %d%n", r.pages(), r.rawMatches(), networkRequests);
        System.out.printf("accepted series %d %s; rejected %d%n", d.series().size(), formats, rejected);
        d.rejected().entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .forEach(e -> System.out.printf("  rejected: %-50s %7d%n", e.getKey(), e.getValue()));
        System.out.printf("events %d, teams %d, team codes resolved per date %d%n",
                d.events().size(), d.teams().size(), r.codesResolvedPerDate());
        System.out.printf("coverage %s, schema %s%n", d.capabilities().get("coverage"), d.schemaName());
    }

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v;
    }
}
