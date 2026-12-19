package se.grupp.nosqlsok.search;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import se.grupp.nosqlsok.cache.InMemoryStore;
import se.grupp.nosqlsok.cache.RedisKeys;
import se.grupp.nosqlsok.cache.SearchCache;
import se.grupp.nosqlsok.cache.SearchHistory;
import se.grupp.nosqlsok.cache.StoreUnavailableException;
import se.grupp.nosqlsok.embedding.EmbeddingClient;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Enhetstester för SearchService med låtsasobjekt i stället för MongoDB, Redis och Ollama.
 *
 * Testerna kontrollerar inte bara svaren utan också vilka tjänster som anropas:
 * vid en cacheträff ska varken MongoDB eller Ollama användas.
 */
class SearchServiceTest {

    private static final List<SearchHit> TEXT_HITS = List.of(
            new SearchHit("venedig.md", 0, 0.9, "…kanaler och broar…"),
            new SearchHit("amsterdam.txt", 0, 0.7, "…grachten…"));
    private static final List<SearchHit> VECTOR_HITS = List.of(
            new SearchHit("venedig.md", 0, 0.81, "Venedig ligger i en lagun…"),
            new SearchHit("stockholm.md", 0, 0.78, "Stockholm är byggd på öar…"),
            new SearchHit("kiruna.md", 1, 0.70, "Norrsken…"));

    private FakeTextSearcher textSearcher;
    private FakeVectorSearcher vectorSearcher;
    private FakeEmbeddingClient embeddings;
    private InMemoryStore store;

    @BeforeEach
    void setUp() {
        textSearcher = new FakeTextSearcher();
        vectorSearcher = new FakeVectorSearcher();
        embeddings = new FakeEmbeddingClient();
        store = new InMemoryStore();
    }

    private SearchService service(double minScore) {
        return new SearchService(textSearcher, vectorSearcher, embeddings,
                new SearchCache(store, 300), new SearchHistory(store), store, minScore);
    }

    // ------------------------------------------------------------ Fulltext

    @Test
    @DisplayName("Fulltext: cachemiss söker i databasen och sparar resultatet")
    void fullTextMissSearchesDatabase() {
        SearchService.Outcome outcome = service(0).fullText("kanaler");

        assertFalse(outcome.fromCache());
        assertTrue(outcome.cacheAvailable());
        assertEquals(TEXT_HITS, outcome.hits());
        assertEquals(1, textSearcher.calls);
    }

    @Test
    @DisplayName("Fulltext: cacheträff anropar inte databasen")
    void fullTextHitSkipsDatabase() {
        SearchService service = service(0);
        service.fullText("kanaler");

        SearchService.Outcome second = service.fullText("kanaler");

        assertTrue(second.fromCache());
        assertEquals(TEXT_HITS, second.hits());
        assertEquals(1, textSearcher.calls, "Databasen ska bara ha anropats första gången");
        assertEquals(300, second.secondsLeft());
    }

    @Test
    @DisplayName("Samma fråga skriven annorlunda träffar samma cachepost")
    void normalizedQueryHitsCache() {
        SearchService service = service(0);
        service.fullText("kanaler");

        assertTrue(service.fullText("  KANALER? ").fromCache());
    }

    // ------------------------------------------------------------ Vektor

    @Test
    @DisplayName("Vektor: cachemiss anropar både Ollama och databasen")
    void vectorMissCallsOllamaAndDatabase() throws Exception {
        SearchService.Outcome outcome = service(0).vector("stad på vatten");

        assertFalse(outcome.fromCache());
        assertFalse(outcome.vectorFromCache());
        assertEquals(1, embeddings.calls);
        assertEquals(1, vectorSearcher.calls);
    }

    @Test
    @DisplayName("Vektor: cacheträff anropar varken Ollama eller databasen")
    void vectorHitSkipsOllamaAndDatabase() throws Exception {
        SearchService service = service(0);
        service.vector("stad på vatten");

        SearchService.Outcome second = service.vector("stad på vatten");

        assertTrue(second.fromCache());
        assertEquals(1, embeddings.calls, "Ollama ska inte anropas vid cacheträff");
        assertEquals(1, vectorSearcher.calls, "MongoDB ska inte anropas vid cacheträff");
    }

    @Test
    @DisplayName("Vektor: sparad frågevektor återanvänds när resultatcachen har tömts")
    void cachedQueryVectorIsReused() throws Exception {
        SearchService service = service(0);
        service.vector("stad på vatten");
        new SearchCache(store, 300).clearResults();

        SearchService.Outcome outcome = service.vector("stad på vatten");

        assertFalse(outcome.fromCache());
        assertTrue(outcome.vectorFromCache());
        assertEquals(1, embeddings.calls, "Frågevektorn ska komma från cachen, inte från Ollama");
        assertEquals(2, vectorSearcher.calls);
    }

    @Test
    @DisplayName("Vektor: tröskelvärdet tar bort svaga träffar")
    void thresholdFiltersHits() throws Exception {
        List<SearchHit> hits = service(0.75).vector("stad på vatten").hits();

        assertEquals(2, hits.size());
        assertTrue(hits.stream().allMatch(hit -> hit.score() >= 0.75));
    }

    // ------------------------------------------------------------ Hybrid

    @Test
    @DisplayName("Hybrid: använder både fulltext och vektor, och cachas")
    void hybridUsesBothAndIsCached() throws Exception {
        SearchService service = service(0);

        SearchService.Outcome first = service.hybrid("kanaler");
        SearchService.Outcome second = service.hybrid("kanaler");

        assertEquals("venedig.md", first.hits().getFirst().fileName(), "Venedig finns först i båda listorna");
        assertTrue(second.fromCache());
        assertEquals(1, textSearcher.calls);
        assertEquals(1, vectorSearcher.calls);
    }

    // ------------------------------------------------------------ Redis nere

    @Test
    @DisplayName("Redis nere: fulltext fungerar ändå, direkt mot databasen")
    void fullTextWorksWithoutRedis() {
        store.setDown(true);

        SearchService.Outcome outcome = service(0).fullText("kanaler");

        assertFalse(outcome.cacheAvailable());
        assertFalse(outcome.fromCache());
        assertEquals(TEXT_HITS, outcome.hits());
    }

    @Test
    @DisplayName("Redis nere: vektorsökning fungerar ändå, med vektor från Ollama")
    void vectorWorksWithoutRedis() throws Exception {
        store.setDown(true);

        SearchService.Outcome outcome = service(0).vector("stad på vatten");

        assertFalse(outcome.cacheAvailable());
        assertEquals(3, outcome.hits().size());
        assertEquals(1, embeddings.calls);
    }

    @Test
    @DisplayName("Redis nere: bara ett försök per sökning, så att användaren inte väntar på flera timeouts")
    void onlyOneRedisAttemptWhenDown() {
        store.setDown(true);

        service(0).fullText("kanaler");

        assertEquals(1, store.calls());
    }

    @Test
    @DisplayName("Redis åter uppe: nästa sökning använder cachen igen")
    void cacheWorksAgainWhenRedisIsBack() {
        SearchService service = service(0);
        store.setDown(true);
        service.fullText("kanaler");

        store.setDown(false);
        SearchService.Outcome outcome = service.fullText("kanaler");

        assertTrue(outcome.cacheAvailable());
        assertFalse(outcome.fromCache(), "Inget sparades medan Redis var nere");
        assertTrue(service.fullText("kanaler").fromCache());
    }

    @Test
    @DisplayName("Reset när Redis är nere: gamla resultat visas inte när Redis svarar igen")
    void pendingInvalidationAfterFailedReset() {
        SearchService service = service(0);
        service.fullText("kanaler");                       // sparas i cachen
        store.setDown(true);

        assertEquals(-1, service.reset());
        assertTrue(service.invalidationPending());

        store.setDown(false);
        SearchService.Outcome outcome = service.fullText("kanaler");

        assertFalse(outcome.fromCache(), "Cachen ska ha tömts före läsningen");
        assertFalse(service.invalidationPending());
        assertEquals(2, textSearcher.calls);
    }

    @Test
    @DisplayName("Reset när Redis fortfarande är nere: cachen läses inte, tömningen väntar kvar")
    void pendingInvalidationWaitsWhileRedisIsDown() {
        SearchService service = service(0);
        service.fullText("kanaler");
        store.setDown(true);
        service.reset();

        SearchService.Outcome outcome = service.fullText("kanaler");

        assertFalse(outcome.fromCache());
        assertTrue(service.invalidationPending());
    }

    @Test
    @DisplayName("Cacheträff räknas som träff även om Redis slutar svara direkt efteråt")
    void cacheHitKeepsProvenance() {
        // Redis svarar på allt utom frågan om giltighetstid, som kommer efter läsningen
        InMemoryStore flaky = new InMemoryStore() {
            @Override
            public long secondsLeft(String key) {
                throw new StoreUnavailableException("Redis svarar inte (test)", null);
            }
        };
        SearchService service = new SearchService(textSearcher, vectorSearcher, embeddings,
                new SearchCache(flaky, 300), new SearchHistory(flaky), flaky, 0);
        service.fullText("kanaler");

        SearchService.Outcome outcome = service.fullText("kanaler");

        assertTrue(outcome.fromCache(), "Resultatet kom från Redis");
        assertFalse(outcome.cacheAvailable(), "Redis slutade svara under sökningen");
        assertFalse(outcome.vectorFromCache(), "Ingen frågevektor behövdes vid en cacheträff");
    }

    // ------------------------------------------------------------ Historik och räknare

    @Test
    @DisplayName("Sökningar loggas i historiken och räknas")
    void historyAndCounters() throws Exception {
        SearchService service = service(0);
        service.fullText("kanaler");
        service.fullText("kanaler");
        service.vector("norrsken");

        assertEquals(3, new SearchHistory(store).latest(10).size());
        assertEquals("2", store.get(RedisKeys.searchCount("search")));
        assertEquals("1", store.get(RedisKeys.searchCount("vsearch")));
        assertEquals("1", store.get(RedisKeys.STAT_CACHE_HITS));
        assertEquals("2", store.get(RedisKeys.STAT_CACHE_MISSES));
    }

    // ------------------------------------------------------------ Låtsasobjekt

    private static final class FakeTextSearcher implements TextSearcher {
        int calls;

        @Override
        public List<SearchHit> search(String query, int limit) {
            calls++;
            return TEXT_HITS;
        }
    }

    private static final class FakeVectorSearcher implements VectorSearcher {
        int calls;

        @Override
        public List<SearchHit> search(float[] queryVector, int limit) {
            calls++;
            return VECTOR_HITS;
        }

        @Override
        public void forgetIndex() {
        }
    }

    private static final class FakeEmbeddingClient implements EmbeddingClient {
        int calls;

        @Override
        public float[] embed(String text) {
            calls++;
            return new float[]{0.1f, 0.2f, 0.3f};
        }

        @Override
        public String model() {
            return "låtsasmodell";
        }
    }
}
