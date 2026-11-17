package io.github.arsenihv.cs2ql.ingest.liquipedia;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import tools.jackson.databind.JsonNode;

/** Fetches page wikitext 50 titles per request, following continuation for very large batches. */
public final class PageFetcher {

    static final int BATCH = 50;

    private PageFetcher() {
    }

    public static void fetch(LiquipediaClient client, List<String> titles, BiConsumer<String, String> sink) {
        for (int i = 0; i < titles.size(); i += BATCH) {
            List<String> chunk = titles.subList(i, Math.min(i + BATCH, titles.size()));
            Map<String, String> cont = Map.of();
            while (true) {
                Map<String, String> params = new LinkedHashMap<>();
                params.put("action", "query");
                params.put("prop", "revisions");
                params.put("rvprop", "content");
                params.put("rvslots", "main");
                params.put("titles", String.join("|", chunk));
                params.putAll(cont);
                JsonNode d = client.get(params);
                for (JsonNode p : d.path("query").path("pages")) {
                    JsonNode content = p.path("revisions").path(0).path("slots").path("main").get("content");
                    if (content != null) {
                        sink.accept(p.path("title").asString(), content.asString());
                    }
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
    }

    /** One page's wikitext, following redirects, as the research client's wikitext() does. */
    public static String one(LiquipediaClient client, String api, String title) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("action", "query");
        params.put("prop", "revisions");
        params.put("rvprop", "content");
        params.put("rvslots", "main");
        params.put("redirects", "1");
        params.put("titles", title);
        JsonNode content = client.request(api, params, false)
                .path("query").path("pages").path(0).path("revisions").path(0).path("slots").path("main").get("content");
        if (content == null) {
            throw new IllegalStateException("Page not found: " + title);
        }
        return content.asString();
    }
}
