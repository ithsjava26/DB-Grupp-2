package se.grupp.nosqlsok.db;

import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.JedisPooled;
import se.grupp.nosqlsok.cache.KeyValueStore;
import se.grupp.nosqlsok.cache.RedisStore;
import se.grupp.nosqlsok.config.AppConfig;

/**
 * Anslutning till Redis, som bara används för cache (med TTL), räknare och sökhistorik.
 * Resten av programmet når Redis via gränssnittet KeyValueStore, se store().
 */
public class RedisConnection implements AutoCloseable {

    private static final int TIMEOUT_MILLIS = 2000;

    private final JedisPooled jedis;
    private final KeyValueStore store;

    /** Om REDIS_PASSWORD är satt i .env loggar programmet in med det. */
    public RedisConnection(AppConfig config) {
        DefaultJedisClientConfig.Builder clientConfig = DefaultJedisClientConfig.builder()
                .connectionTimeoutMillis(TIMEOUT_MILLIS)
                .socketTimeoutMillis(TIMEOUT_MILLIS);
        if (!config.redisPassword().isEmpty()) {
            clientConfig.password(config.redisPassword());
        }
        this.jedis = new JedisPooled(new HostAndPort(config.redisHost(), config.redisPort()), clientConfig.build());
        this.store = new RedisStore(jedis);
    }

    /** Redis som nyckel-värde-lager. Fel blir StoreUnavailableException. */
    public KeyValueStore store() {
        return store;
    }

    /** Direkt åtkomst till Jedis, används bara av integrationstesterna för att tömma Redis (flushDB). */
    public JedisPooled client() {
        return jedis;
    }

    public String ping() {
        return store.ping();
    }

    @Override
    public void close() {
        jedis.close();
    }
}
