package io.github.arsenihv.cs2ql.ingest.liquipedia;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Resolves team codes ("tl") to the team's page ("Team Liquid") and its name at a date, by asking Liquipedia to
 * render {{Team|code|date}}. The link target is the identity; the display text is the name then.
 *
 * <p>Results are cached per code and date in a JSON file shared with the research script. Each code is resolved at
 * the first and last date it's used. If both point to the same page, that page holds for every date in between.
 * Otherwise the code is resolved at every date it's used.
 */
public final class TeamResolver {

    /** A team as of one date. */
    public record Team(String page, String name) {
    }

    private static final int BATCH = 300;
    private static final Pattern TEXT = Pattern.compile("team-template-text\">\\[\\[([^|\\]]+)\\|([^\\]]+)]]");
    private static final Pattern PART = Pattern.compile("link=([^|\\]]+)");
    private static final Pattern SAFE_CODE = Pattern.compile("[\\p{L}\\p{N} ._'&!?+()\\-]+");
    private static final Pattern MARKER = Pattern.compile("@@(\\d+)@@");

    private final LiquipediaClient client;
    private final Path cacheFile;
    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<String, Team> cache = new TreeMap<>();
    private final Map<String, Boolean> missing = new TreeMap<>();
    private final Map<String, TreeSet<LocalDate>> uses = new TreeMap<>();  // sorted: same batches every run
    private final Map<String, Team> constant = new HashMap<>();

    public TeamResolver(LiquipediaClient client, Path cacheFile) {
        this.client = client;
        this.cacheFile = cacheFile;
        load();
    }

    /** Codes that can go into an expansion: no braces, pipes, markup or comment markers. */
    public static boolean usableCode(String code) {
        return code != null && !code.isEmpty() && !code.equals("tbd") && !code.equals("bye")
                && SAFE_CODE.matcher(code).matches();
    }

    /** Records that {@code code} is used on {@code date}. Call for every use, then {@link #resolveAll()}. */
    public void use(String code, LocalDate date) {
        uses.computeIfAbsent(code, k -> new TreeSet<>()).add(date);
    }

    /** Resolves every recorded use, expanding only pairs that aren't cached. */
    public void resolveAll() {
        LinkedHashSet<String> needed = new LinkedHashSet<>();
        for (Map.Entry<String, TreeSet<LocalDate>> e : uses.entrySet()) {
            for (LocalDate d : List.of(e.getValue().first(), e.getValue().last())) {
                addIfUnknown(needed, key(e.getKey(), d));
            }
        }
        expand(new ArrayList<>(needed));
        LinkedHashSet<String> perDate = new LinkedHashSet<>();
        for (Map.Entry<String, TreeSet<LocalDate>> e : uses.entrySet()) {
            Team first = cache.get(key(e.getKey(), e.getValue().first()));
            Team last = cache.get(key(e.getKey(), e.getValue().last()));
            if (first != null && last != null && first.page().equals(last.page())) {
                constant.put(e.getKey(), last);
            } else {
                for (LocalDate d : e.getValue()) {
                    addIfUnknown(perDate, key(e.getKey(), d));
                }
            }
        }
        expand(new ArrayList<>(perDate));
        save();
    }

    /** The team a code meant on a date, if it resolves. */
    public Optional<Team> resolve(String code, LocalDate date) {
        Team c = constant.get(code);
        if (c != null) {
            return Optional.of(c);
        }
        return Optional.ofNullable(cache.get(key(code, date)));
    }

    /** Every team page title a resolved expansion points to, sorted. */
    public SortedSet<String> pages() {
        SortedSet<String> out = new TreeSet<>();
        cache.values().forEach(t -> out.add(t.page()));
        return out;
    }

    /** Codes whose page differs between dates, resolved per date. */
    public int codesResolvedPerDate() {
        return uses.size() - constant.size();
    }

    private void addIfUnknown(LinkedHashSet<String> pending, String key) {
        if (!cache.containsKey(key) && !missing.containsKey(key)) {
            pending.add(key);
        }
    }

    private static String key(String code, LocalDate date) {
        return code + "|" + date;
    }

    private void expand(List<String> keys) {
        for (int i = 0; i < keys.size(); i += BATCH) {
            List<String> chunk = keys.subList(i, Math.min(i + BATCH, keys.size()));
            StringBuilder text = new StringBuilder();
            for (int j = 0; j < chunk.size(); j++) {
                String[] parts = chunk.get(j).split("\\|", 2);
                text.append("@@").append(j).append("@@{{Team|").append(parts[0]).append('|').append(parts[1])
                        .append("}}\n");
            }
            Map<String, String> params = new LinkedHashMap<>();
            params.put("action", "expandtemplates");
            params.put("text", text.toString().strip());
            params.put("prop", "wikitext");
            String rendered = client.request(LiquipediaClient.CS_API, params, true)
                    .path("expandtemplates").path("wikitext").asString();
            Matcher m = MARKER.matcher(rendered);
            List<int[]> marks = new ArrayList<>();
            while (m.find()) {
                marks.add(new int[] {Integer.parseInt(m.group(1)), m.start(), m.end()});
            }
            for (int k = 0; k < marks.size(); k++) {
                int end = k + 1 < marks.size() ? marks.get(k + 1)[1] : rendered.length();
                String html = rendered.substring(marks.get(k)[2], end);
                String key = chunk.get(marks.get(k)[0]);
                Matcher t = TEXT.matcher(html);
                Matcher p = PART.matcher(html);
                if (t.find()) {
                    cache.put(key, new Team(t.group(1).trim(), t.group(2).trim()));
                } else if (!html.contains("Missing template") && p.find()) {
                    cache.put(key, new Team(p.group(1).trim(), p.group(1).trim()));
                } else {
                    missing.put(key, true);
                }
            }
        }
    }

    private void load() {
        if (!Files.exists(cacheFile)) {
            return;
        }
        try {
            JsonNode root = json.readTree(Files.readString(cacheFile, StandardCharsets.UTF_8));
            for (Map.Entry<String, JsonNode> e : root.properties()) {
                JsonNode v = e.getValue();
                if (v.isArray() && v.size() == 2) {
                    cache.put(e.getKey(), new Team(v.get(0).asString(), v.get(1).asString()));
                } else {
                    missing.put(e.getKey(), true);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void save() {
        ObjectNode root = json.createObjectNode();
        Map<String, Object> all = new TreeMap<>();
        all.putAll(cache);
        missing.keySet().forEach(k -> all.putIfAbsent(k, null));
        for (Map.Entry<String, Object> e : all.entrySet()) {
            if (e.getValue() instanceof Team t) {
                ArrayNode pair = root.putArray(e.getKey());
                pair.add(t.page());
                pair.add(t.name());
            } else {
                root.putNull(e.getKey());
            }
        }
        try {
            Files.createDirectories(cacheFile.getParent());
            Files.writeString(cacheFile, json.writeValueAsString(root), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
