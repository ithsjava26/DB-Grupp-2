package se.grupp.nosqlsok.search;

import java.util.List;

/**
 * Vektorsökning. Implementeras av VectorSearch (MongoDB) och av låtsasklasser i testerna.
 */
public interface VectorSearcher {

    List<SearchHit> search(float[] queryVector, int limit) throws InterruptedException;

    /** Anropas när chunks har tagits bort, eftersom vektorindexet då försvinner med dem. */
    void forgetIndex();
}
