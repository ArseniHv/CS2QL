package io.github.arsenihv.cs2ql.core;

import io.github.arsenihv.cs2ql.core.check.Analyzer;
import io.github.arsenihv.cs2ql.core.check.Catalog;
import io.github.arsenihv.cs2ql.core.check.CheckedQuery;
import io.github.arsenihv.cs2ql.core.parse.QueryParser;
import io.github.arsenihv.cs2ql.core.plan.Planner;
import io.github.arsenihv.cs2ql.core.sql.CompiledSql;
import io.github.arsenihv.cs2ql.core.sql.SqlGenerator;
import java.util.List;

/**
 * The compiler pipeline from docs/language.md ("Compiling to SQL"): text, parse tree, AST, semantic analysis,
 * logical plan, then PostgreSQL SQL with bind parameters. Each stage stops the pipeline when it finds errors.
 */
public final class Compiler {

    /** A compiled query, or the errors that stopped it. Warnings come either way. */
    public record Compilation(CheckedQuery query, CompiledSql sql, List<Diagnostic> errors, List<Diagnostic> warnings) {

        public boolean ok() {
            return errors.isEmpty();
        }
    }

    private Compiler() {
    }

    public static Compilation compile(String text, Catalog catalog) {
        QueryParser.Result parsed = QueryParser.parse(text);
        if (!parsed.errors().isEmpty()) {
            return new Compilation(null, null, parsed.errors(), List.of());
        }
        Analyzer.Analysis analysis = Analyzer.analyze(parsed.query(), catalog);
        if (!analysis.errors().isEmpty()) {
            return new Compilation(null, null, analysis.errors(), analysis.warnings());
        }
        Planner.Result planned = Planner.plan(analysis.query());
        if (!planned.errors().isEmpty()) {
            return new Compilation(analysis.query(), null, planned.errors(), analysis.warnings());
        }
        return new Compilation(analysis.query(), SqlGenerator.generate(planned.plan()), List.of(), analysis.warnings());
    }
}
