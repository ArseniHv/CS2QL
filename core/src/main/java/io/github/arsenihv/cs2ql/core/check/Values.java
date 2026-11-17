package io.github.arsenihv.cs2ql.core.check;

/** Values that literals resolve to. */
public final class Values {

    private Values() {
    }

    /** A team in the dataset: its id in the {@code teams} table and its canonical name. */
    public record TeamRef(int id, String name) {
    }

    /** A score as written: {@code first} is the digit before the dash. */
    public record Score(int first, int second) {

        public int high() {
            return Math.max(first, second);
        }

        public int low() {
            return Math.min(first, second);
        }

        public int maps() {
            return first + second;
        }

        @Override
        public String toString() {
            return first + "-" + second;
        }
    }
}
