package se.grupp.nosqlsok.search;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Hybridsökning: kombinerar fulltext och vektorsökning med Reciprocal Rank Fusion (RRF).
 *
 * Fulltext och vektor ger poäng på helt olika skalor, så poängen går inte att jämföra.
 * RRF använder i stället placeringen: en chunk på plats r i en lista får 1 / (K + r),
 * och summan från båda listorna avgör. En chunk som hamnar högt i båda listorna vinner.
 *
 * Poängen räknas om till 0–1, där 1 betyder förstaplats i båda listorna.
 */
public class HybridSearch {

    /** Standardvärdet för RRF. Ett högt K jämnar ut skillnaden mellan plats 1 och plats 2. */
    static final int K = 60;

    /** Antal kandidater som hämtas från varje sökning innan de slås ihop. */
    static final int CANDIDATES = 10;

    private final TextSearcher fullText;
    private final VectorSearcher vectorSearch;

    public HybridSearch(TextSearcher fullText, VectorSearcher vectorSearch) {
        this.fullText = fullText;
        this.vectorSearch = vectorSearch;
    }

    public List<SearchHit> search(String query, float[] queryVector, int limit) throws InterruptedException {
        List<SearchHit> textHits = fullText.search(query, CANDIDATES);
        List<SearchHit> vectorHits = vectorSearch.search(queryVector, CANDIDATES);
        return fuse(textHits, vectorHits, limit);
    }

    /** Slår ihop två rangordnade listor. Ligger utanför search() så att den kan testas utan databas. */
    static List<SearchHit> fuse(List<SearchHit> textHits, List<SearchHit> vectorHits, int limit) {
        Map<String, Candidate> candidates = new LinkedHashMap<>();
        addRanks(candidates, textHits, true);
        addRanks(candidates, vectorHits, false);

        double maxScore = 2.0 / (K + 1);   // förstaplats i båda listorna
        List<SearchHit> result = new ArrayList<>();
        candidates.values().stream()
                .sorted(Comparator.comparingDouble(Candidate::score).reversed())
                .limit(limit)
                .forEach(c -> result.add(new SearchHit(
                        c.hit.documentId(),
                        c.hit.fileName(),
                        c.hit.chunkIndex(),
                        c.score() / maxScore,
                        c.origin() + " " + c.hit.snippet())));
        return result;
    }

    private static void addRanks(Map<String, Candidate> candidates, List<SearchHit> hits, boolean fullText) {
        for (int i = 0; i < hits.size(); i++) {
            SearchHit hit = hits.get(i);
            Candidate candidate = candidates.computeIfAbsent(hit.chunkKey(), key -> new Candidate(hit));
            if (fullText) {
                candidate.textRank = i + 1;
            } else {
                candidate.vectorRank = i + 1;
            }
        }
    }

    /** En chunk med dess placering i respektive lista (0 = fanns inte med). */
    private static class Candidate {
        final SearchHit hit;   // fulltextträffen läggs till först, så dess utdrag runt sökordet används
        int textRank;
        int vectorRank;

        Candidate(SearchHit hit) {
            this.hit = hit;
        }

        double score() {
            double score = 0;
            if (textRank > 0) {
                score += 1.0 / (K + textRank);
            }
            if (vectorRank > 0) {
                score += 1.0 / (K + vectorRank);
            }
            return score;
        }

        /** Visar var träffen kom ifrån, t.ex. "[fulltext 2, vektor 1]". */
        String origin() {
            List<String> parts = new ArrayList<>();
            if (textRank > 0) {
                parts.add("fulltext " + textRank);
            }
            if (vectorRank > 0) {
                parts.add("vektor " + vectorRank);
            }
            return "[" + String.join(", ", parts) + "]";
        }
    }
}
