package io.github.arsenihv.cs2ql.ingest.liquipedia;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.StringJoiner;
import java.util.TreeMap;

/**
 * Encodes API parameters exactly like Python's {@code urllib.parse.urlencode(sorted(params.items()))}, so the Java
 * client and the research client share one response cache.
 *
 * <p>Unreserved characters ({@code A-Z a-z 0-9 _ . - ~}) stay as they are, a space becomes {@code +}, and every
 * other byte of the UTF-8 encoding becomes {@code %XX} with upper-case hex.
 */
public final class ParamEncoding {

    private ParamEncoding() {
    }

    /** Query string with keys sorted, as the research client builds it. */
    public static String query(Map<String, String> params) {
        StringJoiner out = new StringJoiner("&");
        for (Map.Entry<String, String> e : new TreeMap<>(params).entrySet()) {
            out.add(encode(e.getKey()) + "=" + encode(e.getValue()));
        }
        return out.toString();
    }

    static String encode(String value) {
        StringBuilder out = new StringBuilder();
        for (byte b : value.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xff;
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '.' || c == '-' || c == '~') {
                out.append((char) c);
            } else if (c == ' ') {
                out.append('+');
            } else {
                out.append('%').append(Character.toUpperCase(Character.forDigit(c >> 4, 16)))
                        .append(Character.toUpperCase(Character.forDigit(c & 0xf, 16)));
            }
        }
        return out.toString();
    }

    /**
     * Cache file name for a request: the first 32 hex digits of SHA-256 over the query, prefixed with the API URL
     * for any wiki other than Counter-Strike (the research client's rule).
     */
    public static String cacheKey(String api, String query) {
        String key = api.equals(LiquipediaClient.CS_API) ? query : api + "?" + query;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 32);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }
}
