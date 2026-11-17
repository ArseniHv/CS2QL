package io.github.arsenihv.cs2ql.core;

/** A range in the query text. Lines and columns start at 1, and {@code endColumn} is exclusive. */
public record Span(int line, int column, int endLine, int endColumn) {

    /** The smallest span covering both. */
    public Span to(Span other) {
        return new Span(line, column, other.endLine, other.endColumn);
    }

    @Override
    public String toString() {
        return line + ":" + column;
    }
}
