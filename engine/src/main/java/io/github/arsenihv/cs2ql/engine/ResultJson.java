package io.github.arsenihv.cs2ql.engine;

import io.github.arsenihv.cs2ql.core.Diagnostic;
import io.github.arsenihv.cs2ql.core.plan.Plan.Param;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The Result JSON from docs/result-json.md. Fields come in the contract's order, and a value that doesn't apply is
 * null, never left out. Until Milestone 5, {@code ci} and {@code baseline} are null.
 */
public final class ResultJson {

    public static final String VERSION = "1";

    private static final JsonMapper JSON = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();

    private ResultJson() {
    }

    public static String write(Result r) {
        ObjectNode root = JSON.createObjectNode();
        root.put("cs2ql", VERSION);
        ObjectNode query = root.putObject("query");
        query.put("text", r.text());
        query.put("canonical", r.query() == null ? null : r.query().canonical());
        query.put("hash", r.query() == null ? null : r.query().hash());
        if (!r.ok()) {
            ArrayNode errors = root.putArray("errors");
            r.errors().forEach(e -> diagnostic(errors.addObject(), e, true));
            warnings(root, r.warnings());
            return JSON.writeValueAsString(root);
        }

        ObjectNode dataset = root.putObject("dataset");
        dataset.put("version", r.dataset().version());
        if (r.firstDate() == null) {
            dataset.putNull("date_range");
        } else {
            ObjectNode range = dataset.putObject("date_range");
            range.put("from", r.firstDate().toString());
            range.put("to", r.lastDate().toString());
        }
        ArrayNode sources = dataset.putArray("sources");
        for (Map<String, String> s : r.dataset().sources()) {
            ObjectNode src = sources.addObject();
            src.put("name", s.get("name"));
            src.put("licence", s.get("licence"));
        }
        root.put("grain", r.query().grain().word());
        root.put("rows_independent", r.query().rowsIndependent());
        ObjectNode measure = root.putObject("measure");
        measure.put("kind", r.query().measureKind().word());
        measure.put("text", r.query().measureText());

        counts(root.putObject("result"), r.totals(), r.stats());
        ArrayNode groups = root.putArray("groups");
        for (Result.Group g : r.groups()) {
            ObjectNode node = groups.addObject();
            if (g.key() == null) {
                node.putNull("key");
            } else {
                ObjectNode key = node.putObject("key");
                g.key().forEach((label, value) -> value(key, label, value));
            }
            counts(node, g.counts(), g.stats());
        }
        ArrayNode excluded = root.putArray("excluded");
        for (Result.Excluded e : r.excluded()) {
            ObjectNode node = excluded.addObject();
            node.put("reason", e.reason());
            node.put("rows", e.rows());
        }
        warnings(root, r.warnings());

        String hash = r.query().hash().substring("sha256:".length());
        String permalink = "/r/" + hash + "/" + r.dataset().version();
        ObjectNode evidence = root.putObject("evidence");
        evidence.put("sql", r.sql().text());
        ArrayNode params = evidence.putArray("params");
        for (Param p : r.sql().params()) {
            switch (p.value()) {
                case Integer i -> params.add(i);
                case LocalDate d -> params.add(d.toString());
                default -> params.add(p.value().toString());
            }
        }
        ObjectNode rows = evidence.putObject("rows");
        rows.put("count", r.totals().n());
        rows.put("url", permalink + "/rows");
        if (r.sql().rows() == null) {
            rows.putNull("sql");
        } else {
            rows.put("sql", r.sql().rows().text());
        }
        root.put("permalink", permalink);
        root.put("computed_at", r.computedAt().toString());
        return JSON.writeValueAsString(root);
    }

    private static void counts(ObjectNode node, Result.Counts c, Result.Stats stats) {
        node.put("n", c.n());
        if (c.k() == null) {
            node.putNull("k");
        } else {
            node.put("k", c.k());
        }
        node.put("rate", c.rate());
        node.put("mean", c.mean());
        Result.Ci ci = stats.ci();
        if (ci == null) {
            node.putNull("ci");
        } else {
            ObjectNode o = node.putObject("ci");
            o.put("level", new BigDecimal("0.95"));
            o.put("low", ci.low());
            o.put("high", ci.high());
            o.put("method", ci.method());
            if (ci.resamples() != null) {
                o.put("resamples", ci.resamples());
                o.put("seed", ci.seed());
            }
        }
        Result.Baseline b = stats.baseline();
        if (b == null) {
            node.putNull("baseline");
        } else {
            ObjectNode o = node.putObject("baseline");
            o.put("coin_flip", b.coinFlip());
            o.put("strength", b.strength());
            o.put("p_value", b.pValue());
            o.put("verdict", b.verdict());
        }
        if (stats.strata().isEmpty()) {
            node.putNull("strength_strata");
        } else {
            ArrayNode strata = node.putArray("strength_strata");
            for (Result.Stratum st : stats.strata()) {
                ObjectNode o = strata.addObject();
                ObjectNode gap = o.putObject("elo_gap");
                if (st.from() == null) {
                    gap.putNull("from");
                } else {
                    gap.put("from", st.from());
                }
                if (st.to() == null) {
                    gap.putNull("to");
                } else {
                    gap.put("to", st.to());
                }
                o.put("n", st.n());
                o.put("k", st.k());
                o.put("rate", st.rate());
                o.put("expected", st.expected());
            }
        }
    }

    private static void value(ObjectNode node, String field, Object value) {
        switch (value) {
            case null -> node.putNull(field);
            case Boolean b -> node.put(field, b);
            case Long l -> node.put(field, l);
            case Integer i -> node.put(field, i);
            default -> node.put(field, value.toString());
        }
    }

    /**
     * Compile-time diagnostics alone, for an editor that checks as the user types: {@code errors} and
     * {@code warnings} in the same shape as in the Result JSON.
     */
    public static String diagnostics(List<Diagnostic> errors, List<Diagnostic> warnings) {
        ObjectNode root = JSON.createObjectNode();
        root.put("cs2ql", VERSION);
        ArrayNode out = root.putArray("errors");
        errors.forEach(e -> diagnostic(out.addObject(), e, true));
        warnings(root, warnings);
        return JSON.writeValueAsString(root);
    }

    private static void warnings(ObjectNode root, List<Diagnostic> warnings) {
        ArrayNode out = root.putArray("warnings");
        warnings.forEach(w -> diagnostic(out.addObject(), w, false));
    }

    private static void diagnostic(ObjectNode node, Diagnostic d, boolean error) {
        node.put("code", d.code());
        node.put("message", d.message());
        node.put("hint", d.hint());
        if (d.span() == null) {
            node.putNull("line");
            node.putNull("column");
        } else {
            node.put("line", d.span().line());
            node.put("column", d.span().column());
        }
        if (error) {
            if (d.span() == null) {
                node.putNull("end_line");
                node.putNull("end_column");
            } else {
                node.put("end_line", d.span().endLine());
                node.put("end_column", d.span().endColumn());
            }
        }
    }
}
