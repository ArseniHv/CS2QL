package io.github.arsenihv.cs2ql.cli;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.SplittableRandom;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Load test against a running API (PLAN.md Milestone 9, docs/verification.md "Load test"). Each virtual user sends
 * queries back to back with no pause, so N users stand for far more real visitors, who read between queries.
 *
 * <p>The mix: half the requests are the site's examples, which the API answers from its result cache after the
 * first run; the other half are queries the cache has never seen, a third of them heavy (history with
 * {@code control strength} and a cluster bootstrap). Fixed seeds, so two runs send the same requests.
 *
 * <pre>./gradlew :cli:loadtest --args="--url http://localhost:18080 --users 1,4,8,16,32 --seconds 20"</pre>
 *
 * The API's per-client rate limits would answer most of this with 429, since every virtual user comes from one
 * address. Run it against an instance with the limits raised, never against someone else's server.
 */
public final class LoadTest {

    private static final Pattern QUERY = Pattern.compile("\"query\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"");
    private static final LocalDate FIRST = LocalDate.of(2023, 10, 1);

    record Sample(long nanos, int status) {
    }

    private LoadTest() {
    }

    public static void main(String[] args) throws Exception {
        String url = "http://localhost:18080";
        int[] users = {1, 4, 8, 16, 32};
        int seconds = 20;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--url" -> url = args[++i].replaceAll("/+$", "");
                case "--users" -> users = Arrays.stream(args[++i].split(",")).mapToInt(Integer::parseInt).toArray();
                case "--seconds" -> seconds = Integer.parseInt(args[++i]);
                default -> throw new IllegalArgumentException("Unknown argument " + args[i]
                        + " (use --url, --users, --seconds)");
            }
        }
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5)).build();
        List<String> examples = examples(http, url);
        System.out.printf(Locale.ROOT, "%s, %d examples, %d s per step, no pause between requests%n%n", url,
                examples.size(), seconds);
        System.out.println("users  requests   req/s    p50 ms    p95 ms    p99 ms    max ms   200   422   429   503  other");
        for (int n : users) {
            step(http, url, examples, n, seconds);
        }
    }

    private static List<String> examples(HttpClient http, String url) throws Exception {
        String body = http.send(HttpRequest.newBuilder(URI.create(url + "/api/examples")).GET().build(),
                HttpResponse.BodyHandlers.ofString()).body();
        List<String> out = new ArrayList<>();
        Matcher m = QUERY.matcher(body);
        while (m.find()) {
            out.add(m.group(1).replace("\\n", "\n").replace("\\\"", "\""));
        }
        if (out.isEmpty()) {
            throw new IllegalStateException("No examples at " + url + "/api/examples");
        }
        return out;
    }

    /** A query for one request: an example, a light query that misses the cache, or a heavy one. */
    static String pick(SplittableRandom random, List<String> examples) {
        double r = random.nextDouble();
        String day = FIRST.plusDays(random.nextInt(800)).toString();
        if (r < 0.5) {
            return examples.get(random.nextInt(examples.size()));
        } else if (r < 0.85) {
            return "series bo3 where date >= " + day + " measure winner = map[1].winner";
        }
        return "series pov t = any where streak(t) >= 3 and date >= " + day + " measure winner = t control strength";
    }

    private static void step(HttpClient http, String url, List<String> examples, int users, int seconds)
            throws InterruptedException {
        ConcurrentLinkedQueue<Sample> samples = new ConcurrentLinkedQueue<>();
        long end = System.nanoTime() + seconds * 1_000_000_000L;
        long started = System.nanoTime();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int u = 0; u < users; u++) {
                SplittableRandom random = new SplittableRandom(1_000L * users + u);
                pool.submit(() -> {
                    while (System.nanoTime() < end) {
                        String q = pick(random, examples);
                        String json = "{\"query\":\"" + q.replace("\\", "\\\\").replace("\"", "\\\"")
                                .replace("\n", "\\n") + "\"}";
                        HttpRequest req = HttpRequest.newBuilder(URI.create(url + "/api/query"))
                                .timeout(Duration.ofSeconds(60)).header("Content-Type", "application/json")
                                .POST(HttpRequest.BodyPublishers.ofString(json)).build();
                        long t0 = System.nanoTime();
                        int status;
                        try {
                            status = http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
                        } catch (Exception e) {
                            status = -1;
                        }
                        samples.add(new Sample(System.nanoTime() - t0, status));
                    }
                    return null;
                });
            }
        }
        double elapsed = (System.nanoTime() - started) / 1e9;
        long[] ms = samples.stream().mapToLong(s -> s.nanos() / 1_000_000).sorted().toArray();
        TreeMap<Integer, Integer> byStatus = new TreeMap<>();
        samples.forEach(s -> byStatus.merge(s.status(), 1, Integer::sum));
        int known = byStatus.getOrDefault(200, 0) + byStatus.getOrDefault(422, 0) + byStatus.getOrDefault(429, 0)
                + byStatus.getOrDefault(503, 0);
        System.out.printf(Locale.ROOT, "%5d  %8d  %6.1f  %8d  %8d  %8d  %8d  %4d  %4d  %4d  %4d  %5d%n", users,
                ms.length, ms.length / elapsed, pct(ms, 0.50), pct(ms, 0.95), pct(ms, 0.99),
                ms.length == 0 ? 0 : ms[ms.length - 1], byStatus.getOrDefault(200, 0),
                byStatus.getOrDefault(422, 0), byStatus.getOrDefault(429, 0), byStatus.getOrDefault(503, 0),
                ms.length - known);
    }

    static long pct(long[] sorted, double q) {
        if (sorted.length == 0) {
            return 0;
        }
        return sorted[Math.min(sorted.length - 1, (int) Math.ceil(q * sorted.length) - 1)];
    }
}
