package se.grupp.nosqlsok.embedding;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import se.grupp.nosqlsok.config.AppConfig;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Hämtar embedding-vektorer från en lokal Ollama-server via POST /api/embed.
 * Allt körs lokalt: ingen text skickas till internet och ingen API-nyckel behövs.
 */
public class OllamaEmbeddingClient implements EmbeddingClient, AutoCloseable {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    /** Första anropet kan ta tid medan modellen laddas in i minnet. */
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(120);
    /** Längre felmeddelanden från Ollama kortas, så att utskriften blir läsbar. */
    private static final int MAX_ERROR_LENGTH = 200;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .build();
    private final ObjectMapper json = new ObjectMapper();
    private final URI endpoint;
    private final String model;

    public OllamaEmbeddingClient(AppConfig config) {
        this.endpoint = URI.create(config.ollamaUrl() + "/api/embed");
        this.model = config.embeddingModel();
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public float[] embed(String text) throws IOException, InterruptedException {
        // truncate=false: är texten för lång för modellen ger Ollama ett fel i stället för att tyst klippa den
        String body = json.writeValueAsString(Map.of("model", model, "input", text, "truncate", false));
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(REQUEST_TIMEOUT)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

        // timeout() på anropet gäller bara tills svaret börjar komma. Med en gemensam
        // tidsgräns för hela svaret kan ett svar som fastnar halvvägs inte låsa programmet.
        CompletableFuture<HttpResponse<String>> pending = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> response;
        try {
            response = pending.get(REQUEST_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new IOException("Ollama svarade inte inom " + REQUEST_TIMEOUT.toSeconds() + " sekunder", e);
        } catch (InterruptedException e) {
            pending.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            throw translate(e.getCause());
        }

        if (response.statusCode() != 200) {
            throw new IOException("Ollama svarade med status " + response.statusCode() + ": "
                    + shorten(response.body()));
        }

        JsonNode vector = json.readTree(response.body()).path("embeddings").path(0);
        if (!vector.isArray() || vector.isEmpty()) {
            throw new IOException("Ollama returnerade ingen vektor");
        }
        float[] result = new float[vector.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = (float) vector.get(i).asDouble();
        }
        return result;
    }

    /** Gör om felet från anropet till ett begripligt meddelande. */
    private IOException translate(Throwable cause) {
        String address = endpoint.getHost() + ":" + endpoint.getPort();
        // HttpConnectTimeoutException är en sorts HttpTimeoutException, så den måste kontrolleras först
        if (cause instanceof HttpConnectTimeoutException) {
            return new IOException("Kunde inte ansluta till Ollama på " + address + " inom "
                    + CONNECT_TIMEOUT.toSeconds() + " sekunder – kör 'docker compose up -d'", cause);
        }
        if (cause instanceof ConnectException) {
            return new IOException("Ollama svarar inte på " + address + " – kör 'docker compose up -d'", cause);
        }
        if (cause instanceof HttpTimeoutException) {
            return new IOException("Ollama svarade inte inom " + REQUEST_TIMEOUT.toSeconds() + " sekunder", cause);
        }
        if (cause instanceof IOException io) {
            return io;
        }
        return new IOException("Anropet till Ollama misslyckades: " + cause, cause);
    }

    private static String shorten(String text) {
        return text.length() <= MAX_ERROR_LENGTH ? text : text.substring(0, MAX_ERROR_LENGTH) + "…";
    }

    @Override
    public void close() {
        http.close();
    }
}
