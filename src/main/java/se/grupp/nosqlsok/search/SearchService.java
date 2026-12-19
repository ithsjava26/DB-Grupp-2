package se.grupp.nosqlsok.search;

import se.grupp.nosqlsok.cache.KeyValueStore;
import se.grupp.nosqlsok.cache.RedisKeys;
import se.grupp.nosqlsok.cache.SearchCache;
import se.grupp.nosqlsok.cache.SearchHistory;
import se.grupp.nosqlsok.cache.StoreUnavailableException;
import se.grupp.nosqlsok.embedding.EmbeddingClient;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Samordnar en sökning: kolla cachen i Redis först, annars sök i MongoDB och spara
 * resultatet i cachen. Varje sökning loggas i historiken och räknas med INCR.
 *
 * Om Redis inte svarar fortsätter sökningen direkt mot MongoDB utan cache, historik
 * och räknare. Redis gör bara sökningen snabbare – MongoDB är källan till sanning.
 */
public class SearchService {

    public static final int FULLTEXT_LIMIT = 5;
    public static final int VECTOR_LIMIT = 3;
    public static final int HYBRID_LIMIT = 3;

    private final TextSearcher fullText;
    private final VectorSearcher vectorSearch;
    private final HybridSearch hybridSearch;
    private final EmbeddingClient embeddings;
    private final SearchCache cache;
    private final SearchHistory history;
    private final KeyValueStore store;
    private final double vectorMinScore;

    public SearchService(TextSearcher fullText, VectorSearcher vectorSearch, EmbeddingClient embeddings,
                         SearchCache cache, SearchHistory history, KeyValueStore store, double vectorMinScore) {
        this.fullText = fullText;
        this.vectorSearch = vectorSearch;
        this.hybridSearch = new HybridSearch(fullText, vectorSearch);
        this.embeddings = embeddings;
        this.cache = cache;
        this.history = history;
        this.store = store;
        this.vectorMinScore = vectorMinScore;
    }

    /**
     * true om en reset tömde MongoDB men Redis inte svarade, så att gamla sökresultat
     * fortfarande kan ligga kvar i cachen. Då töms cachen innan något läses från den.
     */
    private boolean invalidationPending;

    public double vectorMinScore() {
        return vectorMinScore;
    }

    /**
     * Glömmer att vektorindexet finns. Anropas INNAN samlingarna tas bort, så att
     * programmet inte litar på ett index som kanske redan har försvunnit om
     * borttagningen avbryts halvvägs.
     */
    public void forgetVectorIndex() {
        vectorSearch.forgetIndex();
    }

    /**
     * Glömmer vektorindexet och tömmer cachade sökresultat, efter att samlingarna tagits bort.
     * Svarar inte Redis kommer programmet ihåg att cachen ska tömmas, och gör det vid
     * nästa sökning när Redis svarar igen. Gamla resultat visas alltså aldrig efter en reset.
     *
     * @return antal borttagna cacheposter, eller -1 om Redis inte svarade
     */
    public int reset() {
        vectorSearch.forgetIndex();
        try {
            int removed = cache.clearResults();
            invalidationPending = false;
            return removed;
        } catch (StoreUnavailableException e) {
            invalidationPending = true;
            return -1;
        }
    }

    /** true om cachen fortfarande ska tömmas efter en reset när Redis inte svarade. */
    public boolean invalidationPending() {
        return invalidationPending;
    }

    /**
     * Startar Redis-anropen för en sökning. Väntar en tömning sedan en reset görs den
     * först. Misslyckas den hoppas cachen över i hela sökningen, så att inga gamla
     * resultat kan läsas.
     */
    private CacheAccess openCache() {
        CacheAccess redis = new CacheAccess();
        if (invalidationPending) {
            redis.run(() -> {
                cache.clearResults();
                invalidationPending = false;
            });
        }
        return redis;
    }

    /**
     * Resultatet av en sökning.
     *
     * @param fromCache       true om hela resultatet kom från Redis. Det gäller oberoende av
     *                        cacheAvailable, som bara säger om Redis svarade på alla anrop
     * @param secondsLeft     återstående TTL för cacheposten, eller -1 vid cachemiss
     * @param vectorFromCache true om frågevektorn kom från Redis i stället för Ollama
     * @param cacheAvailable  false om Redis inte svarade och sökningen gick direkt mot MongoDB
     */
    public record Outcome(List<SearchHit> hits, boolean fromCache, long millis,
                          long secondsLeft, boolean vectorFromCache, boolean cacheAvailable) {
    }

    public Outcome fullText(String query) {
        long start = System.nanoTime();
        String normalized = normalize(query);
        CacheAccess redis = openCache();
        record(redis, "search", normalized);

        Optional<List<SearchHit>> cached = redis.call(() -> cache.getResults("search", normalized), Optional.empty());
        if (cached.isPresent()) {
            return cacheHit(redis, "search", normalized, cached.get(), start);
        }
        redis.run(() -> store.increment(RedisKeys.STAT_CACHE_MISSES, 1));

        List<SearchHit> hits = fullText.search(normalized, FULLTEXT_LIMIT);
        redis.run(() -> cache.putResults("search", normalized, hits));
        return new Outcome(hits, false, elapsed(start), -1, false, redis.available());
    }

    public Outcome vector(String query) throws IOException, InterruptedException {
        long start = System.nanoTime();
        String normalized = normalize(query);
        CacheAccess redis = openCache();
        record(redis, "vsearch", normalized);

        Optional<List<SearchHit>> cached = redis.call(() -> cache.getResults("vsearch", normalized), Optional.empty());
        if (cached.isPresent()) {
            return cacheHit(redis, "vsearch", normalized, cached.get(), start);
        }
        redis.run(() -> store.increment(RedisKeys.STAT_CACHE_MISSES, 1));

        QueryVector queryVector = queryVector(redis, normalized);

        // Vektorsökning hittar alltid de närmaste texterna, även när inget egentligen passar.
        // Tröskelvärdet filtrerar bort träffar med för låg likhet.
        List<SearchHit> hits = vectorSearch.search(queryVector.values(), VECTOR_LIMIT).stream()
                .filter(hit -> hit.score() >= vectorMinScore)
                .toList();
        redis.run(() -> cache.putResults("vsearch", normalized, hits));
        return new Outcome(hits, false, elapsed(start), -1, queryVector.fromCache(), redis.available());
    }

    /**
     * Hybridsökning: fulltext och vektorsökning slås ihop efter placering (se HybridSearch).
     * Tröskelvärdet används inte här, eftersom ordningen avgörs av båda sökningarna tillsammans.
     */
    public Outcome hybrid(String query) throws IOException, InterruptedException {
        long start = System.nanoTime();
        String normalized = normalize(query);
        CacheAccess redis = openCache();
        record(redis, "hsearch", normalized);

        Optional<List<SearchHit>> cached = redis.call(() -> cache.getResults("hsearch", normalized), Optional.empty());
        if (cached.isPresent()) {
            return cacheHit(redis, "hsearch", normalized, cached.get(), start);
        }
        redis.run(() -> store.increment(RedisKeys.STAT_CACHE_MISSES, 1));

        QueryVector queryVector = queryVector(redis, normalized);
        List<SearchHit> hits = hybridSearch.search(normalized, queryVector.values(), HYBRID_LIMIT);
        redis.run(() -> cache.putResults("hsearch", normalized, hits));
        return new Outcome(hits, false, elapsed(start), -1, queryVector.fromCache(), redis.available());
    }

    private Outcome cacheHit(CacheAccess redis, String type, String normalized, List<SearchHit> hits, long start) {
        redis.run(() -> store.increment(RedisKeys.STAT_CACHE_HITS, 1));
        long secondsLeft = redis.call(() -> cache.secondsLeft(type, normalized), -1L);
        // Resultatet kom från Redis även om ett senare anrop (till exempel TTL) misslyckades.
        // Ingen frågevektor behövdes, så vectorFromCache är false.
        return new Outcome(hits, true, elapsed(start), secondsLeft, false, redis.available());
    }

    private void record(CacheAccess redis, String type, String query) {
        redis.run(() -> history.add(type, query));
        redis.run(() -> store.increment(RedisKeys.searchCount(type), 1));
    }

    private record QueryVector(float[] values, boolean fromCache) {
    }

    /** Hämtar frågans vektor från Redis, eller från Ollama om den inte finns cachad. */
    private QueryVector queryVector(CacheAccess redis, String normalized) throws IOException, InterruptedException {
        Optional<float[]> cached = redis.call(() -> cache.getVector(normalized), Optional.empty());
        if (cached.isPresent()) {
            return new QueryVector(cached.get(), true);
        }
        float[] vector = embeddings.embed(normalized);
        redis.run(() -> cache.putVector(normalized, vector));
        return new QueryVector(vector, false);
    }

    /**
     * Normaliserar frågan så att små skillnader inte ger olika cacheposter:
     * "Var kan man se norrsken? " och "var kan man se norrsken" blir samma fråga.
     */
    static String normalize(String query) {
        return query.strip()
                .replaceAll("[?!.,;:]+$", "")
                .replaceAll("\\s+", " ")
                .strip()
                .toLowerCase(Locale.ROOT);
    }

    private static long elapsed(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    /**
     * Anropar Redis under en sökning. Svarar Redis inte på ett anrop hoppas resten av
     * Redis-anropen i samma sökning över, så att användaren inte får vänta på flera
     * timeouts. Sökningen fortsätter då direkt mot MongoDB.
     */
    private static final class CacheAccess {

        private boolean failed;

        <T> T call(Supplier<T> action, T fallback) {
            if (failed) {
                return fallback;
            }
            try {
                return action.get();
            } catch (StoreUnavailableException e) {
                failed = true;
                return fallback;
            }
        }

        void run(Runnable action) {
            call(() -> {
                action.run();
                return null;
            }, null);
        }

        boolean available() {
            return !failed;
        }
    }
}
