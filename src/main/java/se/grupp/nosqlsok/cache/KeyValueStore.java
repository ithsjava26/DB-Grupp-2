package se.grupp.nosqlsok.cache;

import java.util.List;

/**
 * De operationer programmet behöver från Redis, samlade i ett gränssnitt.
 *
 * Det gör att resten av koden inte är bunden till Jedis, och att testerna kan
 * använda ett lager i minnet i stället för en riktig Redis-server. Om Redis
 * inte svarar kastas StoreUnavailableException.
 */
public interface KeyValueStore {

    /** Värdet för nyckeln, eller null om den inte finns (eller har gått ut). */
    String get(String key);

    /** Sparar ett värde som tas bort automatiskt efter angivet antal sekunder (SETEX). */
    void setWithTtl(String key, String value, long ttlSeconds);

    /** Sekunder kvar tills nyckeln tas bort, eller ett negativt tal om den saknas (TTL). */
    long secondsLeft(String key);

    /** Räknar upp ett tal och returnerar det nya värdet (INCRBY). */
    long increment(String key, long amount);

    /** Lägger ett värde först i en lista och kapar listan till maxLength (LPUSH + LTRIM). */
    void pushCapped(String listKey, String value, int maxLength);

    /** De första count värdena i en lista (LRANGE). */
    List<String> range(String listKey, int count);

    /** Antal nycklar som matchar mönstret, t.ex. "nosqlsok:cache:*" (SCAN). */
    int countMatching(String pattern);

    /** Tar bort alla nycklar som matchar mönstret och returnerar antalet (SCAN + DEL). */
    int deleteMatching(String pattern);

    /** Kontrollerar att servern svarar (PING). */
    String ping();
}
