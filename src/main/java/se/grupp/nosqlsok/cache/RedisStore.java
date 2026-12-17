package se.grupp.nosqlsok.cache;

import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.exceptions.JedisException;
import redis.clients.jedis.params.ScanParams;
import redis.clients.jedis.resps.ScanResult;

import java.util.List;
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
        call(() -> {
            jedis.lpush(listKey, value);
            return jedis.ltrim(listKey, 0, maxLength - 1);
        });
    }

    @Override
    public List<String> range(String listKey, int count) {
        return call(() -> jedis.lrange(listKey, 0, count - 1));
    }

    @Override
    public int countMatching(String pattern) {
        return call(() -> {
            int count = 0;
            String cursor = ScanParams.SCAN_POINTER_START;
            ScanParams params = new ScanParams().match(pattern).count(SCAN_BATCH);
            do {
                ScanResult<String> page = jedis.scan(cursor, params);
                count += page.getResult().size();
                cursor = page.getCursor();
            } while (!ScanParams.SCAN_POINTER_START.equals(cursor));
            return count;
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
