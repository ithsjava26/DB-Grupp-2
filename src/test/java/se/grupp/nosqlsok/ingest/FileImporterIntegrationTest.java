package se.grupp.nosqlsok.ingest;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import se.grupp.nosqlsok.ContainerTestBase;
import se.grupp.nosqlsok.cache.RedisKeys;
import se.grupp.nosqlsok.cache.SearchCache;
import se.grupp.nosqlsok.embedding.WordCountEmbeddingClient;
import se.grupp.nosqlsok.repository.DocumentRepository;
import se.grupp.nosqlsok.repository.StoredDocument;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Testar importen mot tillfälliga databaser (MongoDB Atlas Local och Redis i Docker),
 * med alla kantfall som uppgiften räknar upp: ny fil, oförändrad fil, uppdaterad fil,
 * dubblett, tom fil, format som inte stöds och sökväg som inte finns. Databasen töms
 * före varje test, så att testerna inte påverkar varandra.
 */
class FileImporterIntegrationTest extends ContainerTestBase {

    private static final String VENEDIG = "Venedig är byggt på små öar i en lagun. "
            + "Staden har många kanaler och broar, och man åker gondol i stället för bil.";
    private static final String KIRUNA = "Kiruna ligger norr om polcirkeln. "
            + "På vintern kan man se norrsken och på sommaren går solen aldrig ner.";

    @TempDir
    Path dir;

    private DocumentRepository repository;
    private SearchCache cache;
    private FileImporter importer;

    @BeforeEach
    void setUp() {
        repository = new DocumentRepository(mongo.database());
        repository.deleteAll();
        redis.client().flushDB();
        cache = new SearchCache(redis.store(), 60);
        importer = new FileImporter(repository, new Chunker(150, 20), embeddings, redis.store(), cache);
    }

    private Path write(String name, String content) throws IOException {
        Path file = dir.resolve(name);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, content);
    }

    @Test
    @DisplayName("Ny fil sparas som dokument med chunks")
    void newFileIsImported() throws IOException {
        Path file = write("venedig.txt", VENEDIG);

        ImportSummary summary = importer.importPath(file.toString());

        assertEquals(1, summary.added());
        assertEquals(1, repository.countDocuments());
        assertEquals(1, repository.countChunks());
    }

    @Test
    @DisplayName("Samma fil två gånger blir oförändrad andra gången")
    void sameFileTwiceIsUnchanged() throws IOException {
        Path file = write("venedig.txt", VENEDIG);
        importer.importPath(file.toString());

        ImportSummary second = importer.importPath(file.toString());

        assertEquals(0, second.added());
        assertEquals(1, second.unchanged());
        assertEquals(1, repository.countDocuments());
    }

    @Test
    @DisplayName("Samma fil med en annan modell importeras om")
    void otherModelReimportsFile() throws IOException {
        Path file = write("venedig.txt", VENEDIG);
        importer.importPath(file.toString());
        WordCountEmbeddingClient otherModel = new WordCountEmbeddingClient() {
            @Override
            public String model() {
                return "en annan modell";
            }
        };
        FileImporter withOtherModel = new FileImporter(repository, new Chunker(150, 20), otherModel,
                redis.store(), cache);

        ImportSummary second = withOtherModel.importPath(file.toString());

        assertEquals(1, second.updated(), "Vektorerna ska skapas om med den nya modellen");
        assertEquals("en annan modell",
                mongo.database().getCollection("documents").find().first().getString("embeddingModel"));
        assertEquals(1, withOtherModel.importPath(file.toString()).unchanged(), "Tredje gången är filen oförändrad");
    }

    @Test
    @DisplayName("Ändrad fil uppdateras och får nya chunks")
    void changedFileIsUpdated() throws IOException {
        Path file = write("venedig.txt", VENEDIG);
        importer.importPath(file.toString());
        Files.writeString(file, VENEDIG + " Glas tillverkas på ön Murano.");

        ImportSummary second = importer.importPath(file.toString());

        assertEquals(1, second.updated());
        assertEquals(1, repository.countDocuments(), "Ingen ny post ska skapas för samma fil");
        Document chunk = mongo.database().getCollection("chunks").find().first();
        assertNotNull(chunk);
        assertTrue(chunk.getString("text").contains("Murano"), "Chunken ska ha det nya innehållet");
    }

    @Test
    @DisplayName("Fil med samma innehåll som en annan räknas som dubblett")
    void duplicateContentIsDetected() throws IOException {
        write("a/venedig.txt", VENEDIG);
        write("b/venedig-kopia.txt", VENEDIG);

        ImportSummary summary = importer.importPath(dir.toString());

        assertEquals(1, summary.added());
        assertEquals(1, summary.duplicates());
        assertEquals(1, repository.countDocuments());
    }

    @Test
    @DisplayName("Tom fil hoppas över")
    void emptyFileIsSkipped() throws IOException {
        Path file = write("tom.txt", "   \n\n ");

        ImportSummary summary = importer.importPath(file.toString());

        assertEquals(1, summary.skipped());
        assertEquals(0, repository.countDocuments());
    }

    @Test
    @DisplayName("Format som inte stöds hoppas över")
    void unsupportedFormatIsSkipped() throws IOException {
        write("bild.png", "inte en text");
        write("rapport.pdf", "inte heller en text");

        ImportSummary summary = importer.importPath(dir.toString());

        assertEquals(2, summary.skipped());
        assertEquals(0, repository.countDocuments());
    }

    @Test
    @DisplayName("Sökväg som inte finns ger fel utan att något sparas")
    void missingPathFails() {
        ImportSummary summary = importer.importPath(dir.resolve("finns-inte").toString());

        assertEquals(1, summary.failed());
        assertEquals(0, repository.countDocuments());
    }

    @Test
    @DisplayName("Katalog med blandade filer ger rätt utfall för varje fil")
    void mixedDirectory() throws IOException {
        write("venedig.txt", VENEDIG);
        write("kiruna.md", "# Kiruna\n\n" + KIRUNA);
        write("kopia.txt", VENEDIG);
        write("tom.txt", "");
        write("bild.png", "x");

        ImportSummary summary = importer.importPath(dir.toString());

        assertEquals(2, summary.added());
        assertEquals(1, summary.duplicates());
        assertEquals(2, summary.skipped());
        assertEquals(0, summary.failed());
        assertEquals(2, repository.countDocuments());
    }

    @Test
    @DisplayName("Varje chunk får en vektor med lika många dimensioner som modellen ger")
    void chunksHaveEmbeddings() throws Exception {
        importer.importPath(write("kiruna.txt", KIRUNA).toString());

        Document chunk = mongo.database().getCollection("chunks").find().first();
        assertNotNull(chunk);
        List<Double> vector = chunk.getList("embedding", Double.class);
        assertEquals(embeddings.embed("test").length, vector.size());
        assertEquals("kiruna.txt", chunk.getString("fileName"));
    }

    @Test
    @DisplayName("Import räknar upp räknarna i Redis med INCR")
    void importUpdatesCounters() throws IOException {
        write("venedig.txt", VENEDIG);
        write("kiruna.txt", KIRUNA);

        importer.importPath(dir.toString());

        assertEquals("2", redis.store().get(RedisKeys.STAT_DOCUMENTS_IMPORTED));
        assertEquals("2", redis.store().get(RedisKeys.STAT_CHUNKS_IMPORTED));
    }

    @Test
    @DisplayName("För stor fil hoppas över utan att läsas in")
    void tooLargeFileIsSkipped() throws IOException {
        Path file = write("stor.txt", "x".repeat((int) FileImporter.MAX_FILE_BYTES + 1));

        ImportSummary summary = importer.importPath(file.toString());

        assertEquals(1, summary.skipped());
        assertEquals(0, repository.countDocuments());
    }

    @Test
    @DisplayName("Symboliska länkar läses inte in, så att en länk inte kan peka ut filer utanför mappen")
    void symbolicLinksAreSkipped() throws IOException {
        Path outside = Files.createTempFile("utanfor", ".txt");
        Files.writeString(outside, KIRUNA);
        Path folder = Files.createDirectories(dir.resolve("mapp"));
        try {
            Files.createSymbolicLink(folder.resolve("lank.txt"), outside);
        } catch (IOException | UnsupportedOperationException e) {
            // Windows kräver utvecklarläge eller administratörsrätt för att skapa länkar
            assumeTrue(false, "Kan inte skapa symboliska länkar här: " + e.getMessage());
        } finally {
            outside.toFile().deleteOnExit();
        }

        ImportSummary summary = importer.importPath(folder.toString());

        assertEquals(1, summary.skipped());
        assertEquals(0, repository.countDocuments());
    }

    @Test
    @DisplayName("Ett dokument vars sparning avbröts innan hashen sparades importeras om")
    void interruptedSaveIsRedone() throws IOException {
        Path file = write("venedig.txt", VENEDIG);
        importer.importPath(file.toString());
        // Låtsas att sparningen avbröts: hashen hann aldrig sparas
        mongo.database().getCollection("documents").updateOne(
                new org.bson.Document(), new org.bson.Document("$set", new org.bson.Document("contentHash", null)));

        ImportSummary retry = importer.importPath(file.toString());

        assertEquals(1, retry.updated(), "Filen ska göras om, inte räknas som oförändrad");
        assertEquals(1, repository.countChunks());
    }

    @Test
    @DisplayName("list visar importerade dokument sorterade efter namn, utan själva texten")
    void listShowsImportedDocuments() throws IOException {
        write("stader/venedig.txt", VENEDIG);
        write("stader/kiruna.md", "# Kiruna\n\n" + KIRUNA);
        importer.importPath(dir.toString());

        List<StoredDocument> documents = repository.listDocuments();

        assertEquals(2, documents.size());
        assertEquals("kiruna.md", documents.get(0).fileName());
        assertEquals("stader/kiruna.md", documents.get(0).displayPath());
        assertEquals(1, documents.get(0).chunkCount());
        assertNotNull(documents.get(0).updatedAt());
        assertNull(documents.get(0).content(), "Texten ska inte hämtas till listan");
    }

    @Test
    @DisplayName("show hittar dokument oavsett stora och små bokstäver och utan filändelse")
    void findByFileNameIsForgiving() throws IOException {
        importer.importPath(write("Venedig.txt", VENEDIG).toString());

        assertEquals(1, repository.findByFileName("venedig").size());
        assertEquals(1, repository.findByFileName("VENEDIG.TXT").size());
        assertEquals(VENEDIG, repository.findByFileName("venedig").getFirst().content());
        assertTrue(repository.findByFileName("ven").isEmpty(), "Bara hela namn ska matcha");
    }

    @Test
    @DisplayName("Tecken som . och * i namnet tolkas inte som sökmönster")
    void fileNameIsNotTreatedAsPattern() throws IOException {
        importer.importPath(write("venedig.txt", VENEDIG).toString());

        assertTrue(repository.findByFileName("ven.dig").isEmpty());
        assertTrue(repository.findByFileName(".*").isEmpty());
    }

    @Test
    @DisplayName("Import som ändrar databasen tömmer cachade sökresultat")
    void importClearsCachedResults() throws IOException {
        cache.putResults("search", "kanaler", List.of());
        assertTrue(cache.getResults("search", "kanaler").isPresent());

        importer.importPath(write("venedig.txt", VENEDIG).toString());

        assertTrue(cache.getResults("search", "kanaler").isEmpty(), "Gamla sökresultat ska ha tömts");
    }
}
