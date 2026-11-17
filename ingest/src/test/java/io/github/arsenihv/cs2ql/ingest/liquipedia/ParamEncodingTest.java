package io.github.arsenihv.cs2ql.ingest.liquipedia;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The Java client must hit the research client's cache, so encoding and keys must match Python byte for byte. */
class ParamEncodingTest {

    private static Map<String, String> withFormat(Map<String, String> params) {
        Map<String, String> all = new LinkedHashMap<>();
        all.put("format", "json");
        all.put("formatversion", "2");
        all.putAll(params);
        return all;
    }

    @Test
    void matchesPythonForAPlainQuery() {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("action", "query");
        p.put("list", "allpages");
        p.put("apprefix", "Intel Extreme Masters/2025");
        p.put("apnamespace", "0");
        p.put("aplimit", "50");
        String query = ParamEncoding.query(withFormat(p));
        // Values from Python: urllib.parse.urlencode(sorted(params.items())) and sha256(...)[:32]
        assertEquals("action=query&aplimit=50&apnamespace=0&apprefix=Intel+Extreme+Masters%2F2025"
                + "&format=json&formatversion=2&list=allpages", query);
        assertEquals("0ac8b173e5347a752e5aaee99c574806", ParamEncoding.cacheKey(LiquipediaClient.CS_API, query));
    }

    @Test
    void matchesPythonForUnicodeAndReservedCharacters() {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("action", "query");
        p.put("prop", "revisions");
        p.put("rvprop", "content");
        p.put("rvslots", "main");
        p.put("titles", "ESL/Challenger/2024/Jönköping|A~B*C (x)");
        String query = ParamEncoding.query(withFormat(p));
        assertEquals("action=query&format=json&formatversion=2&prop=revisions&rvprop=content&rvslots=main"
                + "&titles=ESL%2FChallenger%2F2024%2FJ%C3%B6nk%C3%B6ping%7CA~B%2AC+%28x%29", query);
        assertEquals("a82d9fd8d1637b334e221d27c1f0baa3", ParamEncoding.cacheKey(LiquipediaClient.CS_API, query));
    }

    @Test
    void otherWikisPrefixTheApiUrlBeforeHashing() {
        String q = "action=query";
        assertEquals(ParamEncoding.cacheKey(LiquipediaClient.CS_API, LiquipediaClient.COMMONS_API + "?" + q),
                ParamEncoding.cacheKey(LiquipediaClient.COMMONS_API, q));
    }
}
