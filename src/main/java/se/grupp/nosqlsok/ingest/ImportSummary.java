package se.grupp.nosqlsok.ingest;

/**
 * Sammanfattning av en import: hur många filer som hamnade i varje utfall.
 */
public class ImportSummary {

    int added;
    int updated;
    int unchanged;
    int duplicates;
    int skipped;
    int failed;
    int chunks;

    public int added() {
        return added;
    }

    public int updated() {
        return updated;
    }

    public int unchanged() {
        return unchanged;
    }

    public int duplicates() {
        return duplicates;
    }

    public int skipped() {
        return skipped;
    }

    public int failed() {
        return failed;
    }

    public int chunks() {
        return chunks;
    }

    void print() {
        System.out.printf("Klart: %d nya, %d uppdaterade, %d oförändrade, %d dubbletter, "
                        + "%d överhoppade, %d fel. %d chunks sparade.%n",
                added, updated, unchanged, duplicates, skipped, failed, chunks);
    }
}
