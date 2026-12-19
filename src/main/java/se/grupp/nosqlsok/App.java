package se.grupp.nosqlsok;

import com.mongodb.MongoException;
import se.grupp.nosqlsok.cache.KeyValueStore;
import se.grupp.nosqlsok.cache.SearchCache;
import se.grupp.nosqlsok.cache.SearchHistory;
import se.grupp.nosqlsok.cli.CommandLoop;
import se.grupp.nosqlsok.config.AppConfig;
import se.grupp.nosqlsok.db.MongoConnection;
import se.grupp.nosqlsok.db.RedisConnection;
import se.grupp.nosqlsok.embedding.OllamaEmbeddingClient;
import se.grupp.nosqlsok.ingest.Chunker;
import se.grupp.nosqlsok.ingest.FileImporter;
import se.grupp.nosqlsok.repository.DocumentRepository;
import se.grupp.nosqlsok.search.FullTextSearch;
import se.grupp.nosqlsok.search.SearchService;
import se.grupp.nosqlsok.search.VectorSearch;

/**
 * Startpunkt. Läser inställningarna, öppnar anslutningarna och kopplar ihop alla delar.
 *
 * Alla anslutningar öppnas med try-with-resources, så att de stängs även om
 * programmet avslutas av ett fel.
 */
public class App {

    public static void main(String[] args) {
        AppConfig config;
        try {
            config = AppConfig.load();
        } catch (IllegalStateException e) {
            System.err.println("[FEL] Inställningarna i .env: " + e.getMessage());
            System.err.println("      Kopiera .env.example till .env och fyll i värdena.");
            System.exit(1);
            return;
        }
        if (config.usesExamplePassword()) {
            System.out.println("[VARNING] MONGO_PASSWORD är fortfarande exempelvärdet från .env.example. Byt det.");
        }

        boolean succeeded = true;
        try (MongoConnection mongo = new MongoConnection(config);
             RedisConnection redis = new RedisConnection(config);
             OllamaEmbeddingClient embeddings = new OllamaEmbeddingClient(config)) {

            KeyValueStore store = redis.store();
            SearchCache cache = SearchCache.forConfig(store, config);
            SearchHistory history = new SearchHistory(store);

            DocumentRepository repository = new DocumentRepository(mongo.database());
            Chunker chunker = new Chunker(config.chunkMaxWords(), config.chunkOverlapWords());
            FileImporter importer = new FileImporter(repository, chunker, embeddings, store, cache);

            SearchService search = new SearchService(
                    new FullTextSearch(mongo.database()),
                    new VectorSearch(mongo.database()),
                    embeddings, cache, history, store, config.vectorMinScore());

            CommandLoop cli = new CommandLoop(config, mongo, store, embeddings,
                    history, cache,
                    importer, repository,
                    search);
            if (args.length > 0) {
                succeeded = cli.runOnce(String.join(" ", args));
            } else {
                cli.run();
            }
        } catch (MongoException e) {
            // MongoDB är källan till sanning, så utan den kan programmet inte starta
            System.err.println("[FEL] MongoDB: " + e.getMessage());
            System.err.println("      Kör 'docker compose ps' och kontrollera att MongoDB är healthy.");
            System.exit(1);
        }
        // Utanför try, så att alla anslutningar hinner stängas innan programmet avslutas
        if (!succeeded) {
            System.exit(1);
        }
    }
}
