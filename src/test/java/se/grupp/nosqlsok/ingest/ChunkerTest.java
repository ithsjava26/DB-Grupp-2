package se.grupp.nosqlsok.ingest;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChunkerTest {

    /** Skapar en text med det angivna antalet meningar, sex ord per mening. */
    private static String sentences(int count) {
        StringBuilder text = new StringBuilder();
        for (int i = 1; i <= count; i++) {
            text.append("Mening nummer ").append(i).append(" handlar om staden. ");
        }
        return text.toString();
    }

    @Test
    @DisplayName("Tom text ger inga chunks")
    void emptyTextGivesNoChunks() {
        Chunker chunker = new Chunker(150, 20);
        assertTrue(chunker.split("").isEmpty());
        assertTrue(chunker.split("   \n\n  ").isEmpty());
    }

    @Test
    @DisplayName("Kort text blir en enda chunk")
    void shortTextGivesOneChunk() {
        List<String> chunks = new Chunker(150, 20).split("Visby ligger på Gotland. Staden har en ringmur.");
        assertEquals(1, chunks.size());
        assertEquals("Visby ligger på Gotland. Staden har en ringmur.", chunks.getFirst());
    }

    @Test
    @DisplayName("Lång text delas upp och ingen chunk blir större än maxgränsen")
    void longTextIsSplitWithinLimit() {
        List<String> chunks = new Chunker(150, 20).split(sentences(100));   // 600 ord

        assertTrue(chunks.size() > 1, "600 ord ska ge flera chunks");
        for (String chunk : chunks) {
            assertTrue(Chunker.countWords(chunk) <= 150, "För stor chunk: " + Chunker.countWords(chunk) + " ord");
        }
    }

    @Test
    @DisplayName("Varje chunk slutar vid en meningsgräns")
    void chunksEndAtSentenceBoundaries() {
        for (String chunk : new Chunker(50, 10).split(sentences(40))) {
            assertTrue(chunk.endsWith("."), "Chunken slutar mitt i en mening: " + chunk);
        }
    }

    @Test
    @DisplayName("Nästa chunk börjar med slutet av föregående (överlapp)")
    void consecutiveChunksOverlap() {
        List<String> chunks = new Chunker(50, 12).split(sentences(40));

        for (int i = 1; i < chunks.size(); i++) {
            String previous = chunks.get(i - 1);
            String current = chunks.get(i);
            String lastSentenceOfPrevious = previous.substring(previous.lastIndexOf("Mening"));
            String firstSentenceOfCurrent = current.substring(0, current.indexOf('.') + 1);

            assertTrue(previous.contains(firstSentenceOfCurrent),
                    "Chunk " + i + " ska börja med en mening från chunk " + (i - 1));
            assertTrue(current.contains(lastSentenceOfPrevious),
                    "Chunk " + i + " ska innehålla sista meningen i chunk " + (i - 1));
        }
    }

    @Test
    @DisplayName("Överlappet håller sig inom den inställda gränsen")
    void overlapStaysWithinLimit() {
        List<String> chunks = new Chunker(50, 12).split(sentences(40));
        String first = chunks.get(0);
        String second = chunks.get(1);

        // Hitta det längsta stycket i början av chunk 2 som också är slutet av chunk 1
        String[] secondWords = second.split(" ");
        int shared = 0;
        for (int words = 1; words <= secondWords.length; words++) {
            if (first.endsWith(String.join(" ", Arrays.copyOfRange(secondWords, 0, words)))) {
                shared = words;
            }
        }
        assertTrue(shared > 0, "Det ska finnas ett överlapp");
        assertTrue(shared <= 12, "Överlappet är " + shared + " ord, max är 12");
    }

    @Test
    @DisplayName("Överlapp plus en lång mening blir aldrig större än maxgränsen")
    void overlapLeavesRoomForLongSentence() {
        String longSentence = "Ord ".repeat(44) + "slut. ";                // 45 ord
        String text = sentences(10) + longSentence + sentences(5);

        for (String chunk : new Chunker(50, 20).split(text)) {
            assertTrue(Chunker.countWords(chunk) <= 50, "För stor chunk: " + Chunker.countWords(chunk) + " ord");
        }
    }

    @Test
    @DisplayName("Ingen mening försvinner vid uppdelningen")
    void noSentenceIsLost() {
        String text = sentences(60);
        String allChunks = String.join(" ", new Chunker(50, 10).split(text));

        for (int i = 1; i <= 60; i++) {
            assertTrue(allChunks.contains("Mening nummer " + i + " handlar"), "Mening " + i + " saknas");
        }
    }

    @Test
    @DisplayName("Rubriker i Markdown blir egna meningar utan #")
    void markdownHeadingsBecomeSentences() {
        String text = "# Venedig\n\nVenedig ligger i Italien.\n\n## Mat\nFisk är vanligt.";
        String chunk = new Chunker(150, 20).split(text).getFirst();

        assertFalse(chunk.contains("#"));
        assertEquals("Venedig. Venedig ligger i Italien. Mat. Fisk är vanligt.", chunk);
    }

    @Test
    @DisplayName("Rubrikraden i en .txt-fil flyter inte ihop med första meningen")
    void plainTextTitleBecomesSentence() {
        String chunk = new Chunker(150, 20).split("Amsterdam\n\nAmsterdam är huvudstad.").getFirst();
        assertEquals("Amsterdam. Amsterdam är huvudstad.", chunk);
    }

    @Test
    @DisplayName("Ogiltiga inställningar ger fel direkt")
    void invalidSettingsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new Chunker(0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Chunker(100, -1));
        assertThrows(IllegalArgumentException.class, () -> new Chunker(100, 100));
    }

    @Test
    @DisplayName("Ordräkningen hanterar extra mellanslag")
    void countWordsIgnoresExtraWhitespace() {
        assertEquals(0, Chunker.countWords("   "));
        assertEquals(3, Chunker.countWords("  en   två tre "));
    }

    @Test
    @DisplayName("Stockholm-texten blir flera chunks med 150 ord")
    void realCityTextIsSplit() throws IOException {
        String text = Files.readString(Path.of("dokument/stader/stockholm.md"));
        List<String> chunks = new Chunker(150, 20).split(text);

        assertTrue(chunks.size() >= 3, "Stockholm har cirka 470 ord och ska bli minst 3 chunks");
        assertTrue(chunks.getFirst().startsWith("Stockholm. Stockholm är Sveriges huvudstad"));
    }
}
