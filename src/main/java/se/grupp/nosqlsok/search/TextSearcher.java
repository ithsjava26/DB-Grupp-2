package se.grupp.nosqlsok.search;

import java.util.List;

/**
 * Fulltextsökning. Implementeras av FullTextSearch (MongoDB) och av låtsasklasser i testerna.
 */
public interface TextSearcher {

    List<SearchHit> search(String query, int limit);
}
