package se.grupp.nosqlsok.search;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SnippetsTest {

    private static final String CARCASSONNE = "Carcassonne ligger i södra Frankrike och har omkring 46 000 "
            + "invånare. Staden är mest känd för La Cité, en befäst medeltidsstad på en kulle ovanför floden "
            + "Aude. La Cité omges av dubbla ringmurar med drygt femtio torn. Genom staden går även Canal du "
            + "Midi, en kanal från 1600-talet som också är världsarv. Den lokala specialiteten är cassoulet.";

    private static final String TROMSO = "Tromsø ligger i norra Norge och är den största staden i norra "
            + "Norge. Tromsø har länge varit utgångspunkt för expeditioner till Arktis och Svalbard. "
            + "Polarforskaren Roald Amundsen startade härifrån sin sista flygning. I dag finns här världens "
            + "nordligaste universitet. Tromsø är en av de mest populära platserna i världen för att se norrsken.";

    @Test
    @DisplayName("Tecken som blir längre med små bokstäver flyttar inte utdraget")
    void positionMatchesOriginalText() {
        // "İ" blir två tecken med toLowerCase. Med en gemen kopia hamnade positionen
        // 200 tecken för långt fram, och utdraget missade sökordet.
        String text = "İ".repeat(200) + " Istanbul ligger vid Bosporen, mellan Europa och Asien. "
                + "Staden har länge varit en mötesplats för handel. ".repeat(10);

        String snippet = Snippets.around(text, "bosporen");

        assertTrue(snippet.contains("Bosporen"), snippet);
    }

    @Test
    @DisplayName("Ett sökord som blir längre med små bokstäver hittas ändå")
    void queryWordThatGrowsWhenLowercased() {
        // "İstanbul" blir "i̇stanbul" (nio tecken) i den normaliserade frågan
        String text = "Staden har länge varit en mötesplats för handel. ".repeat(10)
                + "İstanbul ligger vid Bosporen, mellan Europa och Asien.";

        String snippet = Snippets.around(text, SearchService.normalize("İstanbul"));

        assertTrue(snippet.contains("İstanbul"), snippet);
    }

    @Test
    @DisplayName("Utdraget visar stället där sökordet står")
    void snippetContainsSearchWord() {
        String snippet = Snippets.around(CARCASSONNE, "ringmurar");
        assertTrue(snippet.contains("ringmurar"), snippet);
    }

    @Test
    @DisplayName("Böjd form av ordet hittas: \"kanalerna\" hittar \"kanal\"")
    void inflectedFormIsFound() {
        String snippet = Snippets.around(CARCASSONNE, "kanalerna");
        assertTrue(snippet.contains("en kanal från 1600-talet"), snippet);
    }

    @Test
    @DisplayName("Det längsta ordet i frågan väljs, inte korta ord som \"var\"")
    void longestWordIsPreferred() {
        String snippet = Snippets.around(TROMSO, "var kan man se norrsken");

        assertTrue(snippet.contains("norrsken"), snippet);
        assertFalse(snippet.contains("har länge varit"), "Utdraget ska inte fastna på \"var\" i \"varit\"");
    }

    @Test
    @DisplayName("Korta ord i frågan används inte för att hitta utdraget")
    void shortWordsAreIgnored() {
        // "se" och "kan" finns tidigt i texten men ska inte styra utdraget
        assertTrue(Snippets.around(TROMSO, "se kan").startsWith("Tromsø ligger"));
    }

    @Test
    @DisplayName("Sökningen bryr sig inte om stora och små bokstäver")
    void caseInsensitive() {
        assertTrue(Snippets.around(CARCASSONNE, "CASSOULET").contains("cassoulet"));
    }

    @Test
    @DisplayName("Utan träff visas början av texten")
    void noMatchShowsStart() {
        assertTrue(Snippets.around(CARCASSONNE, "zebra").startsWith("Carcassonne ligger"));
    }

    @Test
    @DisplayName("Utdraget är kort och markerar att text är bortklippt")
    void snippetIsShortenedWithEllipsis() {
        String snippet = Snippets.around(CARCASSONNE, "torn");
        assertTrue(snippet.length() <= 185, "Utdraget är " + snippet.length() + " tecken");
        assertTrue(snippet.startsWith("…") || snippet.endsWith("…"));
    }

    @Test
    @DisplayName("Kort text visas oförändrad")
    void shortTextUnchanged() {
        assertEquals("Visby ligger på Gotland.", Snippets.start("Visby ligger på Gotland."));
    }
}
