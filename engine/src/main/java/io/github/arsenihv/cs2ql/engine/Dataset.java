package io.github.arsenihv.cs2ql.engine;

import io.github.arsenihv.cs2ql.core.check.SimpleCatalog;
import io.github.arsenihv.cs2ql.db.DatasetVersions;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A loaded dataset version: one PostgreSQL schema, its capabilities and sources, and the catalog the compiler
 * resolves names against.
 */
public record Dataset(String version, SimpleCatalog catalog, Map<Integer, String> teamNames,
                      List<Map<String, String>> sources, LocalDate coverageFrom, LocalDate coverageTo) {

    /** Dataset schemas are a source prefix plus 12 hex digits of the content hash, e.g. lp_9ca9818f5795. */
    private static final Pattern SCHEMA = Pattern.compile("[a-z0-9]+_[0-9a-f]{12}");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Every dataset version in the database, oldest first ({@link DatasetVersions#list}). */
    public static List<DatasetVersions.Version> list(Connection c) throws SQLException {
        return DatasetVersions.list(c);
    }

    /** The default version for new queries ({@link DatasetVersions#defaultVersion}). */
    public static String defaultVersion(List<DatasetVersions.Version> versions) {
        return DatasetVersions.defaultVersion(versions);
    }

    /** Reads a version's metadata and names. {@code version} must come from {@link #list}. */
    public static Dataset load(Connection c, String version) throws SQLException {
        if (!SCHEMA.matcher(version).matches()) {
            throw new IllegalArgumentException("Not a dataset version: " + version);
        }
        JsonNode capabilities;
        JsonNode sources;
        try (Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT capabilities::text, sources::text FROM " + version + ".dataset_versions")) {
            if (!rs.next()) {
                throw new SQLException("Schema " + version + " has no dataset_versions row");
            }
            capabilities = JSON.readTree(rs.getString(1));
            sources = JSON.readTree(rs.getString(2));
        }
        List<String> declared = new ArrayList<>();
        for (Map.Entry<String, JsonNode> e : capabilities.properties()) {
            if (e.getValue().isBoolean() && e.getValue().asBoolean()) {
                declared.add(e.getKey());
            }
        }
        JsonNode strengthNode = capabilities.get("strength");
        String strength = strengthNode == null || strengthNode.isNull() ? null : strengthNode.asString();
        JsonNode coverage = capabilities.get("coverage");
        LocalDate from = coverage == null ? null : LocalDate.parse(coverage.get("from").asString());
        LocalDate to = coverage == null ? null : LocalDate.parse(coverage.get("to").asString());

        Map<Integer, String> names = new TreeMap<>();
        Map<Integer, List<String>> aliases = new TreeMap<>();
        try (Statement s = c.createStatement()) {
            try (ResultSet rs = s.executeQuery("SELECT id, name FROM " + version + ".teams ORDER BY id")) {
                while (rs.next()) {
                    names.put(rs.getInt(1), rs.getString(2));
                }
            }
            try (ResultSet rs = s.executeQuery("SELECT team_id, alias FROM " + version + ".team_aliases ORDER BY 1, 2")) {
                while (rs.next()) {
                    aliases.computeIfAbsent(rs.getInt(1), k -> new ArrayList<>()).add(rs.getString(2));
                }
            }
        }
        List<SimpleCatalog.Team> teams = new ArrayList<>();
        names.forEach((id, name) -> teams.add(new SimpleCatalog.Team(id, name, aliases.getOrDefault(id, List.of()))));
        List<String> maps = strings(c, "SELECT DISTINCT map_name FROM " + version + ".maps ORDER BY 1");
        List<String> tiers = strings(c, "SELECT DISTINCT tier FROM " + version + ".events WHERE tier IS NOT NULL ORDER BY 1");

        List<Map<String, String>> sourceList = new ArrayList<>();
        for (JsonNode src : sources) {
            Map<String, String> m = new LinkedHashMap<>();
            m.put("name", text(src, "name"));
            String licence = text(src, "licence");
            m.put("licence", licence != null ? licence : text(src, "use"));
            sourceList.add(m);
        }
        SimpleCatalog catalog = new SimpleCatalog(version, declared, strength, teams, maps, tiers);
        return new Dataset(version, catalog, names, List.copyOf(sourceList), from, to);
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asString();
    }

    private static List<String> strings(Connection c, String sql) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }
}
