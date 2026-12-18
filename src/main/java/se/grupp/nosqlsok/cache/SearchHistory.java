package se.grupp.nosqlsok.cache;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Sökhistorik som en Redis-lista. LPUSH lägger den senaste sökningen först
 * och LTRIM kapar listan så att den aldrig blir längre än MAX_ENTRIES.
 */
public class SearchHistory {

    public static final int MAX_ENTRIES = 20;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final KeyValueStore store;

    public SearchHistory(KeyValueStore store) {
        this.store = store;
    }

    public void add(String type, String query) {
        store.pushCapped(RedisKeys.HISTORY, LocalDateTime.now().format(TIME) + "  " + type + ": " + query,
                MAX_ENTRIES);
    }

    public List<String> latest(int count) {
        return store.range(RedisKeys.HISTORY, count);
    }
}
