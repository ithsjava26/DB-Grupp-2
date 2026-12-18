package se.grupp.nosqlsok.cache;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Ett KeyValueStore i minnet, som ersätter Redis i enhetstesterna.
 *
 * Med setDown(true) beter det sig som en Redis-server som inte svarar: varje anrop
 * kastar StoreUnavailableException. Livslängd (TTL) sparas men räknas inte ner.
 */
public class InMemoryStore implements KeyValueStore {

    private final Map<String, String> values = new HashMap<>();
    private final Map<String, Long> ttls = new HashMap<>();
    private final Map<String, LinkedList<String>> lists = new HashMap<>();
    private boolean down;
    private int calls;

    public void setDown(boolean down) {
        this.down = down;
    }

    /** Antal anrop som gjorts, inklusive de som misslyckades. */
    public int calls() {
        return calls;
    }

    @Override
    public String get(String key) {
        check();
        return values.get(key);
    }

    @Override
    public void setWithTtl(String key, String value, long ttlSeconds) {
        check();
        values.put(key, value);
        ttls.put(key, ttlSeconds);
    }

    @Override
    public long secondsLeft(String key) {
        check();
        return values.containsKey(key) ? ttls.getOrDefault(key, -1L) : -2;
    }

    @Override
    public long increment(String key, long amount) {
        check();
        long next = Long.parseLong(values.getOrDefault(key, "0")) + amount;
        values.put(key, String.valueOf(next));
        return next;
    }

    @Override
    public void pushCapped(String listKey, String value, int maxLength) {
        check();
        LinkedList<String> list = lists.computeIfAbsent(listKey, k -> new LinkedList<>());
        list.addFirst(value);
        while (list.size() > maxLength) {
            list.removeLast();
        }
    }

    @Override
    public List<String> range(String listKey, int count) {
        check();
        List<String> list = lists.getOrDefault(listKey, new LinkedList<>());
        return new ArrayList<>(list.subList(0, Math.min(count, list.size())));
    }

    @Override
    public int countMatching(String pattern) {
        check();
        Pattern regex = toRegex(pattern);
        return (int) values.keySet().stream().filter(k -> regex.matcher(k).matches()).count();
    }

    @Override
    public int deleteMatching(String pattern) {
        check();
        Pattern regex = toRegex(pattern);
        List<String> matching = values.keySet().stream().filter(k -> regex.matcher(k).matches()).toList();
        matching.forEach(k -> {
            values.remove(k);
            ttls.remove(k);
        });
        return matching.size();
    }

    @Override
    public String ping() {
        check();
        return "PONG";
    }

    private void check() {
        calls++;
        if (down) {
            throw new StoreUnavailableException("Redis svarar inte (test)", null);
        }
    }

    /** Gör om ett Redis-mönster som "nosqlsok:cache:*" till ett reguljärt uttryck. */
    private static Pattern toRegex(String glob) {
        return Pattern.compile(Pattern.quote(glob).replace("*", "\\E.*\\Q"));
    }
}
