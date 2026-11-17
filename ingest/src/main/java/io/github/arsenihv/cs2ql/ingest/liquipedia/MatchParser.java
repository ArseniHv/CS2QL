package io.github.arsenihv.cs2ql.ingest.liquipedia;

import io.github.arsenihv.cs2ql.ingest.liquipedia.RawMatch.MapSlot;
import io.github.arsenihv.cs2ql.ingest.liquipedia.RawMatch.Opponent;
import io.github.arsenihv.cs2ql.ingest.liquipedia.RawMatch.Status;
import io.github.arsenihv.cs2ql.ingest.liquipedia.Wikitext.Block;
import io.github.arsenihv.cs2ql.ingest.liquipedia.Wikitext.Template;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts every {{Match}} from a page. Matches inside a {{Matchlist}}, {{Bracket}} or {{SingleMatch}} get the
 * container's id plus their key ("R1M1", or "M3" for the third positional match). Matches outside any container
 * get the page title plus their position.
 */
public final class MatchParser {

    /** A List, not a Set: Set.of iteration order changes between JVM runs, and output order must not. */
    private static final List<String> CONTAINERS = List.of("Matchlist", "Bracket", "SingleMatch");
    private static final Set<String> FORFEITS = Set.of("W", "FF", "L", "DQ");
    private static final Pattern MAP_KEY = Pattern.compile("map(\\d+)");

    private MatchParser() {
    }

    /** Every match on the page, in document order. */
    public static List<RawMatch> parse(String page, String wikitext) {
        String text = Wikitext.stripComments(wikitext);
        List<Block> containers = new ArrayList<>();
        for (String container : CONTAINERS) {
            containers.addAll(Wikitext.blocks(text, "{{" + container, true));
        }
        containers.sort(Comparator.comparingInt(Block::start));
        List<RawMatch> out = new ArrayList<>();
        List<int[]> containerSpans = new ArrayList<>();
        int containerIndex = 0;
        for (Block block : containers) {
            containerIndex++;
            containerSpans.add(new int[] {block.start(), block.end()});
            Template t = Wikitext.parse(block.text());
            String id = t.named().getOrDefault("id", "").trim();
            if (id.isEmpty()) {
                id = page + "#" + containerIndex;
            }
            int positional = 0;
            for (String value : t.positional()) {
                if (Wikitext.isTemplate(value, "Match")) {
                    positional++;
                    out.add(match(page, id + "_M" + positional, value));
                }
            }
            for (Map.Entry<String, String> e : t.named().entrySet()) {
                if (Wikitext.isTemplate(e.getValue(), "Match")) {
                    out.add(match(page, id + "_" + e.getKey(), e.getValue()));
                }
            }
        }
        int loose = 0;
        for (Block block : Wikitext.blocks(text, "{{Match", true)) {
            boolean inside = containerSpans.stream().anyMatch(s -> block.start() > s[0] && block.end() <= s[1]);
            if (!inside) {
                loose++;
                out.add(match(page, page + "#loose" + loose, block.text()));
            }
        }
        return out;
    }

    static RawMatch match(String page, String matchId, String block) {
        Template t = Wikitext.parse(block);
        List<Opponent> opponents = new ArrayList<>();
        for (String key : List.of("opponent1", "opponent2")) {
            String value = t.getOrEmpty(key);
            if (value.startsWith("{{")) {
                opponents.add(opponent(Wikitext.parse(value)));
            }
        }
        List<MapSlot> maps = new ArrayList<>();
        for (Map.Entry<String, String> e : t.named().entrySet()) {
            Matcher m = MAP_KEY.matcher(e.getKey());
            if (m.matches() && Wikitext.isTemplate(e.getValue(), "Map")) {
                maps.add(mapSlot(Integer.parseInt(m.group(1)), Wikitext.parse(e.getValue())));
            }
        }
        maps.sort((a, b) -> Integer.compare(a.number(), b.number()));
        boolean finished = truthy(t.getOrEmpty("finished"));
        return new RawMatch(page, matchId, t.get("date"), finished, opponents, maps);
    }

    static Opponent opponent(Template t) {
        String code = "";
        for (String p : t.positional()) {
            code = p;
            break;
        }
        if (code.isEmpty()) {
            code = t.named().getOrDefault("template", t.named().getOrDefault("team", ""));
        }
        String score = t.getOrEmpty("score").toUpperCase(Locale.ROOT);
        return new Opponent(t.name(), code.trim().toLowerCase(Locale.ROOT), FORFEITS.contains(score) ? score : null);
    }

    /**
     * Liquipedia reads "true", "t", "yes", "y" and "1" as true. Editors also write typos such as "ture" (52 maps in
     * the first pull) or "trrue"; anything within two edits of "true" that starts with "t" counts as true too.
     */
    static boolean truthy(String value) {
        String v = value.trim().toLowerCase(Locale.ROOT);
        if (Set.of("true", "t", "yes", "y", "1").contains(v)) {
            return true;
        }
        return v.startsWith("t") && v.length() <= 6 && editDistance(v, "true") <= 2;
    }

    static int editDistance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] swap = prev;
            prev = cur;
            cur = swap;
        }
        return prev[b.length()];
    }

    static MapSlot mapSlot(int number, Template t) {
        String finished = t.getOrEmpty("finished").trim().toLowerCase(Locale.ROOT);
        Status status;
        if (truthy(finished)) {
            status = Status.PLAYED;
        } else if (finished.startsWith("skip")) {
            status = Status.SKIPPED;
        } else {
            status = Status.OTHER;
        }
        String name = t.getOrEmpty("map").replace("Dust II", "Dust2").trim();
        boolean forfeited = FORFEITS.contains(t.getOrEmpty("score1").toUpperCase(Locale.ROOT))
                || FORFEITS.contains(t.getOrEmpty("score2").toUpperCase(Locale.ROOT));
        Integer a = number(t, "score1");
        Integer b = number(t, "score2");
        if (!forfeited && (a == null || b == null)) {
            int[] r = rounds(t);
            a = r == null ? null : r[0];
            b = r == null ? null : r[1];
        }
        return new MapSlot(number, name, status, a, b, forfeited);
    }

    /** Rounds from halves and overtime halves: t1t + t1ct (+ o1t1t + o1t1ct + ...) for team 1, same for team 2. */
    static int[] rounds(Template t) {
        Integer t1t = number(t, "t1t");
        Integer t1ct = number(t, "t1ct");
        Integer t2t = number(t, "t2t");
        Integer t2ct = number(t, "t2ct");
        if (t1t == null || t1ct == null || t2t == null || t2ct == null) {
            return null;
        }
        int a = t1t + t1ct;
        int b = t2t + t2ct;
        for (int i = 1; i < 12; i++) {
            Integer o1t = number(t, "o" + i + "t1t");
            Integer o1ct = number(t, "o" + i + "t1ct");
            Integer o2t = number(t, "o" + i + "t2t");
            Integer o2ct = number(t, "o" + i + "t2ct");
            if (o1t == null && o1ct == null && o2t == null && o2ct == null) {
                break;
            }
            a += nz(o1t) + nz(o1ct);
            b += nz(o2t) + nz(o2ct);
        }
        return new int[] {a, b};
    }

    private static Integer number(Template t, String key) {
        String v = t.get(key);
        if (v == null || v.isEmpty()) {
            return null;
        }
        for (int i = 0; i < v.length(); i++) {
            if (!Character.isDigit(v.charAt(i))) {
                return null;
            }
        }
        return v.length() > 4 ? null : Integer.parseInt(v);
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }
}
