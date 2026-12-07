package io.github.arsenihv.cs2ql.core.check;

import io.github.arsenihv.cs2ql.core.check.Values.TeamRef;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * A catalog held in memory. Lookups are case-insensitive. A canonical name wins over an alias, and an alias that
 * belongs to several teams is ambiguous rather than guessed. Unknown names get up to three "did you mean"
 * suggestions by edit distance.
 */
public final class SimpleCatalog implements Catalog {

    /** A team with its canonical name and any other names it's known by (codes, display names, old names). */
    public record Team(int id, String name, List<String> aliases) {
    }

    private static final int SUGGESTIONS = 3;

    private final String version;
    private final Set<String> capabilities;
    private final String strength;
    private final List<Team> teams;
    private final SortedMap<String, List<TeamRef>> byName = new TreeMap<>();
    private final SortedMap<String, List<TeamRef>> byAlias = new TreeMap<>();
    private final SortedMap<String, String> maps = new TreeMap<>();
    private final SortedMap<String, String> tiers = new TreeMap<>();

    public SimpleCatalog(String version, Collection<String> capabilities, String strength, Collection<Team> teams,
                         Collection<String> maps, Collection<String> tiers) {
        this.version = version;
        this.capabilities = new TreeSet<>(capabilities);
        this.strength = strength;
        this.teams = List.copyOf(teams);
        for (Team t : teams) {
            TeamRef ref = new TeamRef(t.id(), t.name());
            add(byName, t.name(), ref);
            for (String alias : t.aliases()) {
                add(byAlias, alias, ref);
            }
        }
        for (String m : maps) {
            this.maps.put(mapKey(m), m);
        }
        for (String t : tiers) {
            this.tiers.put(t.toLowerCase(Locale.ROOT), t);
        }
    }

    /** Every team with its aliases, in the order given (for search and suggestions, not for name resolution). */
    public List<Team> teams() {
        return teams;
    }

    private static void add(Map<String, List<TeamRef>> index, String key, TeamRef ref) {
        List<TeamRef> refs = index.computeIfAbsent(key.toLowerCase(Locale.ROOT), k -> new ArrayList<>());
        if (!refs.contains(ref)) {
            refs.add(ref);
        }
    }

    @Override
    public String version() {
        return version;
    }

    @Override
    public boolean has(String capability) {
        return capability.equals("results") || capabilities.contains(capability);
    }

    @Override
    public String strength() {
        return strength;
    }

    @Override
    public TeamLookup team(String text) {
        String key = text.toLowerCase(Locale.ROOT);
        List<TeamRef> named = byName.getOrDefault(key, List.of());
        if (named.size() == 1) {
            return new TeamLookup.Found(named.get(0));
        }
        List<TeamRef> found = new ArrayList<>(named);
        for (TeamRef r : byAlias.getOrDefault(key, List.of())) {
            if (!found.contains(r)) {
                found.add(r);
            }
        }
        if (found.size() == 1) {
            return new TeamLookup.Found(found.get(0));
        }
        if (found.size() > 1) {
            found.sort(Comparator.comparing(TeamRef::name).thenComparingInt(TeamRef::id));
            return new TeamLookup.Ambiguous(List.copyOf(found));
        }
        return new TeamLookup.Unknown(suggest(key));
    }

    private List<String> suggest(String key) {
        int limit = Math.max(1, Math.min(3, key.length() / 3));
        record Candidate(int distance, String name) {
        }
        TreeSet<Candidate> candidates = new TreeSet<>(Comparator.comparingInt(Candidate::distance)
                .thenComparing(Candidate::name));
        for (Map<String, List<TeamRef>> index : List.of(byName, byAlias)) {
            for (Map.Entry<String, List<TeamRef>> e : index.entrySet()) {
                if (Math.abs(e.getKey().length() - key.length()) > limit) {
                    continue;
                }
                int d = editDistance(key, e.getKey());
                if (d <= limit) {
                    for (TeamRef r : e.getValue()) {
                        candidates.add(new Candidate(d, r.name()));
                    }
                }
            }
        }
        List<String> out = new ArrayList<>();
        for (Candidate c : candidates) {
            if (!out.contains(c.name())) {
                out.add(c.name());
            }
            if (out.size() == SUGGESTIONS) {
                break;
            }
        }
        return out;
    }

    @Override
    public String map(String text) {
        return maps.get(mapKey(text));
    }

    @Override
    public List<String> maps() {
        return maps.values().stream().sorted().toList();
    }

    @Override
    public String tier(String text) {
        return tiers.get(text.toLowerCase(Locale.ROOT));
    }

    @Override
    public List<String> tiers() {
        return tiers.values().stream().sorted().toList();
    }

    /** "Dust II", "dust 2" and "Dust2" are the same map. */
    private static String mapKey(String name) {
        String k = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        return k.equals("dustii") ? "dust2" : k;
    }

    /** Levenshtein distance. */
    public static int editDistance(String a, String b) {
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
}
