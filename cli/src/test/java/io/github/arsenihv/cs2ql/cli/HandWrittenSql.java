package io.github.arsenihv.cs2ql.cli;



import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Runs the hand-written SQL of docs/examples.md, the way research/m1/run_examples.py does. */
final class HandWrittenSql {

    static final Path ROOT = Path.of(System.getProperty("cs2ql.root", ".."));

    private HandWrittenSql() {
    }

    /** Example id to {sql, params}. */
    static Map<String, String[]> examples() throws IOException {
        String markdown = Files.readString(ROOT.resolve("docs").resolve("examples.md"), StandardCharsets.UTF_8);
        Map<String, String[]> out = new LinkedHashMap<>();
        Matcher m = Pattern.compile("(?ms)^### (Q\\d\\d): .*?$(.*?)(?=^### |^---|\\z)").matcher(markdown);
        while (m.find()) {
            Matcher query = Pattern.compile("(?s)```cs2ql\\n(.*?)```").matcher(m.group(2));
            Matcher sql = Pattern.compile("(?s)```sql\\n(.*?)```").matcher(m.group(2));
            Matcher params = Pattern.compile("(?m)^Params: (.*)$").matcher(m.group(2));
            if (query.find() && sql.find() && params.find()) {
                out.put(m.group(1), new String[] {query.group(1).strip(), sql.group(1).strip().replaceAll(";$", ""),
                        params.group(1).strip()});
            }
        }
        return out;
    }

    /** Each result row as column label to text. */
    static List<Map<String, String>> run(Connection c, String schema, String sql, String params) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("SET search_path TO " + schema);
            List<String> values = renderParams(c, params);
            s.execute("PREPARE q AS " + sql);
            List<Map<String, String>> rows = new ArrayList<>();
            try (ResultSet rs = s.executeQuery(values.isEmpty() ? "EXECUTE q" : "EXECUTE q(" + String.join(", ", values) + ")")) {
                ResultSetMetaData md = rs.getMetaData();
                while (rs.next()) {
                    Map<String, String> r = new LinkedHashMap<>();
                    for (int i = 1; i <= md.getColumnCount(); i++) {
                        r.put(md.getColumnLabel(i), rs.getString(i));
                    }
                    rows.add(r);
                }
            }
            s.execute("DEALLOCATE q");
            s.execute("RESET search_path");
            return rows;
        }
    }

    private static List<String> renderParams(Connection c, String raw) throws SQLException {
        List<String> out = new ArrayList<>();
        String text = raw.replace("`", "");
        if (text.equals("none")) {
            return out;
        }
        Matcher t = Pattern.compile("team\\([^)]*\\)|'[^']*'|[^,\\s]+").matcher(text);
        while (t.find()) {
            String token = t.group();
            if (token.startsWith("team(")) {
                try (PreparedStatement ps = c.prepareStatement("SELECT id FROM teams WHERE name = ?")) {
                    ps.setString(1, token.substring(5, token.length() - 1));
                    try (ResultSet rs = ps.executeQuery()) {
                        assertTrue(rs.next(), "unknown team " + token);
                        out.add(String.valueOf(rs.getInt(1)));
                    }
                }
            } else if (token.matches("\\d{4}-\\d{2}-\\d{2}")) {
                out.add("'" + token + "'");
            } else {
                out.add(token);
            }
        }
        return out;
    }
}
