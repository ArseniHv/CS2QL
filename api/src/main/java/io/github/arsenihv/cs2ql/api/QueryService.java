package io.github.arsenihv.cs2ql.api;

import io.github.arsenihv.cs2ql.core.Compiler;
import io.github.arsenihv.cs2ql.db.DatasetVersions;
import io.github.arsenihv.cs2ql.engine.Dataset;
import io.github.arsenihv.cs2ql.engine.Evidence;
import io.github.arsenihv.cs2ql.engine.QueryRunner;
import io.github.arsenihv.cs2ql.engine.Result;
import io.github.arsenihv.cs2ql.engine.ResultJson;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import io.github.arsenihv.cs2ql.core.check.SimpleCatalog;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Runs queries for the API through engine, with the limits that keep one visitor from harming the service: a
 * query length limit, a statement timeout, and a cap on queries running at once. Results are cached by query text
 * and dataset version: a version never changes, so the same text on it always gives the same answer.
 */
@Service
public class QueryService {

    static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration VERSIONS_TTL = Duration.ofSeconds(60);

    /** What a run gave: the Result JSON, and whether the query compiled. */
    public record Run(String json, boolean ok, Result result) {
    }

    private final DataSource dataSource;
    private final Clock clock;
    private final Duration timeout;
    private final int maxLength;
    private final Semaphore slots;
    private final long waitMillis;
    private final Map<String, Dataset> datasets = new ConcurrentHashMap<>();
    private final Map<String, Result> results;
    private volatile List<DatasetVersions.Version> versions;
    private volatile Instant versionsRead = Instant.EPOCH;

    public QueryService(DataSource dataSource, Clock clock,
                        @Value("${cs2ql.query.timeout:10s}") Duration timeout,
                        @Value("${cs2ql.query.max-length:2000}") int maxLength,
                        @Value("${cs2ql.query.concurrent:4}") int concurrent,
                        @Value("${cs2ql.query.wait:5s}") Duration wait,
                        @Value("${cs2ql.query.cache-size:256}") int cacheSize) {
        this.dataSource = dataSource;
        this.clock = clock;
        this.timeout = timeout;
        this.maxLength = maxLength;
        this.slots = new Semaphore(concurrent, true);
        this.waitMillis = wait.toMillis();
        this.results = java.util.Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
            private static final long serialVersionUID = 1L;

            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Result> eldest) {
                return size() > cacheSize;
            }
        });
    }

    public int maxLength() {
        return maxLength;
    }

    /** Runs {@code text} on {@code version}, or the default version when null, and stores its permalink. */
    public Run run(String text, String version) {
        checkLength(text);
        Dataset dataset = dataset(version);
        String key = dataset.version() + "\n" + text;
        Result cached = results.get(key);
        Result result = cached != null ? cached : limited(c -> new QueryRunner(clock, timeout).run(c, dataset, text));
        if (cached == null && result.ok()) {
            results.put(key, result);
        }
        if (result.ok()) {
            savePermalink(result);
        }
        return new Run(ResultJson.write(result), result.ok(), result);
    }

    /** Compiles only, for the editor's inline errors: no query runs. */
    public String check(String text, String version) {
        checkLength(text);
        Compiler.Compilation c = Compiler.compile(text, dataset(version).catalog());
        return ResultJson.diagnostics(c.errors(), c.warnings());
    }

    /** The query a permalink stores. */
    public Optional<String> permalink(String hash, String version) {
        if (!HASH.matcher(hash).matches() || !DatasetVersions.SCHEMA.matcher(version).matches()) {
            return Optional.empty();
        }
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT query_text FROM cs2ql_app.permalinks WHERE query_hash = ? AND dataset = ?")) {
            ps.setString(1, hash);
            ps.setString(2, version);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(rs.getString(1)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Can't read permalinks", e);
        }
    }

    /** One page of the rows behind a permalink's number (Evidence JSON). */
    public String rows(String hash, String version, int offset, int limit) {
        String text = permalink(hash, version).orElseThrow(() -> notFound(hash, version));
        Result result = run(text, version).result();
        if (offset < 0 || limit < 1 || limit > Evidence.MAX_LIMIT) {
            throw new ApiException(400, "bad_page", "offset must be 0 or more and limit 1 to " + Evidence.MAX_LIMIT);
        }
        return limited(c -> Evidence.page(c, result, offset, limit, timeout));
    }

    /** The dataset versions, the default, and each one's coverage and sources, for the version picker and credits. */
    public String datasets() {
        List<DatasetVersions.Version> list = versions();
        String preferred = DatasetVersions.defaultVersion(list);
        ObjectNode root = JSON.createObjectNode();
        root.put("default", preferred);
        ArrayNode out = root.putArray("versions");
        for (DatasetVersions.Version v : list.reversed()) {
            Dataset d = dataset(v.schema());
            ObjectNode node = out.addObject();
            node.put("version", v.schema());
            node.put("loaded_at", v.createdAt().toInstant().toString());
            node.put("default", v.schema().equals(preferred));
            node.put("from", d.coverageFrom() == null ? null : d.coverageFrom().toString());
            node.put("to", d.coverageTo() == null ? null : d.coverageTo().toString());
            ArrayNode sources = node.putArray("sources");
            d.sources().forEach(src -> {
                ObjectNode s = sources.addObject();
                src.forEach(s::put);
            });
        }
        return JSON.writeValueAsString(root);
    }

    static ApiException notFound(String hash, String version) {
        return new ApiException(404, "no_permalink", "No query is stored for " + hash + " on " + version);
    }

    private void checkLength(String text) {
        if (text == null || text.isBlank()) {
            throw new ApiException(400, "empty_query", "Write a query first");
        }
        if (text.length() > maxLength) {
            throw new ApiException(413, "query_too_long",
                    "Queries are limited to " + maxLength + " characters; this one has " + text.length());
        }
    }

    /**
     * Teams whose name or alias contains {@code q}, case-insensitively, for the question builder's autocomplete:
     * exact matches first, then prefixes, then the rest, each by how many series the team has played. At most
     * {@code limit} teams. The data comes from the in-memory catalog plus one cached count per version.
     */
    public String teams(String q, String version) {
        String needle = q == null ? "" : q.strip().toLowerCase(java.util.Locale.ROOT);
        if (needle.isEmpty() || needle.length() > 40) {
            throw new ApiException(400, "bad_search", "Search for 1 to 40 characters");
        }
        Dataset d = dataset(version);
        Map<Integer, Integer> played = seriesCounts(d.version());
        record Hit(SimpleCatalog.Team team, int rank, int series, String alias) {
        }
        List<Hit> hits = new java.util.ArrayList<>();
        for (SimpleCatalog.Team t : d.catalog().teams()) {
            int rank = rank(t.name(), needle);
            String alias = null;
            for (String a : t.aliases()) {
                int r = rank(a, needle);
                if (r < rank) {
                    rank = r;
                    alias = a;
                }
            }
            if (rank < 3) {
                hits.add(new Hit(t, rank, played.getOrDefault(t.id(), 0), alias));
            }
        }
        hits.sort(java.util.Comparator.comparingInt(Hit::rank).thenComparing(Hit::series,
                java.util.Comparator.reverseOrder()).thenComparing(h -> h.team().name()));
        tools.jackson.databind.node.ArrayNode out = JSON.createArrayNode();
        for (Hit h : hits.subList(0, Math.min(8, hits.size()))) {
            tools.jackson.databind.node.ObjectNode n = out.addObject();
            n.put("name", h.team().name());
            if (h.alias() != null && !h.alias().equalsIgnoreCase(h.team().name())) {
                n.put("alias", h.alias());
            }
            n.put("series", h.series());
        }
        return JSON.writeValueAsString(out);
    }

    /** 0 for an exact match, 1 for a prefix, 2 for a substring, 3 for no match. */
    private static int rank(String candidate, String needle) {
        String c = candidate.toLowerCase(java.util.Locale.ROOT);
        return c.equals(needle) ? 0 : c.startsWith(needle) ? 1 : c.contains(needle) ? 2 : 3;
    }

    private final Map<String, Map<Integer, Integer>> seriesCounts = new ConcurrentHashMap<>();

    private Map<Integer, Integer> seriesCounts(String version) {
        return seriesCounts.computeIfAbsent(version, v -> {
            // v is a dataset version that exists (dataset() checked it), so it's safe as a schema name.
            Map<Integer, Integer> counts = new java.util.HashMap<>();
            try (Connection c = dataSource.getConnection();
                 java.sql.Statement s = c.createStatement();
                 java.sql.ResultSet rs = s.executeQuery("SELECT team_id, count(*) FROM " + v
                         + ".team_series GROUP BY team_id")) {
                while (rs.next()) {
                    counts.put(rs.getInt(1), rs.getInt(2));
                }
            } catch (SQLException e) {
                throw new IllegalStateException("Can't count series for " + v, e);
            }
            return Map.copyOf(counts);
        });
    }

    /** What the question builder offers: the version, its maps and tiers, the formats and the date range. */
    public String catalog(String version) {
        Dataset d = dataset(version);
        tools.jackson.databind.node.ObjectNode root = JSON.createObjectNode();
        root.put("version", d.version());
        root.putPOJO("maps", d.catalog().maps());
        root.putPOJO("tiers", d.catalog().tiers());
        root.putPOJO("formats", List.of("bo1", "bo3", "bo5"));
        root.put("from", d.coverageFrom() == null ? null : d.coverageFrom().toString());
        root.put("to", d.coverageTo() == null ? null : d.coverageTo().toString());
        return JSON.writeValueAsString(root);
    }

    private Dataset dataset(String version) {
        List<DatasetVersions.Version> list = versions();
        String v = version == null || version.isBlank() ? DatasetVersions.defaultVersion(list) : version;
        if (v == null || list.stream().noneMatch(x -> x.schema().equals(v))) {
            throw new ApiException(404, "no_dataset", "No dataset version " + v);
        }
        return datasets.computeIfAbsent(v, name -> {
            try (Connection c = dataSource.getConnection()) {
                return Dataset.load(c, name);
            } catch (SQLException e) {
                throw new IllegalStateException("Can't load dataset " + name, e);
            }
        });
    }

    /** The version list, re-read at most once a minute so a promotion shows up without a restart. */
    private List<DatasetVersions.Version> versions() {
        Instant now = clock.instant();
        if (versions == null || versionsRead.plus(VERSIONS_TTL).isBefore(now)) {
            try (Connection c = dataSource.getConnection()) {
                versions = DatasetVersions.list(c);
                versionsRead = now;
            } catch (SQLException e) {
                throw new IllegalStateException("Can't list dataset versions", e);
            }
        }
        return versions;
    }

    private void savePermalink(Result r) {
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement("INSERT INTO cs2ql_app.permalinks (query_hash, dataset, "
                     + "query_text) VALUES (?, ?, ?) ON CONFLICT DO NOTHING")) {
            ps.setString(1, r.query().hash().substring("sha256:".length()));
            ps.setString(2, r.dataset().version());
            ps.setString(3, r.text());
            ps.executeUpdate();
        } catch (SQLException e) {
            // The answer stands without its permalink: a full or read-only database must not fail every query.
            org.slf4j.LoggerFactory.getLogger(QueryService.class).warn("Permalink not stored: {}", e.toString());
        }
    }

    private interface Work<T> {
        T apply(Connection c) throws SQLException;
    }

    /** Runs {@code work} in one of the query slots, mapping a statement timeout to 504. */
    private <T> T limited(Work<T> work) {
        boolean acquired;
        try {
            acquired = slots.tryAcquire(waitMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(503, "busy", "Interrupted while waiting for a free slot");
        }
        if (!acquired) {
            throw new ApiException(503, "busy", "Too many queries are running. Try again in a few seconds.");
        }
        try (Connection c = dataSource.getConnection()) {
            return work.apply(c);
        } catch (SQLException e) {
            if ("57014".equals(e.getSQLState())) {  // query_canceled: the statement timeout
                throw new ApiException(504, "timeout", "The query took longer than " + timeout.toSeconds()
                        + " s and was stopped. Narrow it with a where filter or a shorter date range.");
            }
            throw new IllegalStateException("Database error", e);
        } finally {
            slots.release();
        }
    }
}
