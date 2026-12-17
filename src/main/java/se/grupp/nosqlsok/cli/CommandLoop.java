package se.grupp.nosqlsok.cli;

import com.mongodb.MongoException;
import se.grupp.nosqlsok.cache.KeyValueStore;
import se.grupp.nosqlsok.cache.StoreUnavailableException;
import se.grupp.nosqlsok.config.AppConfig;
import se.grupp.nosqlsok.db.MongoConnection;
import se.grupp.nosqlsok.embedding.EmbeddingClient;

import java.io.IOException;
import java.util.Locale;
import java.util.Scanner;

/**
 * Kommandotolken. Visar menyn, läser ett kommando i taget och skriver ut resultatet.
 *
 * Ett fel i ett kommando avbryter aldrig programmet. Felet fångas här och visas
 * som ett begripligt meddelande, så att användaren kan rätta till det och fortsätta.
 */
public class CommandLoop {

    private static final String LINE = "=".repeat(56);

    private static final String MENU = """
            %1$s
                                  NOSQL-SÖK
            %1$s
            System
              check               Status för MongoDB, Redis och Ollama
              help                Visa menyn
              exit                Avsluta
            %1$s""".formatted(LINE);

    private final AppConfig config;
    private final MongoConnection mongo;
    private final KeyValueStore store;
    private final EmbeddingClient embeddings;
    private final Scanner in = new Scanner(System.in);

    public CommandLoop(AppConfig config, MongoConnection mongo, KeyValueStore store, EmbeddingClient embeddings) {
        this.config = config;
        this.mongo = mongo;
        this.store = store;
        this.embeddings = embeddings;
    }

    public void run() {
        System.out.println(MENU);
        while (true) {
            System.out.print("> ");
            if (!in.hasNextLine()) {
                return;
            }
            if (!execute(in.nextLine())) {
                return;
            }
        }
    }

    /** Kör ett enskilt kommando, t.ex. "check" eller "import dokument/stader", och avsluta. */
    public void runOnce(String line) {
        execute(line);
    }

    /** Returnerar false när programmet ska avslutas. */
    private boolean execute(String line) {
        String trimmed = line.strip();
        if (trimmed.isEmpty()) {
            return true;
        }
        String[] parts = trimmed.split("\\s+", 2);
        String command = parts[0].toLowerCase(Locale.ROOT);
        String argument = parts.length > 1 ? parts[1].strip() : "";

        try {
            switch (command) {
                case "check" -> check();
                case "help", "meny", "?" -> System.out.println(MENU);
                case "exit", "quit" -> {
                    System.out.println("Hej då!");
                    return false;
                }
                default -> System.out.println("Okänt kommando: " + command + " – skriv 'help' för att se menyn");
            }
        } catch (StoreUnavailableException e) {
            System.out.println("[FEL] Redis svarar inte. Kör 'check', och starta tjänsterna med 'docker compose up -d'.");
        } catch (MongoException e) {
            System.out.println("[FEL] MongoDB: " + e.getMessage());
            System.out.println("      Kör 'check', och starta tjänsterna med 'docker compose up -d'.");
        } catch (IllegalStateException e) {
            System.out.println("[FEL] " + e.getMessage());
        } catch (RuntimeException e) {
            // Ett oväntat fel ska inte krascha programmet
            System.out.println("[FEL] Oväntat fel (" + e.getClass().getSimpleName() + "): " + e.getMessage());
        }
        return true;
    }

    // ---------------------------------------------------------------- System

    private void check() {
        try {
            System.out.println("[OK]  MongoDB " + mongo.ping() + " (databas '" + config.mongoDatabase() + "')");
        } catch (MongoException e) {
            System.out.println("[FEL] MongoDB: " + e.getMessage());
        }
        try {
            System.out.println("[OK]  Redis svarar " + store.ping());
        } catch (StoreUnavailableException e) {
            System.out.println("[FEL] Redis svarar inte – sökningar fungerar, men utan cache och historik");
        }
        try {
            float[] vector = embeddings.embed("test");
            System.out.println("[OK]  Ollama " + embeddings.model() + " ger vektorer med "
                    + vector.length + " dimensioner");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            System.out.println("[FEL] Ollama: " + e.getMessage()
                    + " (har modellen laddats ner med 'ollama pull " + embeddings.model() + "'?)");
        }
    }

}
