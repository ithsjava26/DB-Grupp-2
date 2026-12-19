package se.grupp.nosqlsok.search;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Normaliseringen avgör vilken cachenyckel en fråga får. Frågor som betyder
 * samma sak ska ge samma nyckel, annars blir det onödiga cachemissar.
 */
class QueryNormalizationTest {

    @Test
    @DisplayName("Stora bokstäver blir små")
    void lowercase() {
        assertEquals("var ligger venedig", SearchService.normalize("Var ligger VENEDIG"));
    }

    @Test
    @DisplayName("Extra mellanslag tas bort")
    void whitespace() {
        assertEquals("stad på vatten", SearchService.normalize("   stad   på \t vatten  "));
    }

    @Test
    @DisplayName("Skiljetecken i slutet tas bort")
    void trailingPunctuation() {
        assertEquals("var kan man se norrsken", SearchService.normalize("Var kan man se norrsken?"));
        assertEquals("var kan man se norrsken", SearchService.normalize("var kan man se norrsken?!  "));
    }

    @Test
    @DisplayName("Skiljetecken inne i frågan behålls")
    void innerPunctuationKept() {
        assertEquals("är 1.5 km långt", SearchService.normalize("Är 1.5 km långt?"));
    }

    @Test
    @DisplayName("Samma fråga skriven på olika sätt blir identisk")
    void equivalentQueriesMatch() {
        assertEquals(SearchService.normalize("Var kan man se norrsken?"),
                SearchService.normalize("  var kan MAN se norrsken "));
    }
}
