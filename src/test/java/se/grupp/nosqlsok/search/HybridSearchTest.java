package se.grupp.nosqlsok.search;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testar sammanslagningen med Reciprocal Rank Fusion, utan databas.
 */
class HybridSearchTest {

    private static SearchHit hit(String fileName, double score) {
        return new SearchHit(fileName, 0, score, "utdrag ur " + fileName);
    }

    @Test
    @DisplayName("Träff som finns i båda listorna slår träffar som bara finns i en")
    void hitInBothListsWins() {
        List<SearchHit> text = List.of(hit("reykjavik.txt", 2.0), hit("tromso.txt", 1.5));
        List<SearchHit> vector = List.of(hit("kiruna.md", 0.81), hit("tromso.txt", 0.80));

        List<SearchHit> fused = HybridSearch.fuse(text, vector, 3);

        assertEquals("tromso.txt", fused.getFirst().fileName());
    }

    @Test
    @DisplayName("Förstaplats i båda listorna ger hybridpoängen 1,0")
    void firstInBothGivesOne() {
        List<SearchHit> fused = HybridSearch.fuse(List.of(hit("venedig.md", 3.0)), List.of(hit("venedig.md", 0.8)), 3);
        assertEquals(1.0, fused.getFirst().score(), 1e-9);
    }

    @Test
    @DisplayName("Träff som bara finns i en lista kommer ändå med")
    void hitInOneListIsIncluded() {
        List<SearchHit> fused = HybridSearch.fuse(List.of(hit("reykjavik.txt", 1.0)), List.of(hit("kiruna.md", 0.8)), 3);

        assertEquals(2, fused.size());
        assertTrue(fused.stream().anyMatch(h -> h.fileName().equals("reykjavik.txt")),
                "Reykjavik ska komma med via fulltext även om vektorsökningen missade den");
    }

    @Test
    @DisplayName("Råpoängen påverkar inte ordningen, bara placeringen")
    void onlyRankMatters() {
        // Fulltext-poängen är mycket högre än vektor-poängen, men placeringen är densamma
        List<SearchHit> text = List.of(hit("a.txt", 100.0), hit("b.txt", 99.0));
        List<SearchHit> vector = List.of(hit("b.txt", 0.9), hit("a.txt", 0.1));

        List<SearchHit> fused = HybridSearch.fuse(text, vector, 2);

        assertEquals(fused.get(0).score(), fused.get(1).score(), 1e-9);
    }

    @Test
    @DisplayName("Resultatet begränsas till önskat antal")
    void limitIsRespected() {
        List<SearchHit> text = List.of(hit("a.txt", 1), hit("b.txt", 1), hit("c.txt", 1));
        List<SearchHit> vector = List.of(hit("d.txt", 1), hit("e.txt", 1));

        assertEquals(3, HybridSearch.fuse(text, vector, 3).size());
    }

    @Test
    @DisplayName("Utdraget visar var träffen kom ifrån och använder fulltextens utdrag")
    void snippetShowsOrigin() {
        SearchHit textHit = new SearchHit("tromso.txt", 0, 1.0, "…se norrsken…");
        SearchHit vectorHit = new SearchHit("tromso.txt", 0, 0.8, "Tromsø ligger i norra Norge…");

        SearchHit fused = HybridSearch.fuse(List.of(textHit), List.of(vectorHit), 1).getFirst();

        assertEquals("[fulltext 1, vektor 1] …se norrsken…", fused.snippet());
    }

    @Test
    @DisplayName("Samma fil men olika chunks räknas som olika träffar")
    void differentChunksAreSeparate() {
        SearchHit chunk0 = new SearchHit("kiruna.md", 0, 1.0, "gruvan");
        SearchHit chunk1 = new SearchHit("kiruna.md", 1, 1.0, "norrsken");

        assertEquals(2, HybridSearch.fuse(List.of(chunk0), List.of(chunk1), 3).size());
    }

    @Test
    @DisplayName("Filer med samma namn i olika mappar slås inte ihop")
    void sameFileNameInDifferentFoldersIsSeparate() {
        SearchHit stader = new SearchHit("id-stader", "reykjavik.txt", 0, 1.0, "geotermisk energi");
        SearchHit kantfall = new SearchHit("id-kantfall", "reykjavik.txt", 0, 0.9, "geotermisk energi");

        List<SearchHit> fused = HybridSearch.fuse(List.of(stader), List.of(kantfall), 3);

        assertEquals(2, fused.size());
        assertEquals("id-stader", fused.getFirst().documentId());
    }

    @Test
    @DisplayName("Två tomma listor ger tomt resultat")
    void emptyLists() {
        assertTrue(HybridSearch.fuse(List.of(), List.of(), 3).isEmpty());
    }
}
