package io.github.arsenihv.cs2ql.core;

/**
 * An error or warning with its code from docs/language.md ("Errors and warnings"). {@code span} is null when no
 * part of the query is at fault, and {@code hint} is null when there's nothing useful to suggest.
 */
public record Diagnostic(String code, String message, String hint, Span span) {

    public boolean isError() {
        return code.startsWith("E");
    }

    @Override
    public String toString() {
        return code + (span == null ? "" : " at " + span) + ": " + message + (hint == null ? "" : " " + hint);
    }
}
