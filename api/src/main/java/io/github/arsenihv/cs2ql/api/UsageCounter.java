package io.github.arsenihv.cs2ql.api;

import io.github.arsenihv.cs2ql.engine.Result;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Privacy-respecting usage counts (docs/api.md, "Usage counts"). Per day it stores how many queries and permalink
 * views there were, by dataset version and query hash, and roughly how many distinct visitors.
 *
 * <p>A visitor is an HMAC of the client address and user agent under a random salt that lives only in memory and
 * changes at midnight UTC. Only the count reaches the database. Yesterday's hashes are dropped with the salt, so
 * nobody, the author included, can link visits across days or recover an address. A restart picks a new salt, so
 * a visitor seen before and after a restart on the same day counts twice: the visitor count is an upper bound.
 *
 * <p>Counting never fails a request. A database error is logged and the count is lost.
 */
@Component
public class UsageCounter {

    private static final Logger LOG = LoggerFactory.getLogger(UsageCounter.class);
    /** Beyond this many visitors in one day, new ones aren't remembered, so memory stays bounded. */
    static final int MAX_VISITORS_PER_DAY = 200_000;

    private final DataSource dataSource;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private LocalDate day;
    private Mac mac;
    private Set<String> seen = ConcurrentHashMap.newKeySet();

    public UsageCounter(DataSource dataSource, Clock clock) {
        this.dataSource = dataSource;
        this.clock = clock;
    }

    /** Counts one query run ({@code "query"}) or permalink view ({@code "permalink"}) for this client. */
    public void record(String kind, Result result, String address, String userAgent) {
        try {
            LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
            boolean newVisitor = visitor(today, address, userAgent);
            String hash = result.ok() ? result.query().hash().substring("sha256:".length()) : "";
            try (Connection c = dataSource.getConnection()) {
                try (PreparedStatement ps = c.prepareStatement("""
                        INSERT INTO cs2ql_app.usage_daily (day, kind, dataset, query_hash, ok, n)
                        VALUES (?, ?, ?, ?, ?, 1)
                        ON CONFLICT (day, kind, dataset, query_hash, ok)
                        DO UPDATE SET n = cs2ql_app.usage_daily.n + 1""")) {
                    ps.setDate(1, Date.valueOf(today));
                    ps.setString(2, kind);
                    ps.setString(3, result.dataset().version());
                    ps.setString(4, hash);
                    ps.setBoolean(5, result.ok());
                    ps.executeUpdate();
                }
                if (newVisitor) {
                    try (PreparedStatement ps = c.prepareStatement("""
                            INSERT INTO cs2ql_app.visitors_daily (day, visitors) VALUES (?, 1)
                            ON CONFLICT (day) DO UPDATE SET visitors = cs2ql_app.visitors_daily.visitors + 1""")) {
                        ps.setDate(1, Date.valueOf(today));
                        ps.executeUpdate();
                    }
                }
            }
        } catch (SQLException | RuntimeException e) {
            LOG.warn("Usage count lost: {}", e.toString());
        }
    }

    /** True the first time this client is seen today. */
    private synchronized boolean visitor(LocalDate today, String address, String userAgent) {
        if (!today.equals(day)) {
            day = today;
            seen = ConcurrentHashMap.newKeySet();
            byte[] salt = new byte[32];
            random.nextBytes(salt);
            try {
                mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(salt, "HmacSHA256"));
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException("HmacSHA256 is missing from this JVM", e);
            }
        }
        if (seen.size() >= MAX_VISITORS_PER_DAY) {
            return false;
        }
        String client = (address == null ? "" : address) + "\n" + (userAgent == null ? "" : userAgent);
        return seen.add(HexFormat.of().formatHex(mac.doFinal(client.getBytes(StandardCharsets.UTF_8))));
    }
}
