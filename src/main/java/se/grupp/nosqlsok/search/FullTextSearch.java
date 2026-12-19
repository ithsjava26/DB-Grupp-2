package se.grupp.nosqlsok.search;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import org.bson.Document;

import java.util.ArrayList;
import java.util.List;

/**
 * Fulltextsökning med MongoDB:s textindex (svensk ordstamning, se DocumentRepository).
 * Poängen (textScore) blir högre ju fler och ovanligare sökord som finns i chunken.
 */
public class FullTextSearch implements TextSearcher {

    private final MongoCollection<Document> chunks;

    public FullTextSearch(MongoDatabase database) {
        this.chunks = database.getCollection("chunks");
    }

    @Override
    public List<SearchHit> search(String query, int limit) {
        Document textScore = new Document("$meta", "textScore");
        List<SearchHit> hits = new ArrayList<>();

        for (Document doc : chunks.find(new Document("$text", new Document("$search", query)))
                .projection(new Document("_id", 0)
                        .append("documentId", 1)
                        .append("fileName", 1)
                        .append("chunkIndex", 1)
                        .append("text", 1)
                        .append("score", textScore))
                .sort(new Document("score", textScore))
                .limit(limit)) {

            hits.add(new SearchHit(
                    doc.getObjectId("documentId").toHexString(),
                    doc.getString("fileName"),
                    doc.getInteger("chunkIndex"),
                    ((Number) doc.get("score")).doubleValue(),
                    Snippets.around(doc.getString("text"), query)));
        }
        return hits;
    }
}
