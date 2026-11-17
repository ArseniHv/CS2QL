package io.github.arsenihv.cs2ql.core.check;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import org.junit.jupiter.api.Test;

class PatternsTest {

    @Test
    void acceptsTheWholePatternLanguage() {
        for (String p : List.of("W", "LWW", "L*W?L*", "(W|L)+", "W{2}", "W{2,}", ".{1,3}L", "((WL)|(LW))W", "W|L|.")) {
            assertNull(Patterns.validate(p), p);
        }
    }

    @Test
    void rejectsAnythingElse() {
        for (String p : List.of("", "LWX", "w", "W|", "(W", "W)", "W{3,2}", "W{x}", "W{100}", "^W$", "W\\d", "[WL]", "W**L{")) {
            assertNotNull(Patterns.validate(p), p);
        }
    }
}
