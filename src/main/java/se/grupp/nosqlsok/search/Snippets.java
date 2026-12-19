package se.grupp.nosqlsok.search;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.Locale;

/**
 * Skapar korta utdrag ur en chunk för att visa i sökresultatet.
 */
final class Snippets {

    private static final int LENGTH = 180;
    private static final int MIN_WORD_LENGTH = 4;

    private Snippets() {
    }

    /**
     * Utdrag runt det viktigaste sökordet som hittas i texten.
     *
     * Orden i frågan prövas från längst till kortast, eftersom långa ord som
     * "norrsken" säger mer om frågan än korta ord som "var", "kan" och "se".
     * För varje ord prövas allt kortare ordstammar, så att "kanalerna" hittar "kanal".
     */
    static String around(String text, String query) {
        int position = findPosition(text, query.toLowerCase(Locale.ROOT));
        if (position < 0) {
            return start(text);
        }

        int from = Math.max(0, position - 60);
        int to = Math.min(text.length(), from + LENGTH);
        if (from > 0) {
            int space = text.indexOf(' ', from);
            if (space >= 0 && space < position) {
                from = space + 1;
            }
        }
        if (to < text.length()) {
            int space = text.lastIndexOf(' ', to);
            if (space > position) {
                to = space;
            }
        }
        return (from > 0 ? "…" : "") + text.substring(from, to).strip() + (to < text.length() ? "…" : "");
    }

    /** Utdrag från början av texten. */
    static String start(String text) {
        if (text.length() <= LENGTH) {
            return text;
        }
        int space = text.lastIndexOf(' ', LENGTH);
        return text.substring(0, space > 0 ? space : LENGTH) + "…";
    }

    /**
     * Position i originaltexten för det längsta sökord (eller dess stam) som finns där,
     * annars -1. Sökningen görs direkt i originaltexten utan att skilja på stora och
     * små bokstäver. En gemen kopia av texten går inte att använda, eftersom vissa
     * tecken (till exempel turkiskt İ) blir två tecken med små bokstäver, och då
     * stämmer positionen inte längre med originalet.
     */
    private static int findPosition(String text, String lowerQuery) {
        String[] words = withoutCombiningMarks(lowerQuery).split("\\s+");
        Arrays.sort(words, (a, b) -> b.length() - a.length());

        for (String word : words) {
            if (word.length() < MIN_WORD_LENGTH) {
                continue;
            }
            // Prova allt kortare ordstammar: "kanalerna" → "kanalern" → … → "kanal"
            for (int length = word.length(); length >= MIN_WORD_LENGTH; length--) {
                int found = indexOfIgnoreCase(text, word.substring(0, length));
                if (found >= 0) {
                    return found;
                }
            }
        }
        return -1;
    }

    /**
     * Tar bort fristående kombinerande tecken ur frågan. Med små bokstäver blir till
     * exempel "İ" två tecken: "i" plus en kombinerande punkt. Punkten finns inte i
     * originaltexten och skulle göra att ordet aldrig hittas. Svenska å, ä och ö är
     * hela tecken efter NFC-normaliseringen och påverkas inte.
     */
    private static String withoutCombiningMarks(String query) {
        return Normalizer.normalize(query, Normalizer.Form.NFC).replaceAll("\\p{M}", "");
    }

    private static int indexOfIgnoreCase(String text, String part) {
        for (int i = 0; i + part.length() <= text.length(); i++) {
            if (text.regionMatches(true, i, part, 0, part.length())) {
                return i;
            }
        }
        return -1;
    }
}
