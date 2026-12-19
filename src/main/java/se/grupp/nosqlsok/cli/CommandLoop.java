package se.grupp.nosqlsok.cli;

import com.mongodb.MongoException;
import se.grupp.nosqlsok.cache.KeyValueStore;
import se.grupp.nosqlsok.cache.RedisKeys;
import se.grupp.nosqlsok.cache.SearchCache;
import se.grupp.nosqlsok.cache.SearchHistory;
import se.grupp.nosqlsok.cache.StoreUnavailableException;
import se.grupp.nosqlsok.config.AppConfig;
import se.grupp.nosqlsok.db.MongoConnection;
import se.grupp.nosqlsok.embedding.EmbeddingClient;
import se.grupp.nosqlsok.ingest.FileImporter;
import se.grupp.nosqlsok.repository.DocumentRepository;
import se.grupp.nosqlsok.repository.StoredDocument;
import se.grupp.nosqlsok.search.SearchHit;
import se.grupp.nosqlsok.search.SearchService;

import java.io.IOException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Scanner;

/**
 * Kommandotolken. Visar menyn, läser ett kommando i taget och skriver ut resultatet.
 *
 * Ett fel i ett kommando avbryter aldrig programmet. Felet fångas här och visas
 * som ett begripligt meddelande, så att användaren kan rätta till det och fortsätta.
 */
public class CommandLoop {

    private static final String LINE = "=".repeat(56);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final int HISTORY_SHOWN = 10;

    private static final String MENU = """
            %1$s
                                  NOSQL-SÖK
            %1$s
            Dokument
              import <sökväg>     Läs in en fil eller mapp (.txt, .md)
              list                Visa inlästa dokument
              show <filnamn>      Visa ett dokument i sin helhet
              reset               Ta bort alla dokument

            Sökning
              search <ord>        Fulltext – exakta ord
              vsearch <fråga>     Vektor – liknande innebörd
              hsearch <fråga>     Hybrid – fulltext och vektor tillsammans

            Redis
              history             Senaste sökningarna
              stats               Räknare och statistik
              cache               Vad som ligger i cachen
              cache clear         Töm cachen

            System
              check               Status för MongoDB, Redis och Ollama
              help                Visa menyn
              exit                Avsluta
            %1$s""".formatted(LINE);

    private final AppConfig config;
    private final MongoConnection mongo;
    private final KeyValueStore store;
    private final EmbeddingClient embeddings;
    private final SearchHistory history;
    private final SearchCache cache;
    private final FileImporter importer;
    private final DocumentRepository repository;
    private final SearchService search;
    private final Scanner in = new Scanner(System.in);
    /** Sätts när det senaste kommandot var okänt eller gav ett fel. */
    private boolean lastCommandFailed;

    public CommandLoop(AppConfig config, MongoConnection mongo, KeyValueStore store, EmbeddingClient embeddings,
                       SearchHistory history, SearchCache cache,
                       FileImporter importer, DocumentRepository repository,
                       SearchService search) {
        this.config = config;
        this.mongo = mongo;
        this.store = store;
        this.embeddings = embeddings;
        this.history = history;
        this.cache = cache;
        this.importer = importer;
        this.repository = repository;
        this.search = search;
    }

    public void run() {
        System.out.println(MENU);
        while (true) {
            System.out.print("> ");
            if (!in.hasNextLine()) {
                return;
            }
            if (!execute(in.nextLine())) {
                return;
            }
        }
    }

    /**
     * Kör ett enskilt kommando, t.ex. "check" eller "import dokument/stader", och avsluta.
     *
     * @return false om kommandot var okänt eller slutade med ett fel, så att App kan
     *         avsluta med en felkod och ett skript ser att något gick fel
     */
    public boolean runOnce(String line) {
        execute(line);
        return !lastCommandFailed;
    }

    /** Returnerar false när programmet ska avslutas. */
    private boolean execute(String line) {
        lastCommandFailed = false;
        String trimmed = line.strip();
        if (trimmed.isEmpty()) {
            return true;
        }
        String[] parts = trimmed.split("\\s+", 2);
        String command = parts[0].toLowerCase(Locale.ROOT);
        String argument = parts.length > 1 ? parts[1].strip() : "";

        try {
            switch (command) {
                case "import" -> importer.importPath(argument);
                case "list" -> listDocuments();
                case "show" -> showDocument(argument);
                case "reset" -> reset();
                case "search" -> fullTextSearch(argument);
                case "vsearch" -> vectorSearch(argument);
                case "hsearch" -> hybridSearch(argument);
                case "history" -> printHistory();
                case "stats" -> printStats();
                case "cache" -> cacheCommand(argument);
                case "check" -> check();
                case "help", "meny", "?" -> System.out.println(MENU);
                case "exit", "quit" -> {
                    System.out.println("Hej då!");
                    return false;
                }
                default -> {
                    System.out.println("Okänt kommando: " + command + " – skriv 'help' för att se menyn");
                    lastCommandFailed = true;
                }
            }
        } catch (InterruptedException e) {
            lastCommandFailed = true;
            Thread.currentThread().interrupt();
            return false;
        } catch (StoreUnavailableException e) {
            lastCommandFailed = true;
            System.out.println("[FEL] Redis svarar inte. Kör 'check', och starta tjänsterna med 'docker compose up -d'.");
        } catch (MongoException e) {
            lastCommandFailed = true;
            System.out.println("[FEL] MongoDB: " + e.getMessage());
            System.out.println("      Kör 'check', och starta tjänsterna med 'docker compose up -d'.");
        } catch (IOException | IllegalStateException e) {
            lastCommandFailed = true;
            System.out.println("[FEL] " + e.getMessage());
        } catch (RuntimeException e) {
            // Ett oväntat fel ska inte krascha programmet
            lastCommandFailed = true;
            System.out.println("[FEL] Oväntat fel (" + e.getClass().getSimpleName() + "): " + e.getMessage());
        }
        return true;
    }

    // ---------------------------------------------------------------- Dokument

    private void listDocuments() {
        List<StoredDocument> documents = repository.listDocuments();
        if (documents.isEmpty()) {
            System.out.println("Inga dokument är inlästa. Börja med: import dokument/stader");
            return;
        }
        System.out.printf("%-32s %7s   %s%n", "Dokument", "Chunks", "Uppdaterad");
        System.out.println("-".repeat(LINE.length()));
        int chunks = 0;
        for (StoredDocument doc : documents) {
            System.out.printf("%-32s %7d   %s%n", doc.displayPath(), doc.chunkCount(), format(doc.updatedAt()));
            chunks += doc.chunkCount();
        }
        System.out.println("-".repeat(LINE.length()));
        System.out.printf("%d dokument, %d chunks%n", documents.size(), chunks);
    }

    private void showDocument(String name) {
        if (name.isBlank()) {
            System.out.println("Användning: show <filnamn>, t.ex. show rom eller show venedig.md");
            return;
        }
        List<StoredDocument> matches = repository.findByFileName(name);
        if (matches.isEmpty()) {
            System.out.println("Hittade inget dokument som heter \"" + name + "\". Skriv 'list' för att se alla.");
            return;
        }
        StoredDocument doc = matches.size() == 1 ? matches.getFirst() : choose(matches);
        if (doc == null) {
            return;
        }
        System.out.println(LINE);
        System.out.println(doc.displayPath());
        System.out.println(LINE);
        System.out.println(doc.content().strip());
        System.out.println("-".repeat(LINE.length()));
        System.out.printf("%d ord, %d chunks, importerad %s, uppdaterad %s%n", doc.wordCount(), doc.chunkCount(),
                format(doc.importedAt()), format(doc.updatedAt()));
        System.out.println("SHA-256: " + doc.contentHash());
    }

    /** Låter användaren välja när flera filer i olika mappar har samma namn. */
    private StoredDocument choose(List<StoredDocument> matches) {
        System.out.println("Det finns " + matches.size() + " dokument med det namnet:");
        for (int i = 0; i < matches.size(); i++) {
            System.out.printf("  %d. %s%n", i + 1, matches.get(i).displayPath());
        }
        System.out.print("Välj nummer (Enter = 1): ");
        String answer = in.hasNextLine() ? in.nextLine().strip() : "";
        if (answer.isEmpty()) {
            return matches.getFirst();
        }
        try {
            int number = Integer.parseInt(answer);
            if (number >= 1 && number <= matches.size()) {
                return matches.get(number - 1);
            }
        } catch (NumberFormatException e) {
            // faller igenom till meddelandet nedan
        }
        System.out.println("Ogiltigt val. Ange ett nummer mellan 1 och " + matches.size() + ".");
        return null;
    }

    private void reset() {
        System.out.print("Detta tar bort alla dokument och chunks i MongoDB. Skriv 'ja' för att fortsätta: ");
        if (!in.hasNextLine() || !in.nextLine().strip().equalsIgnoreCase("ja")) {
            System.out.println("Avbrutet.");
            return;
        }
        search.forgetVectorIndex();   // före borttagningen, ifall den avbryts halvvägs
        int removed;
        try {
            repository.deleteAll();
        } finally {
            // Cachen töms även om borttagningen misslyckades halvvägs, så att inga
            // sparade resultat pekar på dokument som kanske redan är borttagna
            removed = search.reset();
        }
        System.out.println("[OK] Dokument och chunks borttagna"
                + (removed >= 0 ? ", " + removed + " cachade sökresultat tömda."
                : ". (Redis svarade inte. Cachen töms vid nästa sökning när Redis svarar igen.)"));
        System.out.println("     Importera igen med 'import <sökväg>'.");
    }

    // ---------------------------------------------------------------- Sökning

    private void fullTextSearch(String query) {
        if (query.isBlank()) {
            System.out.println("Användning: search <ord>, t.ex. search kanalerna");
            return;
        }
        printOutcome("FULLTEXT", query, search.fullText(query), "textScore", "");
    }

    private void vectorSearch(String query) throws IOException, InterruptedException {
        if (query.isBlank()) {
            System.out.println("Användning: vsearch <fråga>, t.ex. vsearch stad byggd på vatten");
            return;
        }
        String noHits = search.vectorMinScore() > 0
                ? " (ingen träff hade likhet över " + search.vectorMinScore() + ")"
                : "";
        printOutcome("VEKTOR", query, search.vector(query), "likhet", noHits);
    }

    private void hybridSearch(String query) throws IOException, InterruptedException {
        if (query.isBlank()) {
            System.out.println("Användning: hsearch <fråga>, t.ex. hsearch var kan man se norrsken");
            return;
        }
        printOutcome("HYBRID", query, search.hybrid(query), "hybridpoäng", "");
    }

    private void printOutcome(String type, String query, SearchService.Outcome outcome, String scoreLabel,
                              String noHitsDetail) {
        System.out.println("── " + type + ": " + query);
        // Varifrån resultatet kom avgörs först. Att Redis slutade svara efter en cacheträff
        // (till exempel när giltighetstiden hämtades) ändrar inte att resultatet kom från Redis.
        if (outcome.fromCache()) {
            System.out.printf("[CACHE HIT]  %d ms – från Redis%s%n", outcome.millis(),
                    outcome.secondsLeft() >= 0 ? ", giltig " + outcome.secondsLeft() + " s till" : "");
        } else if (!outcome.cacheAvailable()) {
            System.out.printf("[UTAN CACHE] %d ms – från MongoDB, Redis svarar inte%n", outcome.millis());
        } else {
            System.out.printf("[CACHE MISS] %d ms – från MongoDB%s%n", outcome.millis(),
                    outcome.vectorFromCache() ? ", frågevektor från Redis" : "");
        }

        List<SearchHit> hits = outcome.hits();
        if (hits.isEmpty()) {
            System.out.println("Inga träffar" + noHitsDetail + ".");
            return;
        }
        for (int i = 0; i < hits.size(); i++) {
            SearchHit hit = hits.get(i);
            System.out.printf("%d. %s (chunk %d)  %s %.3f%n", i + 1, hit.fileName(), hit.chunkIndex(),
                    scoreLabel, hit.score());
            System.out.println("   " + hit.snippet());
        }
        System.out.println("   Hela texten: show <filnamn>");
    }

    // ---------------------------------------------------------------- Redis

    private void printHistory() {
        List<String> entries = history.latest(HISTORY_SHOWN);
        if (entries.isEmpty()) {
            System.out.println("Inga sökningar än.");
            return;
        }
        System.out.println("Senaste sökningarna (nyaste först):");
        for (int i = 0; i < entries.size(); i++) {
            System.out.printf("%3d. %s%n", i + 1, entries.get(i));
        }
    }

    private void printStats() {
        System.out.println("MongoDB (just nu):");
        System.out.println("  dokument:              " + repository.countDocuments());
        System.out.println("  chunks:                " + repository.countChunks());
        System.out.println("Redis-räknare (sedan start):");
        try {
            System.out.println("  importerade dokument:  " + counter(RedisKeys.STAT_DOCUMENTS_IMPORTED));
            System.out.println("  importerade chunks:    " + counter(RedisKeys.STAT_CHUNKS_IMPORTED));
            System.out.println("  fulltextsökningar:     " + counter(RedisKeys.searchCount("search")));
            System.out.println("  vektorsökningar:       " + counter(RedisKeys.searchCount("vsearch")));
            System.out.println("  hybridsökningar:       " + counter(RedisKeys.searchCount("hsearch")));
            printHitRate(cache.info());
        } catch (StoreUnavailableException e) {
            System.out.println("  Redis svarar inte – räknarna kan inte visas.");
        }
    }

    private void cacheCommand(String argument) {
        switch (argument.toLowerCase(Locale.ROOT)) {
            case "" -> printCacheInfo();
            case "clear" -> {
                int removed = cache.clearAll();
                System.out.println("[OK] Cachen är tömd: " + removed + " poster borttagna. Nästa sökning går mot MongoDB.");
            }
            default -> System.out.println("Användning: cache eller cache clear");
        }
    }

    private void printCacheInfo() {
        SearchCache.CacheInfo info = cache.info();
        System.out.println("Cachade sökresultat:   " + info.totalResults()
                + " (fulltext " + info.fullTextResults()
                + ", vektor " + info.vectorResults()
                + ", hybrid " + info.hybridResults() + ")");
        System.out.println("Cachade frågevektorer: " + info.queryVectors());
        System.out.println("Livslängd (TTL):       sökresultat " + info.resultTtlSeconds() + " s, frågevektorer "
                + info.vectorTtlSeconds() / 3600 + " h");
        printHitRate(info);
    }

    private static void printHitRate(SearchCache.CacheInfo info) {
        long rate = info.hitRatePercent();
        System.out.printf("  cache: %d träffar, %d missar%s%n", info.hits(), info.misses(),
                rate >= 0 ? " (" + rate + " % träffar)" : "");
    }

    private long counter(String key) {
        String value = store.get(key);
        return value == null ? 0 : Long.parseLong(value);
    }

    // ---------------------------------------------------------------- System

    private void check() {
        try {
            System.out.println("[OK]  MongoDB " + mongo.ping() + " (databas '" + config.mongoDatabase() + "')");
        } catch (MongoException e) {
            lastCommandFailed = true;
            System.out.println("[FEL] MongoDB: " + e.getMessage());
        }
        try {
            System.out.println("[OK]  Redis svarar " + store.ping());
        } catch (StoreUnavailableException e) {
            lastCommandFailed = true;
            System.out.println("[FEL] Redis svarar inte – sökningar fungerar, men utan cache och historik");
        }
        try {
            float[] vector = embeddings.embed("test");
            System.out.println("[OK]  Ollama " + embeddings.model() + " ger vektorer med "
                    + vector.length + " dimensioner");
        } catch (InterruptedException e) {
            lastCommandFailed = true;
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            lastCommandFailed = true;
            System.out.println("[FEL] Ollama: " + e.getMessage()
                    + " (har modellen laddats ner med 'ollama pull " + embeddings.model() + "'?)");
        }
    }

    private static String format(Date date) {
        return date == null ? "–" : DATE.format(date.toInstant().atZone(ZoneId.systemDefault()));
    }
}
