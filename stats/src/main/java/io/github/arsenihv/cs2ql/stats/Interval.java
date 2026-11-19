package io.github.arsenihv.cs2ql.stats;

/** A two-sided interval at {@code level}, for example 0.95. */
public record Interval(double low, double high, double level) {
}
