package se.grupp.nosqlsok.repository;

import org.bson.Document;

import java.util.Date;

/**
 * Ett importerat dokument som det ligger i MongoDB, för kommandona "list" och "show".
 *
 * @param content texten, eller null när den inte hämtats (som i listDocuments)
 */
public record StoredDocument(String fileName, String displayPath, String content, String contentHash,
                             int chunkCount, Date importedAt, Date updatedAt) {

    static StoredDocument from(Document doc) {
        return new StoredDocument(
                doc.getString("fileName"),
                DocumentRepository.displayPath(doc.getString("path")),
                doc.getString("content"),
                doc.getString("contentHash"),
                doc.getInteger("chunkCount", 0),
                doc.getDate("importedAt"),
                doc.getDate("updatedAt"));
    }

    /** Antal ord i texten, eller 0 om texten inte hämtats. */
    public int wordCount() {
        if (content == null || content.isBlank()) {
            return 0;
        }
        return content.strip().split("\\s+").length;
    }
}
