package se.grupp.nosqlsok.cache;

/**
 * Redis (eller ett annat KeyValueStore) svarar inte.
 *
 * Fångas av SearchService, som då söker direkt i MongoDB utan cache, eftersom
 * Redis bara gör sökningen snabbare och inte är källan till sanning.
 */
public class StoreUnavailableException extends RuntimeException {

    public StoreUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
