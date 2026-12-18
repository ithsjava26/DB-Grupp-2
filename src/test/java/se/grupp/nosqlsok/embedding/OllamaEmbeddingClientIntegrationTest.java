package se.grupp.nosqlsok.embedding;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.cdimascio.dotenv.Dotenv;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import se.grupp.nosqlsok.config.AppConfig;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Testar den riktiga AI-modellen mot den Ollama som körs lokalt (docker compose).
 *
 * Ollama startas inte med Testcontainers, eftersom modellen är över 1 GB och då
 * skulle behöva laddas ner till varje ny testcontainer. Testet läser bara text och
 * ändrar ingenting, så det är ofarligt att köra mot den vanliga Ollama.
 * Om Ollama inte är igång, eller saknar modellen, hoppas testet över. Alla andra fel
 * gör att testet blir underkänt.
 */
@Tag("integration")
class OllamaEmbeddingClientIntegrationTest {

    private static OllamaEmbeddingClient ollama;

    @BeforeAll
    static void connect() {
        // Bara Ollama-inställningarna behövs. MongoDB används inte, men AppConfig kräver inloggning.
        Dotenv env = Dotenv.configure().ignoreIfMissing().load();
        AppConfig config = AppConfig.from(key ->
                key.equals("MONGO_USER") || key.equals("MONGO_PASSWORD") ? "används-inte" : env.get(key));
        assumeTrue(serviceHasModel(config), "Ollama svarar inte eller saknar modellen – kör 'docker compose up -d'");
        ollama = new OllamaEmbeddingClient(config);
    }

    /**
     * Kontrollerar bara att tjänsten svarar och har modellen, via GET /api/tags.
     * Testerna hoppas över enbart då. Ett fel i själva klienten ska däremot synas
     * som ett underkänt test, inte döljas som ett överhoppat.
     */
    private static boolean serviceHasModel(AppConfig config) {
        try (HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            HttpRequest request = HttpRequest.newBuilder(URI.create(config.ollamaUrl() + "/api/tags"))
                    .timeout(Duration.ofSeconds(5)).GET().build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                return false;
            }
            for (JsonNode model : new ObjectMapper().readTree(response.body()).path("models")) {
                String name = model.path("name").asText();
                if (name.equals(config.embeddingModel()) || name.startsWith(config.embeddingModel() + ":")) {
                    return true;
                }
            }
            return false;
        } catch (IOException e) {
            return false;   // tjänsten svarar inte
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @AfterAll
    static void close() {
        if (ollama != null) {
            ollama.close();
        }
    }

    private static double cosine(float[] a, float[] b) {
        double dot = 0;
        double lengthA = 0;
        double lengthB = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            lengthA += a[i] * a[i];
            lengthB += b[i] * b[i];
        }
        return dot / (Math.sqrt(lengthA) * Math.sqrt(lengthB));
    }

    @Test
    @DisplayName("bge-m3 ger vektorer med 1024 dimensioner")
    void vectorHasExpectedDimensions() throws Exception {
        assumeTrue("bge-m3".equals(ollama.model()), "Testet gäller bara bge-m3");
        assertEquals(1024, ollama.embed("Venedig ligger i en lagun.").length);
    }

    @Test
    @DisplayName("Samma text ger samma vektor")
    void sameTextSameVector() throws Exception {
        float[] first = ollama.embed("Kiruna ligger norr om polcirkeln.");
        float[] second = ollama.embed("Kiruna ligger norr om polcirkeln.");
        assertTrue(cosine(first, second) > 0.999);
    }

    @Test
    @DisplayName("Modellen förstår innebörd: vatten och kanaler ligger närmare Venedig än öknen")
    void similarMeaningIsCloser() throws Exception {
        float[] question = ollama.embed("en stad byggd på vatten med många broar");
        float[] venice = ollama.embed("Venedig har hundratals kanaler, och man åker gondol i stället för bil.");
        float[] desert = ollama.embed("Marrakech ligger nära öknen och sommaren är het och torr.");

        assertTrue(cosine(question, venice) > cosine(question, desert),
                "Frågan om vatten ska ligga närmare Venedig än Marrakech");
    }

    @Test
    @DisplayName("Modellen klarar svenska: norrsken hittas utan att ordet finns i frågan")
    void understandsSwedishWithoutSharedWords() throws Exception {
        float[] question = ollama.embed("gröna ljus som dansar på himlen en kall vinternatt");
        float[] arctic = ollama.embed("I Tromsø kan man se norrsken under de mörka vintermånaderna.");
        float[] food = ollama.embed("Romersk mat bygger på pasta, ost och färska tomater.");

        assertTrue(cosine(question, arctic) > cosine(question, food));
    }

    @Test
    @DisplayName("Olika texter ger olika vektorer")
    void differentTextsDifferentVectors() throws Exception {
        assertNotEquals(1.0, cosine(ollama.embed("Visby"), ollama.embed("Tokyo")), 0.001);
    }
}
