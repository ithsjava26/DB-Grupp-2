package se.grupp.nosqlsok;

import com.redis.testcontainers.RedisContainer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.mongodb.MongoDBAtlasLocalContainer;
import org.testcontainers.utility.DockerImageName;
import se.grupp.nosqlsok.config.AppConfig;
import se.grupp.nosqlsok.db.MongoConnection;
import se.grupp.nosqlsok.db.RedisConnection;
import se.grupp.nosqlsok.embedding.EmbeddingClient;
import se.grupp.nosqlsok.embedding.WordCountEmbeddingClient;

import java.util.Map;
import java.util.UUID;

/**
 * Gemensam grund för integrationstester mot tillfälliga databaser i Docker (Testcontainers).
 *
 * Varje testkörning startar en egen MongoDB Atlas Local och en egen Redis. Containrarna
 * tas bort automatiskt när testerna är klara, så testerna påverkar aldrig programmets
 * riktiga data, och de kan köras på vilken dator som helst som har Docker – utan .env.
 *
 *   - MongoDB Atlas Local i stället för vanlig MongoDB, eftersom vektorsökningen
 *     ($vectorSearch) kräver Atlas sökmotor.
 *   - Samma images som i docker-compose.yml, så att inget extra behöver laddas ner.
 *   - Containrarna startas en gång och delas av alla testklasser ("singleton containers"
 *     i Testcontainers dokumentation). Att starta Atlas Local tar en stund, och då
 *     behöver det bara göras en gång per testkörning.
 *   - Lösenordet till test-MongoDB slumpas vid varje körning, så att inget lösenord
 *     står i koden ens i testerna.
 *   - Vektorer skapas av en låtsasmodell (WordCountEmbeddingClient), så att testerna
 *     inte behöver Ollama och alltid ger samma resultat.
 *
 * Om Docker inte är igång hoppas testerna över i stället för att misslyckas.
 */
@Tag("integration")
@Testcontainers(disabledWithoutDocker = true)
public abstract class ContainerTestBase {

    private static final String TEST_USER = "test";
    private static final String TEST_PASSWORD = UUID.randomUUID().toString();
    private static final int MONGO_PORT = 27017;
    private static final int REDIS_PORT = 6379;

    private static final MongoDBAtlasLocalContainer MONGO_CONTAINER =
            new MongoDBAtlasLocalContainer(DockerImageName.parse("mongodb/mongodb-atlas-local:latest"))
                    .withEnv("MONGODB_INITDB_ROOT_USERNAME", TEST_USER)
                    .withEnv("MONGODB_INITDB_ROOT_PASSWORD", TEST_PASSWORD);

    private static final RedisContainer REDIS_CONTAINER =
            new RedisContainer(DockerImageName.parse("redis:latest"));

    protected static AppConfig config;
    protected static MongoConnection mongo;
    protected static RedisConnection redis;
    protected static EmbeddingClient embeddings;

    @BeforeAll
    static void startContainersAndConnect() {
        if (!MONGO_CONTAINER.isRunning() || !REDIS_CONTAINER.isRunning()) {
            Startables.deepStart(MONGO_CONTAINER, REDIS_CONTAINER).join();   // startar båda samtidigt
        }

        // Samma kontrollerade inställningar och samma anslutningskod som programmet använder,
        // men pekade mot containrarnas slumpade portar
        config = AppConfig.from(Map.of(
                "MONGO_USER", TEST_USER,
                "MONGO_PASSWORD", TEST_PASSWORD,
                "MONGO_HOST", MONGO_CONTAINER.getHost(),
                "MONGO_PORT", String.valueOf(MONGO_CONTAINER.getMappedPort(MONGO_PORT)),
                "MONGO_DATABASE", "nosqlsok_test",
                "REDIS_HOST", REDIS_CONTAINER.getHost(),
                "REDIS_PORT", String.valueOf(REDIS_CONTAINER.getMappedPort(REDIS_PORT)))::get);

        mongo = new MongoConnection(config);
        redis = new RedisConnection(config);
        embeddings = new WordCountEmbeddingClient();
    }

    @AfterAll
    static void disconnect() {
        if (mongo != null) {
            mongo.close();
        }
        if (redis != null) {
            redis.close();
        }
    }
}
