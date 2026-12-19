package se.grupp.nosqlsok.search;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import se.grupp.nosqlsok.ContainerTestBase;
import se.grupp.nosqlsok.cache.RedisKeys;
import se.grupp.nosqlsok.cache.SearchCache;
import se.grupp.nosqlsok.cache.SearchHistory;
import se.grupp.nosqlsok.ingest.Chunker;
import se.grupp.nosqlsok.ingest.FileImporter;
import se.grupp.nosqlsok.repository.DocumentRepository;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testar hela sökkedjan mot tillfälliga databaser: fulltext och vektorsökning i
 * MongoDB Atlas Local, med cache och räknare i Redis.
 *
 * Tre korta texter importeras en gång för hela klassen. Vektorerna kommer från
 * låtsasmodellen WordCountEmbeddingClient, som räknar ord. Den första vektorsökningen
 * skapar vektorindexet i containern och kan ta upp till en minut.
 */
class SearchServiceIntegrationTest extends ContainerTestBase {

    @TempDir
    static Path dir;

    private static DocumentRepository repository;
    private static VectorSearch vectorSearch;
    private SearchService service;

    @BeforeAll
    static void importTestData() throws IOException {
        Files.writeString(dir.resolve("vatten.txt"), "Staden är byggd på öar i en lagun. Det finns hundratals "
                + "kanaler och broar, och invånarna tar sig fram med båt och gondol i stället för med bil.");
        Files.writeString(dir.resolve("arktis.txt"), "Staden ligger långt norr om polcirkeln. Vintrarna är "
                + "kalla och mörka, och på natten kan man se norrsken dansa i grönt över himlen.");
        Files.writeString(dir.resolve("oken.txt"), "Staden ligger i öknen. Det är varmt och torrt nästan "
                + "hela året, och runt staden finns sanddyner och kameler.");

        repository = new DocumentRepository(mongo.database());
        repository.deleteAll();
        redis.client().flushDB();
        SearchCache cache = new SearchCache(redis.store(), 60);
        new FileImporter(repository, new Chunker(150, 20), embeddings, redis.store(), cache)
                .importPath(dir.toString());

        vectorSearch = new VectorSearch(mongo.database());
    }

    @BeforeEach
    void setUp() {
        redis.client().flushDB();
        service = createService(0.0);
    }

    private SearchService createService(double minScore) {
        return new SearchService(new FullTextSearch(mongo.database()), vectorSearch, embeddings,
                new SearchCache(redis.store(), 60), new SearchHistory(redis.store()), redis.store(), minScore);
    }

    @Test
    @DisplayName("Fulltext hittar böjd form: \"kanalerna\" hittar texten med \"kanaler\"")
    void fullTextFindsInflectedForm() {
        SearchService.Outcome outcome = service.fullText("kanalerna");

        assertFalse(outcome.fromCache());
        assertEquals("vatten.txt", outcome.hits().getFirst().fileName());
    }

    @Test
    @DisplayName("Andra fulltextsökningen kommer från cachen med samma resultat")
    void secondFullTextSearchIsCached() {
        SearchService.Outcome first = service.fullText("kanalerna");
        SearchService.Outcome second = service.fullText("kanalerna");

        assertFalse(first.fromCache());
        assertTrue(second.fromCache());
        assertEquals(first.hits(), second.hits());
        assertTrue(second.secondsLeft() > 0);
    }

    @Test
    @DisplayName("Samma fråga skriven annorlunda ger cacheträff")
    void normalizedQueryHitsCache() {
        service.fullText("kanalerna");
        assertTrue(service.fullText("  Kanalerna? ").fromCache());
    }

    @Test
    @DisplayName("Fulltext utan träff ger tom lista")
    void fullTextNoHits() {
        assertTrue(service.fullText("pingviner").hits().isEmpty());
    }

    @Test
    @DisplayName("Vektorsökningen hittar texten vars vektor ligger närmast frågans")
    void vectorSearchFindsClosestText() throws Exception {
        assertEquals("arktis.txt", service.vector("var kan man se norrsken").hits().getFirst().fileName());
        assertEquals("vatten.txt", service.vector("stad där man åker båt i stället för bil")
                .hits().getFirst().fileName());
        assertEquals("oken.txt", service.vector("ett hett och torrt landskap").hits().getFirst().fileName());
    }

    @Test
    @DisplayName("Andra vektorsökningen kommer från cachen")
    void secondVectorSearchIsCached() throws Exception {
        SearchService.Outcome first = service.vector("var kan man se norrsken");
        SearchService.Outcome second = service.vector("var kan man se norrsken");

        assertFalse(first.fromCache());
        assertTrue(second.fromCache());
        assertEquals(first.hits(), second.hits());
    }

    @Test
    @DisplayName("Frågevektorn återanvänds från Redis när resultatcachen har tömts")
    void queryVectorIsReused() throws Exception {
        SearchCache cache = new SearchCache(redis.store(), 60);
        service.vector("var kan man se norrsken");
        cache.clearResults();

        SearchService.Outcome outcome = service.vector("var kan man se norrsken");

        assertFalse(outcome.fromCache());
        assertTrue(outcome.vectorFromCache(), "Frågevektorn ska komma från Redis, inte Ollama");
    }

    @Test
    @DisplayName("Tröskelvärdet filtrerar bort svaga vektorträffar")
    void thresholdFiltersWeakHits() throws Exception {
        SearchService strict = createService(0.99);
        assertTrue(strict.vector("var kan man se norrsken").hits().isEmpty());
    }

    @Test
    @DisplayName("Hybridsökning hittar rätt text och visar var träffen kom ifrån")
    void hybridSearchFindsAndShowsOrigin() throws Exception {
        SearchHit first = service.hybrid("var kan man se norrsken").hits().getFirst();

        assertEquals("arktis.txt", first.fileName());
        assertTrue(first.snippet().startsWith("[fulltext 1, vektor 1]"), first.snippet());
    }

    @Test
    @DisplayName("Andra hybridsökningen kommer från cachen")
    void secondHybridSearchIsCached() throws Exception {
        service.hybrid("var kan man se norrsken");
        assertTrue(service.hybrid("Var kan man se norrsken?").fromCache());
    }

    @Test
    @DisplayName("Sökningar loggas i historiken och räknas med INCR")
    void historyAndCounters() throws Exception {
        service.fullText("kanalerna");
        service.fullText("kanalerna");
        service.vector("var kan man se norrsken");

        assertEquals(3, new SearchHistory(redis.store()).latest(10).size());
        assertEquals("2", redis.store().get(RedisKeys.searchCount("search")));
        assertEquals("1", redis.store().get(RedisKeys.searchCount("vsearch")));
        assertEquals("1", redis.store().get(RedisKeys.STAT_CACHE_HITS));
        assertEquals("2", redis.store().get(RedisKeys.STAT_CACHE_MISSES));
    }
}
