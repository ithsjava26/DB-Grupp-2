package se.grupp.nosqlsok.db;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import se.grupp.nosqlsok.ContainerTestBase;
import se.grupp.nosqlsok.cache.KeyValueStore;
import se.grupp.nosqlsok.cache.StoreUnavailableException;
import se.grupp.nosqlsok.config.AppConfig;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testar anslutningarna och Redis-lagret mot tillfälliga databaser i Docker.
 */
class ConnectionsIntegrationTest extends ContainerTestBase {

    private KeyValueStore store;

    @BeforeEach
    void setUp() {
        redis.client().flushDB();
        store = redis.store();
    }

    @Test
    @DisplayName("MongoDB svarar och loggar in med användare och lösenord")
    void mongoResponds() {
        String version = mongo.ping();
        assertFalse(version.isBlank());
    }

    @Test
    @DisplayName("Redis svarar på PING")
    void redisResponds() {
        assertEquals("PONG", redis.ping());
    }

    @Test
    @DisplayName("Värde med livslängd sparas, läses och har TTL")
    void valueWithTtl() {
        store.setWithTtl("nosqlsok:test", "hej", 60);

        assertEquals("hej", store.get("nosqlsok:test"));
        long secondsLeft = store.secondsLeft("nosqlsok:test");
        assertTrue(secondsLeft > 0 && secondsLeft <= 60, "TTL var " + secondsLeft);
    }

    @Test
    @DisplayName("Nyckel som saknas ger null")
    void missingKeyIsNull() {
        assertNull(store.get("nosqlsok:finns-inte"));
    }

    @Test
    @DisplayName("Räknare ökar med INCRBY")
    void counterIncrements() {
        store.increment("nosqlsok:stats:test", 1);
        assertEquals(5, store.increment("nosqlsok:stats:test", 4));
    }

    @Test
    @DisplayName("Lista får nyaste först och kapas till maxlängden (LPUSH + LTRIM)")
    void cappedList() {
        for (int i = 1; i <= 5; i++) {
            store.pushCapped("nosqlsok:lista", "post " + i, 3);
        }
        assertEquals(List.of("post 5", "post 4", "post 3"), store.range("nosqlsok:lista", 10));
    }

    @Test
    @DisplayName("Noll poster ger en tom lista, inte hela listan")
    void zeroCountGivesEmptyList() {
        store.pushCapped("nosqlsok:lista", "post 1", 3);

        assertEquals(List.of(), store.range("nosqlsok:lista", 0));
        assertThrows(IllegalArgumentException.class, () -> store.range("nosqlsok:lista", -1));
    }

    @Test
    @DisplayName("Maxlängd under 1 stoppas innan något läggs till i listan")
    void invalidMaxLengthIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> store.pushCapped("nosqlsok:lista", "post", 0));
        assertEquals(List.of(), store.range("nosqlsok:lista", 10));
    }

    @Test
    @DisplayName("Många nycklar räknas exakt en gång var, även över flera SCAN-sidor")
    void manyKeysAreCountedOnce() {
        for (int i = 0; i < 1500; i++) {
            store.setWithTtl("nosqlsok:cache:" + i, "x", 60);
        }

        assertEquals(1500, store.countMatching("nosqlsok:cache:*"));
    }

    @Test
    @DisplayName("Nycklar räknas och tas bort med mönster (SCAN), andra nycklar lämnas kvar")
    void countAndDeleteByPattern() {
        store.setWithTtl("nosqlsok:cache:a", "1", 60);
        store.setWithTtl("nosqlsok:cache:b", "2", 60);
        store.setWithTtl("nosqlsok:annat", "3", 60);

        assertEquals(2, store.countMatching("nosqlsok:cache:*"));
        assertEquals(2, store.deleteMatching("nosqlsok:cache:*"));
        assertEquals(0, store.countMatching("nosqlsok:cache:*"));
        assertEquals("3", store.get("nosqlsok:annat"));
    }

    @Test
    @DisplayName("Redis som inte svarar ger StoreUnavailableException och inget Jedis-fel")
    void unreachableRedisGivesOwnException() {
        AppConfig wrongPort = AppConfig.from(Map.of(
                "MONGO_USER", "används-inte",
                "MONGO_PASSWORD", "används-inte",
                "REDIS_PORT", "1")::get);

        try (RedisConnection unreachable = new RedisConnection(wrongPort)) {
            assertThrows(StoreUnavailableException.class, unreachable::ping);
        }
    }
}
