package se.grupp.nosqlsok.embedding;

import io.github.cdimascio.dotenv.Dotenv;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import se.grupp.nosqlsok.config.AppConfig;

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
 * Om Ollama inte är igång, eller saknar modellen, hoppas testet över.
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
        ollama = new OllamaEmbeddingClient(config);

        boolean available;
        try {
            ollama.embed("test");
            available = true;
        } catch (Exception e) {
            available = false;
        }
        assumeTrue(available, "Ollama svarar inte eller saknar modellen – kör 'docker compose up -d'");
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
