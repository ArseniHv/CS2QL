package io.github.arsenihv.cs2ql.ingest.refresh;

import io.github.arsenihv.cs2ql.ingest.liquipedia.LiquipediaClient;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Page wikitext stored by revision id, one file per revision and wiki. A revision never changes, so the store never
 * expires and any snapshot can be rebuilt offline. This replaces the request cache's per-batch keys for the refresh:
 * those never expire either, but nothing says which revision they hold.
 */
public final class RevisionStore {

    public static final int BATCH = 50;

    private final Path dir;
    private final JsonMapper json = JsonMapper.builder().build();

    public RevisionStore(Path dir) {
        this.dir = dir;
    }

    private Path file(String wiki, long revId) {
        return dir.resolve(wiki).resolve(revId + ".json");
    }

    public boolean has(String wiki, long revId) {
        return Files.exists(file(wiki, revId));
    }

    /** The stored wikitext of a revision. */
    public String content(String wiki, long revId) {
        try {
            return json.readTree(Files.readString(file(wiki, revId), StandardCharsets.UTF_8)).path("content")
                    .asString();
        } catch (IOException e) {
            throw new UncheckedIOException("Revision " + revId + " isn't stored; rebuild needs it", e);
        }
    }

    /** Revisions of {@code revIds} not stored yet. */
    public List<Long> missing(String wiki, Collection<Long> revIds) {
        List<Long> out = new ArrayList<>();
        for (long id : new TreeSet<>(revIds)) {
            if (!has(wiki, id)) {
                out.add(id);
            }
        }
        return out;
    }

    /**
     * Fetches revisions by id, {@value #BATCH} per request, and stores each. Returns the number of requests made.
     * Revisions the wiki no longer serves (deleted) are reported and skipped.
     */
    public int fetch(LiquipediaClient client, String api, String wiki, List<Long> revIds) {
        int requests = 0;
        for (int i = 0; i < revIds.size(); i += BATCH) {
            List<Long> chunk = revIds.subList(i, Math.min(i + BATCH, revIds.size()));
            Map<String, String> cont = Map.of();
            while (true) {
                Map<String, String> params = new LinkedHashMap<>();
                params.put("action", "query");
                params.put("prop", "revisions");
                params.put("rvprop", "ids|content");
                params.put("rvslots", "main");
                params.put("revids", String.join("|", chunk.stream().map(String::valueOf).toList()));
                params.putAll(cont);
                JsonNode d = client.live(api, params);
                requests++;
                for (JsonNode p : d.path("query").path("pages")) {
                    for (JsonNode r : p.path("revisions")) {
                        JsonNode content = r.path("slots").path("main").get("content");
                        if (content != null) {
                            store(wiki, p.path("pageid").asLong(), p.path("title").asString(), r.path("revid").asLong(),
                                    content.asString());
                        }
                    }
                }
                for (JsonNode bad : d.path("query").path("badrevids")) {
                    System.out.println("  revision not served (deleted?): " + bad.path("revid").asString());
                }
                JsonNode next = d.get("continue");
                if (next == null) {
                    break;
                }
                Map<String, String> c = new LinkedHashMap<>();
                for (Map.Entry<String, JsonNode> e : next.properties()) {
                    c.put(e.getKey(), e.getValue().asString());
                }
                cont = c;
            }
        }
        return requests;
    }

    void store(String wiki, long pageId, String title, long revId, String content) {
        ObjectNode node = json.createObjectNode();
        node.put("pageid", pageId);
        node.put("title", title);
        node.put("revid", revId);
        node.put("content", content);
        Path f = file(wiki, revId);
        try {
            Files.createDirectories(f.getParent());
            Path tmp = f.resolveSibling(revId + ".tmp");
            Files.writeString(tmp, json.writeValueAsString(node), StandardCharsets.UTF_8);
            Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
