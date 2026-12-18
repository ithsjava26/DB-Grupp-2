package se.grupp.nosqlsok.cache;

import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.exceptions.JedisException;
import redis.clients.jedis.params.ScanParams;
import redis.clients.jedis.resps.ScanResult;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * KeyValueStore som använder Redis via Jedis.
 *
 * Alla fel från Jedis görs om till StoreUnavailableException, så att resten av
 * programmet bara behöver känna till ett enda undantag. SCAN används i stället för
 * KEYS, eftersom KEYS låser Redis medan alla nycklar gås igenom.
 */
public class RedisStore implements KeyValueStore {

    private static final int SCAN_BATCH = 100;

    private final JedisPooled jedis;

    public RedisStore(JedisPooled jedis) {
        this.jedis = jedis;
    }

    @Override
    public String get(String key) {
        return call(() -> jedis.get(key));
    }

    @Override
    public void setWithTtl(String key, String value, long ttlSeconds) {
        call(() -> jedis.setex(key, ttlSeconds, value));
    }

    @Override
    public long secondsLeft(String key) {
        return call(() -> jedis.ttl(key));
    }

    @Override
    public long increment(String key, long amount) {
        return call(() -> jedis.incrBy(key, amount));
    }

    @Override
    public void pushCapped(String listKey, String value, int maxLength) {
        if (maxLength < 1) {
            // LTRIM med 0 till -1 skulle tömma listan efter att posten lagts till
            throw new IllegalArgumentException("maxLength måste vara minst 1, men är " + maxLength);
        }
        call(() -> {
            jedis.lpush(listKey, value);
            return jedis.ltrim(listKey, 0, maxLength - 1);
        });
    }

    @Override
    public List<String> range(String listKey, int count) {
        if (count < 0) {
            throw new IllegalArgumentException("count får inte vara negativt, men är " + count);
        }
        if (count == 0) {
            return List.of();   // LRANGE 0 till -1 skulle annars ge hela listan
        }
        return call(() -> jedis.lrange(listKey, 0, count - 1));
    }

    @Override
    public int countMatching(String pattern) {
        return call(() -> {
            // SCAN kan returnera samma nyckel mer än en gång, så nycklarna samlas i en mängd
            Set<String> keys = new HashSet<>();
            String cursor = ScanParams.SCAN_POINTER_START;
            ScanParams params = new ScanParams().match(pattern).count(SCAN_BATCH);
            do {
                ScanResult<String> page = jedis.scan(cursor, params);
                keys.addAll(page.getResult());
                cursor = page.getCursor();
            } while (!ScanParams.SCAN_POINTER_START.equals(cursor));
            return keys.size();
        });
    }

    @Override
    public int deleteMatching(String pattern) {
        return call(() -> {
            int removed = 0;
            String cursor = ScanParams.SCAN_POINTER_START;
            ScanParams params = new ScanParams().match(pattern).count(SCAN_BATCH);
            do {
                ScanResult<String> page = jedis.scan(cursor, params);
                for (String key : page.getResult()) {
                    removed += (int) jedis.del(key);
                }
                cursor = page.getCursor();
            } while (!ScanParams.SCAN_POINTER_START.equals(cursor));
            return removed;
        });
    }

    @Override
    public String ping() {
        return call(jedis::ping);
    }

    private static <T> T call(Supplier<T> action) {
        try {
            return action.get();
        } catch (JedisException e) {
            throw new StoreUnavailableException("Redis svarar inte: " + e.getMessage(), e);
        }
    }
}
