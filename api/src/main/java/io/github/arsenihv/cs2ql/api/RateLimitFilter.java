package io.github.arsenihv.cs2ql.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Per-client token buckets in memory: one for anything that may run a query (run, permalinks, rows) and a larger
 * one for compile-only checks, which the editor sends as the user types. One instance, so in-memory is enough;
 * clients are told when to retry. The client is the remote address, which behind the reverse proxy is the
 * forwarded one (server.forward-headers-strategy in application.properties).
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    /** A bucket refilled at {@code perMinute} tokens a minute, holding at most {@code burst}. */
    static final class Bucket {
        private final double perMilli;
        private final double burst;
        private double tokens;
        private long last;

        Bucket(int perMinute, int burst, long now) {
            this.perMilli = perMinute / 60_000.0;
            this.burst = burst;
            this.tokens = burst;
            this.last = now;
        }

        /** Takes a token, or returns how many seconds until one is free. */
        synchronized long take(long now) {
            tokens = Math.min(burst, tokens + (now - last) * perMilli);
            last = now;
            if (tokens >= 1) {
                tokens -= 1;
                return 0;
            }
            return (long) Math.ceil((1 - tokens) / perMilli / 1000);
        }

        synchronized long last() {
            return last;
        }
    }

    private final Clock clock;
    private final int queriesPerMinute;
    private final int queryBurst;
    private final int checksPerMinute;
    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();
    private long lastSweep;

    public RateLimitFilter(Clock clock,
                           @Value("${cs2ql.rate.queries-per-minute:30}") int queriesPerMinute,
                           @Value("${cs2ql.rate.query-burst:10}") int queryBurst,
                           @Value("${cs2ql.rate.checks-per-minute:120}") int checksPerMinute) {
        this.clock = clock;
        this.queriesPerMinute = queriesPerMinute;
        this.queryBurst = queryBurst;
        this.checksPerMinute = checksPerMinute;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !(path.startsWith("/api/query") || path.startsWith("/api/r/") || path.startsWith("/api/check")
                || path.startsWith("/api/teams"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long now = clock.millis();
        sweep(now);
        // Team search is as cheap as a check and as frequent while typing, so it shares the checks' bucket.
        boolean check = request.getRequestURI().startsWith("/api/check") || request.getRequestURI().startsWith("/api/teams");
        String key = (check ? "c:" : "q:") + request.getRemoteAddr();
        Bucket bucket = buckets.computeIfAbsent(key, k -> check ? new Bucket(checksPerMinute, checksPerMinute, now)
                : new Bucket(queriesPerMinute, queryBurst, now));
        long wait = bucket.take(now);
        if (wait > 0) {
            response.setStatus(429);
            response.setHeader("Retry-After", String.valueOf(wait));
            response.setContentType("application/json");
            response.getOutputStream().write(("{\"error\":{\"code\":\"rate_limited\",\"message\":\"Too many queries. "
                    + "Try again in " + wait + " s.\"}}").getBytes(StandardCharsets.UTF_8));
            return;
        }
        chain.doFilter(request, response);
    }

    /** Forgets clients idle for ten minutes, at most once a minute, so the map can't grow without bound. */
    private synchronized void sweep(long now) {
        if (now - lastSweep < 60_000) {
            return;
        }
        lastSweep = now;
        for (Iterator<Bucket> it = buckets.values().iterator(); it.hasNext(); ) {
            if (now - it.next().last() > 600_000) {
                it.remove();
            }
        }
    }
}
