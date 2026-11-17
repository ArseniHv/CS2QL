package io.github.arsenihv.cs2ql.ingest.liquipedia;

import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Time-zone abbreviations as Liquipedia defines them in Commons {@code Module:Timezone/Data}, so "CST" means
 * China Standard Time (UTC+8) and "IST" India (UTC+5:30), exactly as on the wiki.
 */
public final class Timezones {

    public static final String MODULE_TITLE = "Module:Timezone/Data";

    private static final Pattern ENTRY = Pattern.compile("(?m)^\\s*(\\w+)\\s*=\\s*\\{(.*?)^\\s*\\},", Pattern.DOTALL);
    private static final Pattern OFFSET = Pattern.compile("offset\\s*=\\s*\\{\\s*(-?\\d+)\\s*,\\s*(-?\\d+)\\s*\\}");
    private static final Pattern ABBR = Pattern.compile("abbr\\s*=\\s*'([^']+)'");

    private final Map<String, ZoneOffset> offsets;

    private Timezones(Map<String, ZoneOffset> offsets) {
        this.offsets = Map.copyOf(offsets);
    }

    /** Parses the Lua data module. Entry keys and their {@code abbr} aliases both map to the offset. */
    public static Timezones parse(String luaModule) {
        Map<String, ZoneOffset> out = new HashMap<>();
        Matcher m = ENTRY.matcher(luaModule);
        while (m.find()) {
            Matcher off = OFFSET.matcher(m.group(2));
            if (!off.find()) {
                continue;
            }
            int hours = Integer.parseInt(off.group(1));
            int minutes = Integer.parseInt(off.group(2));
            if (hours < 0 && minutes > 0) {
                minutes = -minutes;  // {-3, 30} means UTC-3:30
            }
            ZoneOffset offset = ZoneOffset.ofHoursMinutes(hours, minutes);
            out.put(m.group(1), offset);
            Matcher abbr = ABBR.matcher(m.group(2));
            if (abbr.find()) {
                out.putIfAbsent(abbr.group(1), offset);
            }
        }
        if (out.isEmpty()) {
            throw new IllegalArgumentException("No time zones found in " + MODULE_TITLE);
        }
        return new Timezones(out);
    }

    public Optional<ZoneOffset> offset(String abbreviation) {
        return Optional.ofNullable(offsets.get(abbreviation));
    }

    public int size() {
        return offsets.size();
    }
}
