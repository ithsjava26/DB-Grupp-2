package se.grupp.nosqlsok.db;

import com.mongodb.MongoClientSettings;
import com.mongodb.MongoCredential;
import com.mongodb.ServerAddress;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import com.mongodb.connection.ClusterConnectionMode;
import org.bson.Document;
import se.grupp.nosqlsok.config.AppConfig;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * MongoDB är den beständiga källan till sanning: dokument, chunks och vektorer.
 *
 * Inloggningen byggs med MongoCredential i stället för en anslutningssträng. Då
 * hamnar lösenordet aldrig i en textsträng som kan loggas, och specialtecken som
 * @ eller : i lösenordet fungerar utan att behöva kodas om.
 */
public class MongoConnection implements AutoCloseable {

    private static final String AUTH_DATABASE = "admin";
    private static final int TIMEOUT_SECONDS = 5;
    /** Längsta väntan på svar från MongoDB, så att ett hängt anrop inte väntar för evigt. */
    private static final int READ_TIMEOUT_SECONDS = 30;

    private final MongoClient client;
    private final MongoDatabase database;

    public MongoConnection(AppConfig config) {
        MongoCredential credential = MongoCredential.createCredential(
                config.mongoUser(), AUTH_DATABASE, config.mongoPassword().toCharArray());

        MongoClientSettings settings = MongoClientSettings.builder()
                .credential(credential)
                .applyToClusterSettings(cluster -> cluster
                        .hosts(List.of(new ServerAddress(config.mongoHost(), config.mongoPort())))
                        .mode(ClusterConnectionMode.SINGLE)   // en enda nod, som directConnection=true
                        .serverSelectionTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                .applyToSocketSettings(socket -> socket
                        .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS))
                .build();

        this.client = MongoClients.create(settings);
        this.database = client.getDatabase(config.mongoDatabase());
    }

    public MongoDatabase database() {
        return database;
    }

    /** Skickar ping och returnerar serverns versionsnummer. */
    public String ping() {
        database.runCommand(new Document("ping", 1));
        Document info = client.getDatabase(AUTH_DATABASE).runCommand(new Document("buildInfo", 1));
        return info.getString("version");
    }

    @Override
    public void close() {
        client.close();
    }
}
