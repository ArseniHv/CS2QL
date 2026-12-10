package io.github.arsenihv.cs2ql.core.parse;

import io.github.arsenihv.cs2ql.core.Diagnostic;
import io.github.arsenihv.cs2ql.core.OutOfScope;
import io.github.arsenihv.cs2ql.core.Span;
import io.github.arsenihv.cs2ql.core.ast.Query;
import io.github.arsenihv.cs2ql.core.grammar.CS2QLLexer;
import io.github.arsenihv.cs2ql.core.grammar.CS2QLParser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.Parser;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.Recognizer;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.Vocabulary;
import org.antlr.v4.runtime.misc.IntervalSet;

/** Text to AST. Syntax errors are E001 with the position and what was expected there. */
public final class QueryParser {

    /** Either a query or the syntax errors; never both. */
    public record Result(Query query, List<Diagnostic> errors) {
    }

    private static final int MAX_EXPECTED = 12;
    private static final List<Integer> VALUE_START = List.of(CS2QLParser.NAME, CS2QLParser.SERIES, CS2QLParser.MAPS,
            CS2QLParser.BO1, CS2QLParser.BO3, CS2QLParser.BO5, CS2QLParser.WINNER, CS2QLParser.LOSER,
            CS2QLParser.STRONGER, CS2QLParser.WEAKER, CS2QLParser.PICKER, CS2QLParser.INTEGER, CS2QLParser.DATE,
            CS2QLParser.SCORE, CS2QLParser.STRING, CS2QLParser.TRUE, CS2QLParser.FALSE, CS2QLParser.MAP,
            CS2QLParser.VETO, CS2QLParser.LBRACE, CS2QLParser.LPAREN);

    private QueryParser() {
    }

    public static Result parse(String text) {
        Errors errors = new Errors();
        CS2QLLexer lexer = new CS2QLLexer(CharStreams.fromString(text));
        lexer.removeErrorListeners();
        lexer.addErrorListener(errors);
        CS2QLParser parser = new CS2QLParser(new CommonTokenStream(lexer));
        parser.removeErrorListeners();
        parser.addErrorListener(errors);
        CS2QLParser.QueryContext tree = parser.query();
        if (!errors.found.isEmpty()) {
            return new Result(null, List.copyOf(errors.found.values()));
        }
        AstBuilder builder = new AstBuilder();
        Query query = builder.query(tree);
        if (!builder.errors().isEmpty()) {
            return new Result(null, builder.errors());
        }
        return new Result(query, List.of());
    }

    /** Collects syntax errors, one per position, in the order ANTLR reports them. */
    private static final class Errors extends BaseErrorListener {

        private final Map<String, Diagnostic> found = new LinkedHashMap<>();

        @Override
        public void syntaxError(Recognizer<?, ?> recognizer, Object offendingSymbol, int line, int charPositionInLine,
                                String msg, RecognitionException e) {
            String what;
            int length = 1;
            if (offendingSymbol instanceof Token t) {
                if (t.getType() == Token.EOF) {
                    what = "the end of the query";
                } else {
                    what = "`" + t.getText() + "`";
                    length = Math.max(1, t.getText().length());
                }
            } else {
                what = "input (" + msg + ")";
            }
            Span span = new Span(line, charPositionInLine + 1, line, charPositionInLine + 1 + length);
            String hint = null;
            if (recognizer instanceof Parser p) {
                IntervalSet expected = e != null ? e.getExpectedTokens() : p.getExpectedTokens();
                hint = offendingSymbol instanceof Token t ? outOfScope(t, expected, previous(p, t)) : null;
                if (hint == null) {
                    hint = describe(expected, p.getVocabulary());
                }
            }
            found.putIfAbsent(span.toString(), new Diagnostic("E001", "Syntax error: unexpected " + what + ".", hint, span));
        }

        /**
         * A hint for something the language doesn't have, in place of the list of expected tokens: arithmetic, a
         * second measure, or a word such as {@code order} or {@code top}. Null when the token isn't one of those.
         */
        private static String outOfScope(Token t, IntervalSet expected, Token previous) {
            String text = t.getText();
            if (text == null) {
                return null;
            }
            if (t.getType() == CS2QLParser.POV) {
                return OutOfScope.POV_FIRST;
            }
            // `teams contains Vitality`: contains takes quoted text, and team membership is `"Vitality" in teams`.
            if (previous != null && previous.getType() == CS2QLParser.CONTAINS && t.getType() != CS2QLParser.STRING) {
                return OutOfScope.TEAM_IN_TEAMS;
            }
            if (List.of("-", "+", "*", "/").contains(text)) {
                return OutOfScope.ARITHMETIC;
            }
            // A comma where the query could end or take `group by`, but no longer `measure`: a second measure.
            if (t.getType() == CS2QLParser.COMMA && expected != null && expected.contains(CS2QLParser.GROUP)
                    && !expected.contains(CS2QLParser.MEASURE)) {
                return OutOfScope.TWO_MEASURES;
            }
            return t.getType() == CS2QLParser.NAME ? OutOfScope.hint(text) : null;
        }

        /** The token before {@code t} on the default channel, or null at the start. */
        private static Token previous(Parser p, Token t) {
            org.antlr.v4.runtime.TokenStream tokens = p.getInputStream();
            for (int i = t.getTokenIndex() - 1; i >= 0; i--) {
                Token candidate = tokens.get(i);
                if (candidate.getChannel() == Token.DEFAULT_CHANNEL) {
                    return candidate;
                }
            }
            return null;
        }

        private static String describe(IntervalSet expected, Vocabulary vocabulary) {
            if (expected == null || expected.isNil()) {
                return null;
            }
            // Where an expression can start, the many tokens that begin a value read better as "a value".
            boolean valueContext = expected.contains(CS2QLParser.INTEGER);
            List<String> names = new ArrayList<>();
            for (int type : expected.toList()) {
                String name = valueContext && VALUE_START.contains(type) ? "a value" : friendly(type, vocabulary);
                if (name != null && !names.contains(name)) {
                    names.add(name);
                }
            }
            if (names.remove("a value")) {
                names.add("a value");
            }
            if (names.isEmpty()) {
                return null;
            }
            if (names.size() > MAX_EXPECTED) {
                names = new ArrayList<>(names.subList(0, MAX_EXPECTED));
                names.add("...");
            }
            return "Expected " + String.join(", ", names) + ".";
        }

        private static String friendly(int type, Vocabulary vocabulary) {
            if (type == Token.EOF) {
                return "the end of the query";
            }
            String symbolic = vocabulary.getSymbolicName(type);
            if (symbolic == null) {
                return null;
            }
            return switch (symbolic) {
                case "NAME" -> "a name";
                case "INTEGER" -> "a number";
                case "DATE" -> "a date";
                case "SCORE" -> "a score";
                case "STRING" -> "a quoted string";
                case "UNEXPECTED", "COMMENT", "WS" -> null;
                default -> {
                    String literal = vocabulary.getLiteralName(type);
                    yield literal == null ? symbolic.toLowerCase(java.util.Locale.ROOT) : "`" + literal.replace("'", "") + "`";
                }
            };
        }
    }
}
