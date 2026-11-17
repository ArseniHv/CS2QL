package io.github.arsenihv.cs2ql.ingest.liquipedia;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LiquipediaClientTest {

    @TempDir
    Path cache;

    @Test
    void secondRequestComesFromTheCacheAndTheUserAgentNamesTheProject() {
        List<String> agents = new ArrayList<>();
        LiquipediaClient client = new LiquipediaClient(cache, (api, query, post, agent) -> {
            agents.add(agent);
            return "{\"query\":{\"ok\":true}}".getBytes(StandardCharsets.UTF_8);
        }, false, "test contact");
        assertTrue(client.get(Map.of("action", "query")).path("query").path("ok").asBoolean());
        assertTrue(client.get(Map.of("action", "query")).path("query").path("ok").asBoolean());
        assertEquals(1, client.networkRequests());
        assertEquals(List.of("CS2QL/0.1 (test contact)"), agents);
    }

    @Test
    void offlineFailsInsteadOfGoingToTheNetwork() {
        LiquipediaClient client = new LiquipediaClient(cache, (api, query, post, agent) -> {
            throw new AssertionError("must not be called");
        }, true, "x");
        assertThrows(IllegalStateException.class, () -> client.get(Map.of("action", "query")));
    }
}
