package se.grupp.nosqlsok.cache;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import se.grupp.nosqlsok.search.SearchHit;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Enhetstester för cachen och nyckelnamnen, med ett lager i minnet i stället för Redis.
 */
class SearchCacheTest {

    private static final List<SearchHit> HITS = List.of(new SearchHit("venedig.md", 0, 0.8, "…"));

    private InMemoryStore store;
    private SearchCache cache;

    @BeforeEach
    void setUp() {
        store = new InMemoryStore();
        cache = new SearchCache(store, 300);
    }

    @Test
    @DisplayName("Alla nycklar börjar med nosqlsok:")
    void keysAreNamespaced() {
        assertTrue(RedisKeys.result("search", "db|modell|0.75", "kanaler").startsWith("nosqlsok:cache:search:"));
        assertTrue(RedisKeys.queryVector("bge-m3", "kanaler").startsWith("nosqlsok:qvec:"));
        assertTrue(RedisKeys.HISTORY.startsWith("nosqlsok:"));
        assertTrue(RedisKeys.STAT_CACHE_HITS.startsWith("nosqlsok:stats:"));
    }

    @Test
    @DisplayName("Nyckeln har samma längd oavsett hur lång frågan är")
    void keyLengthIsFixed() {
        assertEquals(RedisKeys.result("search", "db", "a").length(),
                RedisKeys.result("search", "db", "en mycket lång fråga ".repeat(50)).length());
    }

    @Test
    @DisplayName("Olika inställningar ger olika cachenycklar för samma fråga")
    void contextIsPartOfResultKey() {
        assertNotEquals(RedisKeys.result("vsearch", "nosqlsok|bge-m3|0.75", "kanaler"),
                RedisKeys.result("vsearch", "nosqlsok|bge-m3|0.8", "kanaler"));
        assertNotEquals(RedisKeys.result("search", "nosqlsok|bge-m3|0.75", "kanaler"),
                RedisKeys.result("search", "testdb|bge-m3|0.75", "kanaler"));
    }

    @Test
    @DisplayName("Ett resultat sparat med andra inställningar hittas inte")
    void otherContextDoesNotShareResults() {
        SearchCache other = new SearchCache(store, 300, "annan-databas", "test");
        cache.putResults("search", "kanaler", HITS);

        assertTrue(cache.getResults("search", "kanaler").isPresent());
        assertTrue(other.getResults("search", "kanaler").isEmpty());
    }

    @Test
    @DisplayName("En frågevektor från en modell används inte med en annan modell")
    void otherModelDoesNotShareVectors() {
        SearchCache otherModel = new SearchCache(store, 300, "test", "annan-modell");
        cache.putVector("norrsken", new float[]{0.1f});

        assertTrue(cache.getVector("norrsken").isPresent());
        assertTrue(otherModel.getVector("norrsken").isEmpty());
    }

    @Test
    @DisplayName("Översikten räknar sökresultat per typ och frågevektorer")
    void infoCountsEntries() {
        cache.putResults("search", "kanaler", HITS);
        cache.putResults("vsearch", "stad på vatten", HITS);
        cache.putResults("vsearch", "norrsken", HITS);
        cache.putVector("norrsken", new float[]{0.1f});

        SearchCache.CacheInfo info = cache.info();

        assertEquals(1, info.fullTextResults());
        assertEquals(2, info.vectorResults());
        assertEquals(0, info.hybridResults());
        assertEquals(3, info.totalResults());
        assertEquals(1, info.queryVectors());
        assertEquals(300, info.resultTtlSeconds());
    }

    @Test
    @DisplayName("Andel träffar räknas ut, och är -1 när inga sökningar gjorts")
    void hitRate() {
        assertEquals(-1, cache.info().hitRatePercent());

        store.increment(RedisKeys.STAT_CACHE_HITS, 1);
        store.increment(RedisKeys.STAT_CACHE_MISSES, 3);

        assertEquals(25, cache.info().hitRatePercent());
    }

    @Test
    @DisplayName("clearResults behåller frågevektorerna, clearAll tar bort allt")
    void clearResultsVersusClearAll() {
        cache.putResults("search", "kanaler", HITS);
        cache.putVector("norrsken", new float[]{0.1f});

        assertEquals(1, cache.clearResults());
        assertTrue(cache.getVector("norrsken").isPresent());

        cache.putResults("search", "kanaler", HITS);
        assertEquals(2, cache.clearAll());
        assertTrue(cache.getVector("norrsken").isEmpty());
    }

    @Test
    @DisplayName("Räknare och historik påverkas inte av att cachen töms")
    void clearKeepsCountersAndHistory() {
        store.increment(RedisKeys.STAT_CACHE_HITS, 5);
        new SearchHistory(store).add("search", "kanaler");

        cache.clearAll();

        assertEquals("5", store.get(RedisKeys.STAT_CACHE_HITS));
        assertEquals(1, new SearchHistory(store).latest(10).size());
    }

    @Test
    @DisplayName("Trasig cachepost behandlas som en miss")
    void brokenEntryIsMiss() {
        store.setWithTtl(RedisKeys.result("search", "test", "kanaler"), "{inte json", 300);
        assertTrue(cache.getResults("search", "kanaler").isEmpty());
    }
}
