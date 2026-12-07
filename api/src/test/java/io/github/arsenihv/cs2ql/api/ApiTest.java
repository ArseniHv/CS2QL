package io.github.arsenihv.cs2ql.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.arsenihv.cs2ql.db.ApiAccess;
import io.github.arsenihv.cs2ql.ingest.load.DatasetLoader;
import io.github.arsenihv.cs2ql.ingest.testing.SyntheticData;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The API end to end: a real PostgreSQL with a synthetic dataset, the API's own restricted role, and HTTP requests
 * against the running server.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "cs2ql.rate.queries-per-minute=60", "cs2ql.rate.query-burst=40", "cs2ql.query.max-length=300"})
class ApiTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PASSWORD = "api-test";
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18");
    private static String schema;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        POSTGRES.start();
        String url = POSTGRES.getJdbcUrl();
        schema = new DatasetLoader(url, POSTGRES.getUsername(), POSTGRES.getPassword())
                .load(SyntheticData.build(11, 300)).schema();
        ApiAccess.migrateApp(url, POSTGRES.getUsername(), POSTGRES.getPassword());
        try (Connection c = DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword())) {
            ApiAccess.ensureRole(c, ApiAccess.DEFAULT_ROLE, PASSWORD);
            ApiAccess.grant(c, ApiAccess.DEFAULT_ROLE);
        }
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> ApiAccess.DEFAULT_ROLE);
        registry.add("spring.datasource.password", () -> PASSWORD);
    }

    @AfterAll
    static void stop() {
        POSTGRES.stop();
    }

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    private HttpResponse<String> post(String path, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static String query(String text) {
        ObjectNode n = JSON.createObjectNode();
        n.put("query", text);
        return JSON.writeValueAsString(n);
    }

    @Test
    void runsAQueryAndItsPermalinkGivesTheSameAnswer() throws Exception {
        HttpResponse<String> r = post("/api/query", query("series bo3\nmeasure winner = map[1].winner"));
        assertEquals(200, r.statusCode(), r.body());
        JsonNode result = JSON.readTree(r.body());
        assertEquals(schema, result.path("dataset").path("version").asString());
        long n = result.path("result").path("n").asLong();
        assertTrue(n > 0);
        assertEquals(0.75, result.path("result").path("baseline").path("coin_flip").asDouble(), 1e-9);
        String permalink = result.path("permalink").asString();

        HttpResponse<String> again = get("/api" + permalink);
        assertEquals(200, again.statusCode(), again.body());
        JsonNode same = JSON.readTree(again.body());
        assertEquals(result.path("result"), same.path("result"));
        assertEquals(result.path("evidence"), same.path("evidence"));

        HttpResponse<String> rows = get("/api" + permalink + "/rows?offset=0&limit=5");
        assertEquals(200, rows.statusCode(), rows.body());
        JsonNode page = JSON.readTree(rows.body());
        assertEquals(n, page.path("total").asLong());
        assertEquals(5, page.path("rows").size());
        JsonNode first = page.path("rows").path(0);
        assertEquals("bo3", first.path("series").path("format").asString());
        assertTrue(first.path("hit").isBoolean());
        assertFalse(first.path("series").path("maps").isEmpty());
        String newest = first.path("series").path("date").asString();
        String fifth = page.path("rows").path(4).path("series").path("date").asString();
        assertTrue(newest.compareTo(fifth) >= 0, "newest first");
    }

    private HttpResponse<String> send(String path, String body, String userAgent) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("User-Agent", userAgent);
        b = body == null ? b.GET() : b.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static long scalar(String sql, Object... args) throws Exception {
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                POSTGRES.getPassword());
             java.sql.PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                ps.setObject(i + 1, args[i]);
            }
            try (java.sql.ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        }
    }

    @Test
    void countsUsageWithoutStoringWhoAsked() throws Exception {
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneOffset.UTC);
        String visitors = "SELECT visitors FROM cs2ql_app.visitors_daily WHERE day = ?";
        long before = scalar(visitors, today);

        String q = query("series bo5 measure winner = map[2].winner");
        HttpResponse<String> r = send("/api/query", q, "usage-test-a");
        assertEquals(200, r.statusCode(), r.body());
        send("/api/query", q, "usage-test-a");
        JsonNode result = JSON.readTree(r.body());
        String hash = result.path("query").path("hash").asString().substring("sha256:".length());
        assertEquals(200, send("/api" + result.path("permalink").asString(), null, "usage-test-b").statusCode());
        assertEquals(422, send("/api/query", query("series bo3 measure winner = map[3].winner"), "usage-test-a")
                .statusCode());

        String count = "SELECT n FROM cs2ql_app.usage_daily WHERE day = ? AND kind = ? AND query_hash = ? AND ok = ?";
        assertEquals(2, scalar(count, today, "query", hash, true));
        assertEquals(1, scalar(count, today, "permalink", hash, true));
        assertTrue(scalar(count, today, "query", "", false) >= 1, "failed queries are counted without a hash");
        assertEquals(before + 2, scalar(visitors, today), "two user agents, two visitors");
        // Nothing that identifies the client reaches the database.
        assertEquals(0, scalar("""
                SELECT count(*) FROM information_schema.columns WHERE table_schema = 'cs2ql_app'
                AND table_name IN ('usage_daily', 'visitors_daily')
                AND column_name NOT IN ('day', 'kind', 'dataset', 'query_hash', 'ok', 'n', 'visitors')"""));
    }

    @Test
    void refusesLargeOrLengthlessBodiesBeforeReadingThem() throws Exception {
        String big = "{\"query\":\"" + "a".repeat(70_000) + "\"}";
        HttpResponse<String> large = post("/api/query", big);
        assertEquals(413, large.statusCode());
        assertTrue(large.body().contains("request_too_large"), large.body());
        // No Content-Length (a chunked body): refused, since its size can't be known up front.
        HttpResponse<String> chunked = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port
                        + "/api/query")).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofInputStream(
                        () -> new java.io.ByteArrayInputStream(query("series measure count").getBytes(
                                java.nio.charset.StandardCharsets.UTF_8)))).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(411, chunked.statusCode(), chunked.body());
    }

    @Test
    void searchesTeamsAndListsTheCatalogForTheQuestionBuilder() throws Exception {
        HttpResponse<String> catalog = get("/api/catalog");
        assertEquals(200, catalog.statusCode(), catalog.body());
        JsonNode c = JSON.readTree(catalog.body());
        assertEquals(schema, c.path("version").asString());
        assertFalse(c.path("maps").isEmpty());

        HttpResponse<String> some = get("/api/teams?q=a");
        assertEquals(200, some.statusCode(), some.body());
        JsonNode hits = JSON.readTree(some.body());
        assertTrue(hits.size() >= 1 && hits.size() <= 8, some.body());
        String name = hits.path(0).path("name").asString();
        assertTrue(hits.path(0).path("series").asInt() > 0);
        // An exact name comes first, ahead of teams that only contain it.
        HttpResponse<String> exact = get("/api/teams?q=" + java.net.URLEncoder.encode(name,
                java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(name, JSON.readTree(exact.body()).path(0).path("name").asString(), exact.body());
        assertEquals(400, get("/api/teams?q=").statusCode());
        assertEquals(400, get("/api/teams?q=" + "x".repeat(41)).statusCode());
    }

    @Test
    void setsSecurityHeadersWithoutAProxy() throws Exception {
        HttpResponse<String> r = get("/api/datasets");
        assertEquals(SecurityHeadersFilter.CSP, r.headers().firstValue("Content-Security-Policy").orElse(""));
        assertEquals("nosniff", r.headers().firstValue("X-Content-Type-Options").orElse(""));
        assertEquals("DENY", r.headers().firstValue("X-Frame-Options").orElse(""));
        // Plain HTTP here, so no HSTS: browsers ignore it on HTTP, and it must not pin a local server to HTTPS.
        assertTrue(r.headers().firstValue("Strict-Transport-Security").isEmpty());
    }

    @Test
    void reportsCompileErrorsWithPositions() throws Exception {
        HttpResponse<String> r = post("/api/query", query("series bo3\nmeasure winner = map[3].winner"));
        assertEquals(422, r.statusCode());
        JsonNode error = JSON.readTree(r.body()).path("errors").path(0);
        assertFalse(error.path("code").asString().isEmpty());
        assertEquals(2, error.path("line").asInt());

        HttpResponse<String> check = post("/api/check", query("series bo3 where tema = Vitality measure count"));
        assertEquals(200, check.statusCode());
        JsonNode diag = JSON.readTree(check.body()).path("errors").path(0);
        assertEquals(1, diag.path("line").asInt());
        assertTrue(diag.path("column").asInt() > 1);
    }

    @Test
    void refusesWhatItShouldNotRun() throws Exception {
        assertEquals(413, post("/api/query", query("series measure count " + "#".repeat(400))).statusCode());
        assertEquals(400, post("/api/query", "not json").statusCode());
        assertEquals(400, post("/api/query", query("   ")).statusCode());
        assertEquals(404, post("/api/query", "{\"query\": \"series measure count\", \"dataset\": \"lp_ffffffffffff\"}")
                .statusCode());
        assertEquals(404, get("/api/r/" + "0".repeat(64) + "/" + schema).statusCode());
        assertEquals(404, get("/api/r/x/y").statusCode());
        HttpResponse<String> sqlish = post("/api/query", query("series measure count; DROP TABLE series"));
        assertEquals(422, sqlish.statusCode(), "a syntax error, never SQL");
    }

    @Test
    void listsExamplesAndDatasets() throws Exception {
        JsonNode examples = JSON.readTree(get("/api/examples").body()).path("examples");
        assertTrue(examples.size() >= 5);
        JsonNode datasets = JSON.readTree(get("/api/datasets").body());
        assertEquals(schema, datasets.path("default").asString());
        assertEquals(schema, datasets.path("versions").path(0).path("version").asString());
    }
}
