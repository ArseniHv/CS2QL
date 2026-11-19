package io.github.arsenihv.cs2ql.core;

import io.github.arsenihv.cs2ql.core.check.Analyzer;
import io.github.arsenihv.cs2ql.core.check.Catalog;
import io.github.arsenihv.cs2ql.core.check.CheckedQuery;
import io.github.arsenihv.cs2ql.core.model.ScenarioModel;
import io.github.arsenihv.cs2ql.core.parse.QueryParser;
import io.github.arsenihv.cs2ql.core.plan.Planner;
import io.github.arsenihv.cs2ql.core.sql.CompiledSql;
import io.github.arsenihv.cs2ql.core.sql.SqlGenerator;
import java.util.List;

/**
 * The compiler pipeline from docs/language.md ("Compiling to SQL"): text, parse tree, AST, semantic analysis,
 * logical plan, then PostgreSQL SQL with bind parameters. Parsing and semantic analysis stop the pipeline when they
 * find errors. The baseline model is built alongside, so the per-row query computes the values it needs.
 */
public final class Compiler {

    /** A compiled query, or the errors that stopped it. Warnings come either way. */
    public record Compilation(CheckedQuery query, CompiledSql sql, ScenarioModel model, List<Diagnostic> errors,
                              List<Diagnostic> warnings) {

        public boolean ok() {
            return errors.isEmpty();
        }
    }

    private Compiler() {
    }

    public static Compilation compile(String text, Catalog catalog) {
        QueryParser.Result parsed = QueryParser.parse(text);
        if (!parsed.errors().isEmpty()) {
            return new Compilation(null, null, null, parsed.errors(), List.of());
        }
        Analyzer.Analysis analysis = Analyzer.analyze(parsed.query(), catalog);
        if (!analysis.errors().isEmpty()) {
            return new Compilation(null, null, null, analysis.errors(), analysis.warnings());
        }
        ScenarioModel model = ScenarioModel.of(analysis.query());
        CompiledSql sql = SqlGenerator.generate(Planner.plan(analysis.query(), model.inputs()));
        return new Compilation(analysis.query(), sql, model, List.of(), analysis.warnings());
    }
}
