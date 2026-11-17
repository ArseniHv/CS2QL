package io.github.arsenihv.cs2ql.ingest.liquipedia;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.arsenihv.cs2ql.ingest.liquipedia.Wikitext.Template;
import java.util.List;
import org.junit.jupiter.api.Test;

class WikitextTest {

    @Test
    void stripsClosedAndUnclosedComments() {
        assertEquals("a {{T|x}} b", Wikitext.stripComments("a {{T|x<!-- old -->}} b"));
        assertEquals("a", Wikitext.stripComments("a<!-- never closed"));
    }

    @Test
    void exactNameDoesNotMatchLongerTemplateNames() {
        String text = "{{Matchlist|id=x|{{Match|opponent1=a}}}} {{Match|opponent1=b}}";
        assertEquals(2, Wikitext.blocks(text, "{{Match", true).size());
        assertEquals(3, Wikitext.blocks(text, "{{Match", false).size());
    }

    @Test
    void splitsOnlyAtTheTopLevel() {
        assertEquals(List.of("TeamOpponent", "gun5", "substitutes={{Subs|{{Sub|in=a|out=b}}}}", "[[Page|label]]"),
                Wikitext.splitTopLevel("TeamOpponent|gun5|substitutes={{Subs|{{Sub|in=a|out=b}}}}|[[Page|label]]"));
    }

    @Test
    void parsesNamedAndPositionalArguments() {
        Template t = Wikitext.parse("{{TeamOpponent|tl|score=2|note={{Abbr|a=b}}}}");
        assertEquals("TeamOpponent", t.name());
        assertEquals(List.of("tl"), t.positional());
        assertEquals("2", t.get("score"));
        assertEquals("{{Abbr|a=b}}", t.get("note"));
    }

    @Test
    void recognisesTemplatesByExactName() {
        assertTrue(Wikitext.isTemplate("{{Match\n|a=b}}", "Match"));
        assertFalse(Wikitext.isTemplate("{{Matchlist|a=b}}", "Match"));
    }
}
