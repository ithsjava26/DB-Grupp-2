package se.grupp.nosqlsok.ingest;

import org.bson.Document;
import se.grupp.nosqlsok.cache.KeyValueStore;
import se.grupp.nosqlsok.cache.RedisKeys;
import se.grupp.nosqlsok.cache.SearchCache;
import se.grupp.nosqlsok.cache.StoreUnavailableException;
import se.grupp.nosqlsok.embedding.EmbeddingClient;
import se.grupp.nosqlsok.repository.DocumentRepository;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Läser in en fil eller alla filer i en katalog och sparar dem i MongoDB.
 *
 * Varje fil hamnar i ett av följande utfall:
 *   NY          – ny fil, sparas med chunks och vektorer
 *   UPPDATERAD  – samma sökväg men nytt innehåll, chunks skapas om
 *   OFÖRÄNDRAD  – samma sökväg och samma hash, ingenting görs
 *   DUBBLETT    – samma innehåll som en annan redan importerad fil
 *   HOPPAR ÖVER – tom fil, för stor fil eller format som inte stöds
 *   FEL         – filen kunde inte läsas eller vektorer kunde inte skapas
 *
 * Säkerhet: bara .txt och .md läses, filer över MAX_FILE_BYTES hoppas över så att
 * en stor fil inte kan fylla minnet, och symboliska länkar (symlinks) läses aldrig in,
 * så att en länk i en mapp inte kan peka ut en fil någon annanstans på datorn.
 */
public class FileImporter {

    public static final long MAX_FILE_BYTES = 5L * 1024 * 1024;   // 5 MB
    private static final Set<String> SUPPORTED_EXTENSIONS = Set.of("txt", "md");
    private static final String BYTE_ORDER_MARK = "\uFEFF";

    private final DocumentRepository repository;
    private final Chunker chunker;
    private final EmbeddingClient embeddings;
    private final KeyValueStore store;
    private final SearchCache cache;

    public FileImporter(DocumentRepository repository, Chunker chunker, EmbeddingClient embeddings,
                        KeyValueStore store, SearchCache cache) {
        this.repository = repository;
        this.chunker = chunker;
        this.embeddings = embeddings;
        this.store = store;
        this.cache = cache;
    }

    /**
     * Importerar en fil eller alla filer i en katalog.
     *
     * @return sammanfattning av vad som hände med filerna (används också av testerna)
     */
    public ImportSummary importPath(String input) {
        ImportSummary summary = new ImportSummary();
        String cleaned = input.strip().replace("\"", "");
        if (cleaned.isEmpty()) {
            System.out.println("Användning: import <fil eller katalog>");
            return summary;
        }

        Path path;
        try {
            path = Path.of(cleaned);
        } catch (InvalidPathException e) {
            System.out.println("[FEL] Ogiltig sökväg: " + cleaned);
            summary.failed++;
            return summary;
        }
        if (!Files.exists(path)) {
            System.out.println("[FEL] Sökvägen finns inte: " + cleaned);
            summary.failed++;
            return summary;
        }

        if (Files.isDirectory(path)) {
            List<Path> files;
            try (Stream<Path> stream = Files.walk(path)) {   // går inte in i länkade mappar
                files = stream.filter(p -> !Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)).sorted().toList();
            } catch (IOException e) {
                System.out.println("[FEL] Kunde inte läsa katalogen: " + e.getMessage());
                summary.failed++;
                return summary;
            }
            if (files.isEmpty()) {
                System.out.println("[INFO] Katalogen innehåller inga filer: " + cleaned);
                return summary;
            }
            System.out.println("Läser " + files.size() + " filer i " + cleaned + " …");
            try {
                for (Path file : files) {
                    importFile(file, summary);
                }
            } finally {
                // Körs även om en senare fil avbryter importen, så att redan sparade
                // ändringar alltid tömmer cachen
                summary.print();
                updateRedis(summary);
            }
        } else {
            try {
                importFile(path, summary);
            } finally {
                summary.print();
                updateRedis(summary);
            }
        }
        return summary;
    }

    private void importFile(Path file, ImportSummary summary) {
        String fileName = file.getFileName().toString();

        if (Files.isSymbolicLink(file)) {
            System.out.println("[HOPPAR ÖVER] " + fileName + " – symboliska länkar läses inte in");
            summary.skipped++;
            return;
        }
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            System.out.println("[HOPPAR ÖVER] " + fileName + " – är ingen vanlig fil");
            summary.skipped++;
            return;
        }

        String extension = extensionOf(fileName);
        if (!SUPPORTED_EXTENSIONS.contains(extension)) {
            String reason = extension.isEmpty() ? "saknar filändelse" : "formatet stöds inte (." + extension + ")";
            System.out.println("[HOPPAR ÖVER] " + fileName + " – " + reason);
            summary.skipped++;
            return;
        }

        String content;
        try {
            long size = Files.size(file);
            if (size > MAX_FILE_BYTES) {
                System.out.printf("[HOPPAR ÖVER] %s – filen är för stor (%.1f MB, max %d MB)%n",
                        fileName, size / 1024.0 / 1024.0, MAX_FILE_BYTES / 1024 / 1024);
                summary.skipped++;
                return;
            }
            content = Files.readString(file, StandardCharsets.UTF_8);
        } catch (CharacterCodingException e) {
            System.out.println("[FEL]         " + fileName + " – filen är inte sparad som UTF-8");
            summary.failed++;
            return;
        } catch (IOException e) {
            System.out.println("[FEL]         " + fileName + " – kunde inte läsas: " + e.getMessage());
            summary.failed++;
            return;
        }
        if (content.startsWith(BYTE_ORDER_MARK)) {   // tecken som vissa Windows-program lägger först i filen
            content = content.substring(1);
        }
        if (content.isBlank()) {
            System.out.println("[HOPPAR ÖVER] " + fileName + " – filen är tom");
            summary.skipped++;
            return;
        }

        String hash = Hasher.sha256(content);
        String key = file.toAbsolutePath().normalize().toString();
        Optional<Document> existing = repository.findByPath(key);

        // Oförändrad betyder samma innehåll OCH samma modell. Har modellen bytts måste
        // vektorerna skapas om, annars jämförs frågor och chunks från olika modeller.
        if (existing.isPresent() && hash.equals(existing.get().getString("contentHash"))
                && embeddings.model().equals(existing.get().getString("embeddingModel"))) {
            System.out.println("[OFÖRÄNDRAD]  " + fileName + " – redan importerad");
            summary.unchanged++;
            return;
        }
        if (existing.isEmpty()) {
            Optional<Document> sameContent = repository.findByHash(hash);
            if (sameContent.isPresent()) {
                System.out.println("[DUBBLETT]    " + fileName + " – samma innehåll som "
                        + DocumentRepository.displayPath(sameContent.get().getString("path")));
                summary.duplicates++;
                return;
            }
        }

        // Skapa chunks och vektorer innan något sparas, så att ett fel mot Ollama
        // inte lämnar ett halvfärdigt dokument i databasen. En punkt skrivs ut per
        // färdig chunk, så att det syns att programmet arbetar.
        List<String> chunkTexts = chunker.split(content);
        String label = existing.isPresent() ? "[UPPDATERAD]  " : "[NY]          ";
        System.out.print(label + fileName + " – " + chunkTexts.size() + " chunks ");
        List<float[]> vectors = new ArrayList<>();
        try {
            for (String chunk : chunkTexts) {
                vectors.add(embeddings.embed(chunk));
                System.out.print(".");
            }
        } catch (IOException e) {
            System.out.println();
            System.out.println("[FEL]         " + fileName + " – kunde inte skapa vektorer: " + e.getMessage());
            summary.failed++;
            return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.out.println();
            System.out.println("[FEL]         " + fileName + " – avbruten");
            summary.failed++;
            return;
        }

        repository.save(existing.orElse(null), key, fileName, content, hash, embeddings.model(), chunkTexts, vectors);
        System.out.println(" klar");
        summary.chunks += chunkTexts.size();
        if (existing.isPresent()) {
            summary.updated++;
        } else {
            summary.added++;
        }
    }

    /**
     * Räknare i Redis, och tömning av cachade sökresultat när databasen har ändrats.
     * Importen är redan sparad i MongoDB, så ett fel mot Redis stoppar ingenting.
     */
    private void updateRedis(ImportSummary summary) {
        int changed = summary.added + summary.updated;
        try {
            store.increment(RedisKeys.STAT_DOCUMENTS_IMPORTED, changed);
            store.increment(RedisKeys.STAT_CHUNKS_IMPORTED, summary.chunks);
            if (changed > 0) {
                int removed = cache.clearResults();
                if (removed > 0) {
                    System.out.println("[INFO] Tömde " + removed + " cachade sökresultat eftersom databasen har ändrats");
                }
            }
        } catch (StoreUnavailableException e) {
            System.out.println("[VARNING] Redis svarar inte – importen är sparad, men räknare och cache uppdaterades inte");
        }
    }

    private static String extensionOf(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
    }
}
