package io.github.arsenihv.cs2ql.core.check;

/** A value type from docs/language.md ("Types"). {@code element} is set only for sets. */
public record Type(Kind kind, Kind element) {

    public enum Kind {
        BOOL("Bool"), INT("Int"), DATE("Date"), SCORE("Score"), FORMAT("Format"), TEAM("Team"), MAP("Map"),
        TIER("Tier"), TEXT("Text"), SEQ("W/L sequence"), SET("Set"), PREV("previous series"), VETO("veto step"),
        ACTION("veto action"),
        /** The type of an expression that already has an error, so it doesn't cause more. */
        ERROR("error");

        private final String label;

        Kind(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public static final Type BOOL = new Type(Kind.BOOL, null);
    public static final Type INT = new Type(Kind.INT, null);
    public static final Type DATE = new Type(Kind.DATE, null);
    public static final Type SCORE = new Type(Kind.SCORE, null);
    public static final Type FORMAT = new Type(Kind.FORMAT, null);
    public static final Type TEAM = new Type(Kind.TEAM, null);
    public static final Type MAP = new Type(Kind.MAP, null);
    public static final Type TIER = new Type(Kind.TIER, null);
    public static final Type TEXT = new Type(Kind.TEXT, null);
    public static final Type SEQ = new Type(Kind.SEQ, null);
    public static final Type PREV = new Type(Kind.PREV, null);
    public static final Type ACTION = new Type(Kind.ACTION, null);
    public static final Type ERROR = new Type(Kind.ERROR, null);

    public static Type of(Kind kind) {
        return new Type(kind, null);
    }

    public static Type setOf(Kind element) {
        return new Type(Kind.SET, element);
    }

    public boolean isError() {
        return kind == Kind.ERROR || element == Kind.ERROR;
    }

    public boolean isSet() {
        return kind == Kind.SET;
    }

    public String describe() {
        return kind == Kind.SET ? "Set of " + element.label() : kind.label();
    }
}
