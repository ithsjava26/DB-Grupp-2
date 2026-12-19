package se.grupp.nosqlsok.ingest;

import java.util.ArrayList;
import java.util.List;

/**
 * Delar upp en text i chunks med överlapp.
 *
 * Texten delas vid meningsgränser så att ingen mening klipps mitt itu.
 * Meningar läggs till i en chunk tills nästa mening skulle göra den större än
 * maxWords. Nästa chunk börjar sedan med de sista meningarna från föregående
 * chunk (upp till overlapWords ord), så att sammanhanget inte bryts tvärt.
 *
 * Storleken räknas i ord eftersom Java saknar embedding-modellens tokeniserare.
 * För svensk text med bge-m3 motsvarar ett ord ungefär 1,3–1,5 tokens, så
 * 220 ord blir cirka 300–330 tokens och 30 ord överlapp cirka 13 %.
 * Storleken ställs in med CHUNK_MAX_WORDS och CHUNK_OVERLAP_WORDS i .env.
 */
public class Chunker {

    private final int maxWords;
    private final int overlapWords;

    public Chunker(int maxWords, int overlapWords) {
        if (maxWords <= 0 || overlapWords < 0 || overlapWords >= maxWords) {
            throw new IllegalArgumentException("Kräver maxWords > 0 och 0 <= overlapWords < maxWords");
        }
        this.maxWords = maxWords;
        this.overlapWords = overlapWords;
    }

    public List<String> split(String text) {
        String cleaned = toSentences(text);
        if (cleaned.isEmpty()) {
            return List.of();
        }

        String[] sentences = cleaned.split("(?<=[.!?])\\s+");
        List<String> chunks = new ArrayList<>();
        List<String> current = new ArrayList<>();
        int currentWords = 0;

        for (String sentence : sentences) {
            int words = countWords(sentence);
            if (!current.isEmpty() && currentWords + words > maxWords) {
                chunks.add(String.join(" ", current));

                // Starta nästa chunk med slutet av den förra (överlappet). Överlappet får
                // aldrig vara större än att nästa mening också ryms inom maxWords.
                int room = Math.min(overlapWords, maxWords - words);
                List<String> overlap = new ArrayList<>();
                int overlapCount = 0;
                for (int i = current.size() - 1; i >= 0; i--) {
                    int w = countWords(current.get(i));
                    if (overlapCount + w > room) {
                        break;
                    }
                    overlap.addFirst(current.get(i));
                    overlapCount += w;
                }
                current = overlap;
                currentWords = overlapCount;
            }
            current.add(sentence);
            currentWords += words;
        }
        if (!current.isEmpty()) {
            chunks.add(String.join(" ", current));
        }
        return chunks;
    }

    /**
     * Gör om texten till löpande meningar. Rubriker i Markdown (# Venedig) och
     * rader utan avslutande skiljetecken (rubrikraden i .txt-filer) får en punkt,
     * så att de blir egna meningar och inte flyter ihop med nästa stycke.
     */
    static String toSentences(String text) {
        StringBuilder result = new StringBuilder();
        for (String line : text.split("\\R")) {
            String trimmed = line.replaceFirst("^#+\\s*", "").strip();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (!trimmed.matches(".*[.!?:]$")) {
                trimmed += ".";
            }
            result.append(trimmed).append(' ');
        }
        return result.toString().replaceAll("\\s+", " ").strip();
    }

    static int countWords(String text) {
        String trimmed = text.strip();
        return trimmed.isEmpty() ? 0 : trimmed.split("\\s+").length;
    }
}
