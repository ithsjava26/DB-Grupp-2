package se.grupp.nosqlsok.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testar att inställningarna kontrolleras när programmet startar, och att
 * lösenord aldrig syns i utskrifter.
 */
class AppConfigTest {

    /** Minsta giltiga inställningar, plus eventuella ändringar. */
    private static AppConfig config(String... overrides) {
        Map<String, String> env = new HashMap<>();
        env.put("MONGO_USER", "admin");
        env.put("MONGO_PASSWORD", "hemligt-lösen");
        for (int i = 0; i < overrides.length; i += 2) {
            env.put(overrides[i], overrides[i + 1]);
        }
        return AppConfig.from(env::get);
    }

    private static String errorFor(String... overrides) {
        return assertThrows(IllegalStateException.class, () -> config(overrides)).getMessage();
    }

    @Test
    @DisplayName("Standardvärden används när bara inloggningen är angiven")
    void defaults() {
        AppConfig config = config();

        assertEquals("localhost", config.mongoHost());
        assertEquals(27017, config.mongoPort());
        assertEquals("bge-m3", config.embeddingModel());
        assertEquals(220, config.chunkMaxWords());
        assertEquals(30, config.chunkOverlapWords());
        assertEquals("", config.redisPassword());
    }

    @Test
    @DisplayName("Saknat lösenord stoppar programmet – inget lösenord finns i koden")
    void missingPasswordIsRejected() {
        String message = assertThrows(IllegalStateException.class,
                () -> AppConfig.from(Map.of("MONGO_USER", "admin")::get)).getMessage();
        assertTrue(message.contains("MONGO_PASSWORD"), message);
    }

    @Test
    @DisplayName("Tomt lösenord räknas som saknat")
    void blankPasswordIsRejected() {
        assertTrue(errorFor("MONGO_PASSWORD", "   ").contains("MONGO_PASSWORD"));
    }

    @Test
    @DisplayName("Lösenorden syns aldrig i toString()")
    void passwordsAreMasked() {
        String text = config("REDIS_PASSWORD", "redis-lösen").toString();

        assertFalse(text.contains("hemligt-lösen"), text);
        assertFalse(text.contains("redis-lösen"), text);
        assertTrue(text.contains("******"));
    }

    @Test
    @DisplayName("Exempellösenordet från .env.example upptäcks")
    void examplePasswordIsDetected() {
        assertTrue(config("MONGO_PASSWORD", AppConfig.EXAMPLE_PASSWORD).usesExamplePassword());
        assertFalse(config().usesExamplePassword());
    }

    @Test
    @DisplayName("Text i ett sifferfält ger ett felmeddelande som namnger inställningen")
    void nonNumericValueNamesTheSetting() {
        String message = errorFor("MONGO_PORT", "abc");
        assertTrue(message.contains("MONGO_PORT") && message.contains("abc"), message);
    }

    @Test
    @DisplayName("Värden utanför tillåtet intervall stoppas")
    void outOfRangeValuesAreRejected() {
        assertTrue(errorFor("MONGO_PORT", "70000").contains("MONGO_PORT"));
        assertTrue(errorFor("CACHE_TTL_SECONDS", "0").contains("CACHE_TTL_SECONDS"));
        assertTrue(errorFor("VECTOR_MIN_SCORE", "1.5").contains("VECTOR_MIN_SCORE"));
    }

    @Test
    @DisplayName("Decimaltal med komma i stället för punkt förklaras")
    void decimalCommaIsExplained() {
        String message = errorFor("VECTOR_MIN_SCORE", "0,75");
        assertTrue(message.contains("punkt"), message);
    }

    @Test
    @DisplayName("NaN godtas inte som tröskelvärde")
    void notANumberIsRejected() {
        assertTrue(errorFor("VECTOR_MIN_SCORE", "NaN").contains("VECTOR_MIN_SCORE"));
    }

    @Test
    @DisplayName("Lösenord läses exakt som de står och ändras aldrig")
    void passwordsAreNotTrimmed() {
        AppConfig config = config("MONGO_PASSWORD", "lösen med mellanslag", "REDIS_PASSWORD", " redis ");

        assertEquals("lösen med mellanslag", config.mongoPassword());
        assertEquals(" redis ", config.redisPassword());
    }

    @Test
    @DisplayName("MongoDB-lösenord som Docker Compose skulle tolka annorlunda stoppas")
    void composeUnsafePasswordsAreRejected() {
        for (String unsafe : new String[]{"pa$$word", "\"citat\"", "med#kommentar", "bak\\snedstreck",
                " mellanslag först", "mellanslag sist "}) {
            String message = errorFor("MONGO_PASSWORD", unsafe);
            assertTrue(message.contains("MONGO_PASSWORD"), message);
            assertFalse(message.contains(unsafe.strip()), "Lösenordet får inte visas i felmeddelandet: " + message);
        }
    }

    @Test
    @DisplayName("Överlappet måste vara mindre än chunkstorleken")
    void overlapMustBeSmallerThanChunk() {
        String message = errorFor("CHUNK_MAX_WORDS", "100", "CHUNK_OVERLAP_WORDS", "100");
        assertTrue(message.contains("CHUNK_OVERLAP_WORDS"), message);
    }

    @Test
    @DisplayName("Ogiltig adress till Ollama stoppas")
    void invalidOllamaUrlIsRejected() {
        assertTrue(errorFor("OLLAMA_URL", "localhost:11434").contains("OLLAMA_URL"));
        assertTrue(errorFor("OLLAMA_URL", "http://localhost:11434?x=1").contains("OLLAMA_URL"));
        assertTrue(errorFor("OLLAMA_URL", "http://localhost:11434#ankare").contains("OLLAMA_URL"));
    }

    @Test
    @DisplayName("Avslutande snedstreck i Ollama-adressen tas bort")
    void trailingSlashIsRemoved() {
        assertEquals("http://localhost:11434", config("OLLAMA_URL", "http://localhost:11434/").ollamaUrl());
    }

    @Test
    @DisplayName("Mellanslag runt värdena tas bort")
    void valuesAreTrimmed() {
        AppConfig config = config("MONGO_PORT", " 27018 ", "EMBEDDING_MODEL", " bge-m3 ");
        assertEquals(27018, config.mongoPort());
        assertEquals("bge-m3", config.embeddingModel());
    }
}
