package se.grupp.nosqlsok.embedding;

import java.io.IOException;

/**
 * Gör om text till en vektor. Implementeras av OllamaEmbeddingClient, och av
 * låtsasklasser i testerna, så att sökningen kan testas utan att Ollama körs.
 */
public interface EmbeddingClient {

    float[] embed(String text) throws IOException, InterruptedException;

    String model();
}
