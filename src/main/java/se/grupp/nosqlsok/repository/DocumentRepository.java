package se.grupp.nosqlsok.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.Updates;
import org.bson.Document;
import org.bson.types.ObjectId;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Lagrar dokument och deras chunks i två samlingar:
 *   documents – en post per fil med metadata, hash och hela innehållet
 *   chunks    – en post per textblock med text och embedding-vektor
 */
public class DocumentRepository {

    private final MongoCollection<Document> documents;
    private final MongoCollection<Document> chunks;

    public DocumentRepository(MongoDatabase database) {
        this.documents = database.getCollection("documents");
        this.chunks = database.getCollection("chunks");
        createIndexes();
    }

    private void createIndexes() {
        documents.createIndex(Indexes.ascending("path"), new IndexOptions().unique(true));
        documents.createIndex(Indexes.ascending("contentHash"));
        documents.createIndex(Indexes.ascending("fileName"));
        chunks.createIndex(Indexes.ascending("documentId"));
        // Fulltextindex med svensk ordstamning, så att "kanal" även hittar "kanalerna"
        chunks.createIndex(Indexes.text("text"),
                new IndexOptions().name("chunks_text").defaultLanguage("swedish"));
    }

    /** Tar bort alla dokument och chunks (inklusive vektorindexet) och skapar om de vanliga indexen. */
    public void deleteAll() {
        chunks.drop();
        documents.drop();
        createIndexes();
    }

    public long countDocuments() {
        return documents.countDocuments();
    }

    public long countChunks() {
        return chunks.countDocuments();
    }

    /** Alla dokument sorterade efter filnamn, utan själva texten (för kommandot "list"). */
    public List<StoredDocument> listDocuments() {
        List<StoredDocument> result = new ArrayList<>();
        for (Document doc : documents.find()
                .projection(Projections.exclude("content"))
                .sort(Sorts.ascending("fileName"))) {
            result.add(StoredDocument.from(doc));
        }
        return result;
    }

    /**
     * Dokument med ett visst filnamn, utan hänsyn till stora och små bokstäver.
     * Filändelsen kan utelämnas: "rom" hittar "rom.md" och "Reykjavik" hittar "reykjavik.txt".
     * Namnet citeras med Pattern.quote, så att tecken som . och * inte tolkas som mönster.
     */
    public List<StoredDocument> findByFileName(String name) {
        String regex = "^" + Pattern.quote(name.strip()) + "(\\.(txt|md))?$";
        List<StoredDocument> result = new ArrayList<>();
        for (Document doc : documents.find(Filters.regex("fileName", regex, "i")).sort(Sorts.ascending("path"))) {
            result.add(StoredDocument.from(doc));
        }
        return result;
    }

    public Optional<Document> findByPath(String path) {
        return Optional.ofNullable(documents.find(Filters.eq("path", path)).first());
    }

    public Optional<Document> findByHash(String contentHash) {
        return Optional.ofNullable(documents.find(Filters.eq("contentHash", contentHash)).first());
    }

    /**
     * Sparar en ny fil, eller ersätter innehåll och chunks för en befintlig.
     *
     * @param existing       befintligt dokument för samma sökväg, eller null om filen är ny
     * @param embeddingModel modellen som skapade vektorerna, så att ett modellbyte upptäcks
     */
    public void save(Document existing, String path, String fileName, String content, String contentHash,
                     String embeddingModel, List<String> chunkTexts, List<float[]> embeddings) {
        // Ordningen är viktig: hashen sparas SIST, när alla chunks är på plats. Avbryts
        // sparningen halvvägs har dokumentet kvar sin gamla hash (eller ingen alls), och
        // nästa import ser då filen som ändrad och gör om den, i stället för att tro att
        // allt redan är klart.
        Date now = new Date();
        ObjectId documentId;

        if (existing != null) {
            documentId = existing.getObjectId("_id");
            chunks.deleteMany(Filters.eq("documentId", documentId));
        } else {
            Document document = new Document("path", path)
                    .append("fileName", fileName)
                    .append("contentHash", null)
                    .append("chunkCount", 0)
                    .append("importedAt", now)
                    .append("updatedAt", now);
            documents.insertOne(document);
            documentId = document.getObjectId("_id");
        }

        List<Document> chunkDocuments = new ArrayList<>();
        for (int i = 0; i < chunkTexts.size(); i++) {
            chunkDocuments.add(new Document("documentId", documentId)
                    .append("fileName", fileName)
                    .append("chunkIndex", i)
                    .append("text", chunkTexts.get(i))
                    .append("embedding", toList(embeddings.get(i))));
        }
        if (!chunkDocuments.isEmpty()) {
            chunks.insertMany(chunkDocuments);
        }

        documents.updateOne(Filters.eq("_id", documentId), Updates.combine(
                Updates.set("content", content),
                Updates.set("contentHash", contentHash),
                Updates.set("embeddingModel", embeddingModel),
                Updates.set("chunkCount", chunkTexts.size()),
                Updates.set("updatedAt", now)));
    }

    /** Visar "mapp/fil.txt" i stället för hela den absoluta sökvägen. */
    public static String displayPath(String path) {
        Path p = Path.of(path);
        Path parent = p.getParent();
        return parent == null || parent.getFileName() == null
                ? p.getFileName().toString()
                : parent.getFileName() + "/" + p.getFileName();
    }

    private static List<Double> toList(float[] vector) {
        List<Double> list = new ArrayList<>(vector.length);
        for (float value : vector) {
            list.add((double) value);
        }
        return list;
    }
}
