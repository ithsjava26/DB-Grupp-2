package se.grupp.nosqlsok.search;

import com.mongodb.MongoCommandException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import org.bson.Document;

import java.util.ArrayList;
import java.util.List;

/**
 * Semantisk sökning med $vectorSearch i MongoDB Atlas Local.
 *
 * Vektorindexet skapas automatiskt första gången en vektorsökning görs, med
 * samma antal dimensioner som embedding-modellen ger (1024 för bge-m3).
 * Likheten mäts med cosinus. MongoDB räknar om den till en poäng mellan 0 och 1,
 * där 1 betyder att texterna har samma innebörd.
 */
public class VectorSearch implements VectorSearcher {

    private static final String INDEX_NAME = "chunks_vector";
    private static final int MAX_WAIT_SECONDS = 60;

    private final MongoDatabase database;
    private final MongoCollection<Document> chunks;
    private boolean indexReady;

    public VectorSearch(MongoDatabase database) {
        this.database = database;
        this.chunks = database.getCollection("chunks");
    }

    @Override
    public List<SearchHit> search(float[] queryVector, int limit) throws InterruptedException {
        ensureIndex(queryVector.length);

        List<Double> vector = new ArrayList<>(queryVector.length);
        for (float value : queryVector) {
            vector.add((double) value);
        }

        List<Document> pipeline = List.of(
                new Document("$vectorSearch", new Document("index", INDEX_NAME)
                        .append("path", "embedding")
                        .append("queryVector", vector)
                        .append("numCandidates", Math.max(100, limit * 20))
                        .append("limit", limit)),
                new Document("$project", new Document("_id", 0)
                        .append("documentId", 1)
                        .append("fileName", 1)
                        .append("chunkIndex", 1)
                        .append("text", 1)
                        .append("score", new Document("$meta", "vectorSearchScore"))));

        List<SearchHit> hits = new ArrayList<>();
        for (Document doc : chunks.aggregate(pipeline)) {
            hits.add(new SearchHit(
                    doc.getObjectId("documentId").toHexString(),
                    doc.getString("fileName"),
                    doc.getInteger("chunkIndex"),
                    ((Number) doc.get("score")).doubleValue(),
                    Snippets.start(doc.getString("text"))));
        }
        return hits;
    }

    /** Anropas när samlingen chunks har tagits bort, eftersom indexet då försvinner med den. */
    @Override
    public void forgetIndex() {
        indexReady = false;
    }

    private void ensureIndex(int dimensions) throws InterruptedException {
        if (indexReady) {
            // Indexet kan ha försvunnit utan att programmet vet om det, till exempel om
            // samlingen tagits bort av en annan körning. $vectorSearch mot ett index som
            // saknas ger inget fel, bara noll träffar. Därför kontrolleras det varje gång.
            Document index = findIndex();
            if (index != null && Boolean.TRUE.equals(index.getBoolean("queryable"))) {
                return;
            }
            indexReady = false;
        }

        Document existing = findIndex();
        if (existing == null) {
            System.out.println("[INFO] Skapar vektorindex med " + dimensions + " dimensioner (görs bara en gång)…");
            try {
                createIndex(dimensions);
            } catch (MongoCommandException e) {
                // Kan hända om indexet skapades samtidigt av en annan körning – då räcker det att vänta
                if (!String.valueOf(e.getMessage()).contains("already exists")) {
                    throw e;
                }
            }
        } else {
            checkDimensions(existing, dimensions);
        }

        for (int second = 0; second < MAX_WAIT_SECONDS; second++) {
            Document index = findIndex();
            if (index != null && Boolean.TRUE.equals(index.getBoolean("queryable"))) {
                indexReady = true;
                return;
            }
            Thread.sleep(1000);
        }
        throw new IllegalStateException("Vektorindexet är inte klart än. Försök igen om en stund.");
    }

    private Document findIndex() {
        return chunks.aggregate(List.of(
                new Document("$listSearchIndexes", new Document("name", INDEX_NAME)))).first();
    }

    private void createIndex(int dimensions) {
        Document field = new Document("type", "vector")
                .append("path", "embedding")
                .append("numDimensions", dimensions)
                .append("similarity", "cosine");
        Document index = new Document("name", INDEX_NAME)
                .append("type", "vectorSearch")
                .append("definition", new Document("fields", List.of(field)));
        database.runCommand(new Document("createSearchIndexes", "chunks")
                .append("indexes", List.of(index)));
    }

    /** Varnar om indexet byggdes för en annan modell, t.ex. nomic-embed-text med 768 dimensioner. */
    private void checkDimensions(Document index, int dimensions) {
        try {
            Document definition = index.get("latestDefinition", Document.class);
            Document field = definition.getList("fields", Document.class).getFirst();
            int indexed = ((Number) field.get("numDimensions")).intValue();
            if (indexed != dimensions) {
                throw new IllegalStateException("Vektorindexet har " + indexed + " dimensioner men modellen ger "
                        + dimensions + ". Ta bort samlingen chunks och importera om.");
            }
        } catch (NullPointerException | ClassCastException | java.util.NoSuchElementException e) {
            // Okänt format på indexbeskrivningen – hoppa över kontrollen
        }
    }
}
