package se.grupp.nosqlsok.embedding;

import java.util.Locale;

/**
 * En enkel låtsasmodell för testerna: varje ord läggs i ett av 256 fack, och vektorn
 * räknar hur många ord som hamnar i varje fack. Texter som delar ord får då liknande
 * vektorer.
 *
 * Den förstår ingen innebörd, men den är snabb, ger alltid samma svar och kräver
 * ingen Ollama. Det räcker för att testa att import, vektorindex, $vectorSearch,
 * cache och tröskelvärde fungerar tillsammans. Att den riktiga modellen förstår
 * innebörd testas separat i OllamaEmbeddingClientIntegrationTest.
 */
public class WordCountEmbeddingClient implements EmbeddingClient {

    public static final int DIMENSIONS = 256;
    private static final int MIN_WORD_LENGTH = 3;
    private static final int STEM_LENGTH = 5;

    @Override
    public float[] embed(String text) {
        float[] vector = new float[DIMENSIONS];
        for (String word : text.toLowerCase(Locale.ROOT).split("[^\\p{L}]+")) {
            if (word.length() < MIN_WORD_LENGTH) {
                continue;
            }
            // Enkel ordstam, så att "kanaler" och "kanalerna" hamnar i samma fack
            String stem = word.length() > STEM_LENGTH ? word.substring(0, STEM_LENGTH) : word;
            vector[Math.floorMod(stem.hashCode(), DIMENSIONS)] += 1;
        }
        return normalize(vector);
    }

    @Override
    public String model() {
        return "ordräknare (test)";
    }

    /** Längden 1, så att cosinuslikheten blir rättvis. En tom text får en fast vektor. */
    private static float[] normalize(float[] vector) {
        double sum = 0;
        for (float value : vector) {
            sum += value * value;
        }
        if (sum == 0) {
            vector[0] = 1;
            return vector;
        }
        float length = (float) Math.sqrt(sum);
        for (int i = 0; i < vector.length; i++) {
            vector[i] /= length;
        }
        return vector;
    }
}
