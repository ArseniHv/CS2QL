package io.github.arsenihv.cs2ql.ingest.liquipedia;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A polite client for Liquipedia's MediaWiki API (terms: https://liquipedia.net/api-terms-of-use).
 *
 * <ul>
 *   <li>At most one request every 2.5 seconds, and one every 30 seconds for parser calls (parse, expandtemplates).
 *   <li>gzip, and a User-Agent naming the project and a contact.
 *   <li>Every response is cached on disk, keyed like the Python research client, so re-runs cost no requests.
 * </ul>
 *
 * <p>In offline mode a request that isn't cached fails instead of going to the network, which keeps tests and
 * repeat runs deterministic.
 */
public final class LiquipediaClient {

    public static final String CS_API = "https://liquipedia.net/counterstrike/api.php";
    public static final String COMMONS_API = "https://liquipedia.net/commons/api.php";
    public static final String DEFAULT_CONTACT = "+https://github.com/ArseniHv/CS2QL; https://github.com/ArseniHv";

    static final long GAP_MILLIS = 2_500;
    static final long PARSER_GAP_MILLIS = 30_000;
    private static final Set<String> PARSER_ACTIONS = Set.of("parse", "expandtemplates");

    /** Sends one request and returns the response body. Swappable so tests never touch the network. */
    public interface Transport {
        byte[] send(String api, String query, boolean post, String userAgent) throws IOException, InterruptedException;
    }

    private final Path cacheDir;
    private final Transport transport;
    private final boolean offline;
    private final String userAgent;
    private final JsonMapper json = JsonMapper.builder().build();
    private final boolean throttled;
    private long lastRequestMillis;
    private int networkRequests;

    public LiquipediaClient(Path cacheDir, Transport transport, boolean offline, String contact) {
        this(cacheDir, transport, offline, contact, true);
    }

    /** {@code throttled = false} is for tests with a fake transport only; Liquipedia itself is always throttled. */
    public LiquipediaClient(Path cacheDir, Transport transport, boolean offline, String contact, boolean throttled) {
        if (!throttled && transport instanceof HttpTransport) {
            throw new IllegalArgumentException("The real transport is always throttled");
        }
        this.throttled = throttled;
        this.cacheDir = cacheDir;
        this.transport = transport;
        this.offline = offline;
        this.userAgent = "CS2QL/0.1 (" + contact + ")";
    }

    /** GET request against the Counter-Strike wiki. */
    public JsonNode get(Map<String, String> params) {
        return request(CS_API, params, false);
    }

    /** One API request, cached and throttled. {@code post} sends the parameters in the body. */
    public JsonNode request(String api, Map<String, String> params, boolean post) {
        Map<String, String> all = new LinkedHashMap<>();
        all.put("format", "json");
        all.put("formatversion", "2");
        all.putAll(params);
        String query = ParamEncoding.query(all);
        Path file = cacheDir.resolve(ParamEncoding.cacheKey(api, query) + ".json");
        try {
            if (Files.exists(file)) {
                return json.readTree(Files.readString(file, StandardCharsets.UTF_8));
            }
            if (offline) {
                throw new IllegalStateException("Offline and not cached: " + api + "?" + abbreviate(query));
            }
            throttle(PARSER_ACTIONS.contains(all.get("action")) ? PARSER_GAP_MILLIS : GAP_MILLIS);
            byte[] body = transport.send(api, query, post, userAgent);
            lastRequestMillis = System.currentTimeMillis();
            networkRequests++;
            Files.createDirectories(cacheDir);
            Files.write(file, body);
            return json.readTree(new String(body, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for Liquipedia", e);
        }
    }

    /**
     * One request that never reads or writes the response cache, for what must be current: the refresh's listings
     * and move log, and revision batches (which the refresh stores by revision id itself). Throttled like every
     * request; fails in offline mode.
     */
    public JsonNode live(String api, Map<String, String> params) {
        if (offline) {
            throw new IllegalStateException("Offline: a live request needs the network");
        }
        Map<String, String> all = new LinkedHashMap<>();
        all.put("format", "json");
        all.put("formatversion", "2");
        all.putAll(params);
        String query = ParamEncoding.query(all);
        try {
            throttle(PARSER_ACTIONS.contains(all.get("action")) ? PARSER_GAP_MILLIS : GAP_MILLIS);
            byte[] body = transport.send(api, query, false, userAgent);
            lastRequestMillis = System.currentTimeMillis();
            networkRequests++;
            return json.readTree(new String(body, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for Liquipedia", e);
        }
    }

    public boolean offline() {
        return offline;
    }

    /** Requests that actually went to the network (not served from the cache). */
    public int networkRequests() {
        return networkRequests;
    }

    private void throttle(long gapMillis) throws InterruptedException {
        if (!throttled) {
            return;
        }
        long wait = lastRequestMillis + gapMillis - System.currentTimeMillis();
        if (wait > 0) {
            Thread.sleep(wait);
        }
    }

    private static String abbreviate(String s) {
        return s.length() <= 200 ? s : s.substring(0, 200) + "...";
    }
}
