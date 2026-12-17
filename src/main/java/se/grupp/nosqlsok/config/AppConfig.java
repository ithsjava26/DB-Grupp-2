package se.grupp.nosqlsok.config;

import io.github.cdimascio.dotenv.Dotenv;

import java.net.URI;
import java.util.function.Function;

/**
 * Programmets inställningar, lästa från .env eller miljövariabler.
 *
 * Säkerhet:
 *   - Inga lösenord eller andra hemligheter finns i koden. MONGO_USER och MONGO_PASSWORD
 *     måste anges i .env, annars startar inte programmet.
 *   - Lösenorden visas aldrig: toString() maskerar dem, så de hamnar inte i loggar
 *     eller felmeddelanden av misstag.
 *   - Alla värden kontrolleras när programmet startar. Ett felaktigt värde ger ett
 *     tydligt felmeddelande som säger vilken inställning som är fel, i stället för
 *     ett obegripligt fel längre fram.
 */
public record AppConfig(
        String mongoUser,
        String mongoPassword,
        String mongoHost,
        int mongoPort,
        String mongoDatabase,
        String redisHost,
        int redisPort,
        String redisPassword,
        String ollamaUrl,
        String embeddingModel,
        int cacheTtlSeconds,
        int chunkMaxWords,
        int chunkOverlapWords,
        double vectorMinScore) {

    /** Lösenordet som står i .env.example. Det ska bytas innan programmet används. */
    public static final String EXAMPLE_PASSWORD = "byt-mig";

    private static final String HIDDEN = "******";

    /** Läser inställningarna från .env i projektmappen, eller från miljövariabler. */
    public static AppConfig load() {
        Dotenv dotenv = Dotenv.configure().ignoreIfMissing().load();
        return from(dotenv::get);
    }

    /**
     * Bygger och kontrollerar inställningarna från en valfri källa.
     * Används av load() och av testerna, som kan skicka in egna värden.
     *
     * @throws IllegalStateException om en inställning saknas eller har ett ogiltigt värde
     */
    public static AppConfig from(Function<String, String> source) {
        Settings env = new Settings(source);

        int chunkMaxWords = env.integer("CHUNK_MAX_WORDS", 220, 20, 2000);
        int chunkOverlapWords = env.integer("CHUNK_OVERLAP_WORDS", 30, 0, 1000);
        if (chunkOverlapWords >= chunkMaxWords) {
            throw new IllegalStateException("CHUNK_OVERLAP_WORDS (" + chunkOverlapWords
                    + ") måste vara mindre än CHUNK_MAX_WORDS (" + chunkMaxWords + ")");
        }

        return new AppConfig(
                env.required("MONGO_USER"),
                env.password("MONGO_PASSWORD"),
                env.text("MONGO_HOST", "localhost"),
                env.integer("MONGO_PORT", 27017, 1, 65535),
                env.text("MONGO_DATABASE", "nosqlsok"),
                env.text("REDIS_HOST", "localhost"),
                env.integer("REDIS_PORT", 6379, 1, 65535),
                env.optionalPassword("REDIS_PASSWORD"),
                env.url("OLLAMA_URL", "http://localhost:11434"),
                env.text("EMBEDDING_MODEL", "bge-m3"),
                env.integer("CACHE_TTL_SECONDS", 300, 1, 86_400),
                chunkMaxWords,
                chunkOverlapWords,
                env.decimal("VECTOR_MIN_SCORE", 0.0, 0.0, 1.0));
    }

    /** Samma inställningar men en annan databas, används av integrationstesterna. */
    public AppConfig withDatabase(String database) {
        return new AppConfig(mongoUser, mongoPassword, mongoHost, mongoPort, database, redisHost, redisPort,
                redisPassword, ollamaUrl, embeddingModel, cacheTtlSeconds, chunkMaxWords, chunkOverlapWords,
                vectorMinScore);
    }

    /** true om lösenordet fortfarande är exemplet från .env.example. */
    public boolean usesExamplePassword() {
        return EXAMPLE_PASSWORD.equals(mongoPassword);
    }

    /** Lösenorden maskeras så att de aldrig skrivs ut, även om objektet loggas. */
    @Override
    public String toString() {
        return "AppConfig[mongoUser=" + mongoUser
                + ", mongoPassword=" + HIDDEN
                + ", mongo=" + mongoHost + ":" + mongoPort + "/" + mongoDatabase
                + ", redis=" + redisHost + ":" + redisPort
                + ", redisPassword=" + (redisPassword.isEmpty() ? "(inget)" : HIDDEN)
                + ", ollamaUrl=" + ollamaUrl
                + ", embeddingModel=" + embeddingModel
                + ", cacheTtlSeconds=" + cacheTtlSeconds
                + ", chunk=" + chunkMaxWords + "/" + chunkOverlapWords
                + ", vectorMinScore=" + vectorMinScore + "]";
    }

    /** Hjälpklass som läser och kontrollerar enskilda värden. */
    private record Settings(Function<String, String> source) {

        String required(String key) {
            String value = source.apply(key);
            if (value == null || value.isBlank()) {
                throw new IllegalStateException("Saknar " + key + " i .env eller miljövariabler");
            }
            return value.strip();
        }

        /** Lösenord läses exakt som de står, utan att mellanslag tas bort, men får inte vara tomma. */
        String password(String key) {
            String value = source.apply(key);
            if (value == null || value.isBlank()) {
                throw new IllegalStateException("Saknar " + key + " i .env eller miljövariabler");
            }
            return value;
        }

        String optionalPassword(String key) {
            String value = source.apply(key);
            return value == null || value.isBlank() ? "" : value;
        }

        String text(String key, String defaultValue) {
            String value = source.apply(key);
            return value == null || value.isBlank() ? defaultValue : value.strip();
        }

        int integer(String key, int defaultValue, int min, int max) {
            String value = text(key, String.valueOf(defaultValue));
            int number;
            try {
                number = Integer.parseInt(value);
            } catch (NumberFormatException e) {
                throw new IllegalStateException(key + " måste vara ett heltal, men är \"" + value + "\"");
            }
            if (number < min || number > max) {
                throw new IllegalStateException(key + " måste ligga mellan " + min + " och " + max
                        + ", men är " + number);
            }
            return number;
        }

        double decimal(String key, double defaultValue, double min, double max) {
            String value = text(key, String.valueOf(defaultValue));
            double number;
            try {
                number = Double.parseDouble(value);
            } catch (NumberFormatException e) {
                throw new IllegalStateException(key + " måste vara ett decimaltal med punkt, t.ex. 0.75, men är \""
                        + value + "\"");
            }
            // NaN ("not a number") är varken mindre eller större än något tal och skulle annars slinka igenom
            if (Double.isNaN(number) || number < min || number > max) {
                throw new IllegalStateException(key + " måste ligga mellan " + min + " och " + max
                        + ", men är " + number);
            }
            return number;
        }

        String url(String key, String defaultValue) {
            String value = text(key, defaultValue);
            try {
                URI uri = URI.create(value);
                if (!"http".equals(uri.getScheme()) && !"https".equals(uri.getScheme()) || uri.getHost() == null) {
                    throw new IllegalArgumentException();
                }
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException(key + " måste vara en adress som börjar med http:// eller https://, "
                        + "men är \"" + value + "\"");
            }
            return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
        }
    }
}
