package se.grupp.nosqlsok.cache;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import se.grupp.nosqlsok.ContainerTestBase;
import se.grupp.nosqlsok.search.SearchHit;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testar Redis-delen mot en tillfällig Redis i Docker: cache med TTL, frågevektorer,
 * tömning med SCAN och sökhistorik. Redis töms före varje test.
 */
class SearchCacheIntegrationTest extends ContainerTestBase {

    private static final List<SearchHit> HITS = List.of(
            new SearchHit("venedig.md", 0, 0.81, "Venedig ligger i en lagun…"),
            new SearchHit("amsterdam.txt", 0, 0.79, "Amsterdam är känt för sina kanaler…"));

    private SearchCache cache;
    private SearchHistory history;

    @BeforeEach
    void setUp() {
        redis.client().flushDB();
        cache = new SearchCache(redis.store(), 60);
        history = new SearchHistory(redis.store());
    }

    @Test
    @DisplayName("Första uppslaget är en miss, efter sparning en träff med samma innehåll")
    void missThenHit() {
        assertTrue(cache.getResults("search", "kanaler").isEmpty());

        cache.putResults("search", "kanaler", HITS);

        assertEquals(HITS, cache.getResults("search", "kanaler").orElseThrow());
    }

    @Test
    @DisplayName("Fulltext och vektor har separata cacheposter för samma fråga")
    void searchTypesAreSeparate() {
        cache.putResults("search", "kanaler", HITS);
        assertTrue(cache.getResults("vsearch", "kanaler").isEmpty());
    }

    @Test
    @DisplayName("Cacheposten får en TTL")
    void resultHasTtl() {
        cache.putResults("search", "kanaler", HITS);

        long secondsLeft = cache.secondsLeft("search", "kanaler");
        assertTrue(secondsLeft > 0 && secondsLeft <= 60, "TTL var " + secondsLeft);
    }

    @Test
    @DisplayName("Cacheposten försvinner när TTL har gått ut")
    void resultExpires() throws InterruptedException {
        SearchCache shortLived = new SearchCache(redis.store(), 1);
        shortLived.putResults("search", "kanaler", HITS);

        Thread.sleep(2100);

        assertTrue(shortLived.getResults("search", "kanaler").isEmpty());
    }

    @Test
    @DisplayName("Frågevektorn sparas och läses tillbaka oförändrad")
    void vectorRoundTrip() {
        float[] vector = {0.12f, -0.5f, 0.0031f, 1.0f};
        cache.putVector("var kan man se norrsken", vector);

        assertArrayEquals(vector, cache.getVector("var kan man se norrsken").orElseThrow());
    }

    @Test
    @DisplayName("Tömning tar bort sökresultat men behåller frågevektorer")
    void clearKeepsVectors() {
        cache.putResults("search", "kanaler", HITS);
        cache.putResults("vsearch", "stad på vatten", HITS);
        cache.putVector("stad på vatten", new float[]{0.1f, 0.2f});

        int removed = cache.clearResults();

        assertEquals(2, removed);
        assertTrue(cache.getResults("search", "kanaler").isEmpty());
        assertTrue(cache.getResults("vsearch", "stad på vatten").isEmpty());
        assertTrue(cache.getVector("stad på vatten").isPresent());
    }

    @Test
    @DisplayName("Översikten och tömningen fungerar mot riktig Redis (SCAN)")
    void infoAndClearAllWithRealRedis() {
        cache.putResults("search", "kanaler", HITS);
        cache.putResults("hsearch", "norrsken", HITS);
        cache.putVector("norrsken", new float[]{0.1f});

        SearchCache.CacheInfo info = cache.info();
        assertEquals(1, info.fullTextResults());
        assertEquals(1, info.hybridResults());
        assertEquals(1, info.queryVectors());

        assertEquals(3, cache.clearAll());
        assertEquals(0, cache.info().totalResults());
    }

    @Test
    @DisplayName("Historiken visar nyaste sökningen först")
    void historyNewestFirst() {
        history.add("search", "kanaler");
        history.add("vsearch", "norrsken");

        List<String> latest = history.latest(10);

        assertEquals(2, latest.size());
        assertTrue(latest.get(0).endsWith("vsearch: norrsken"));
        assertTrue(latest.get(1).endsWith("search: kanaler"));
    }

    @Test
    @DisplayName("Historiken kapas till 20 poster med LTRIM")
    void historyIsTrimmed() {
        for (int i = 1; i <= 25; i++) {
            history.add("search", "fråga " + i);
        }

        List<String> all = history.latest(100);

        assertEquals(20, all.size());
        assertTrue(all.getFirst().endsWith("fråga 25"));
        assertTrue(all.getLast().endsWith("fråga 6"));
    }
}
