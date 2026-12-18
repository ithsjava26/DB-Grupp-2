package se.grupp.nosqlsok.search;

import com.fasterxml.jackson.annotation.JsonCreator;

/**
 * En sökträff: vilken fil och chunk, hur bra den matchade och ett utdrag ur texten.
 *
 * documentId skiljer på två filer med samma namn i olika mappar, till exempel när
 * hybridsökningen slår ihop träffar. fileName används bara för att visa träffen.
 */
public record SearchHit(String documentId, String fileName, int chunkIndex, double score, String snippet) {

    /** Jackson ska använda den här konstruktorn när träffar läses från cachen. */
    @JsonCreator
    public SearchHit {
    }

    /** Träff där filnamnet också får vara id, för tester som inte använder databasen. */
    public SearchHit(String fileName, int chunkIndex, double score, String snippet) {
        this(fileName, fileName, chunkIndex, score, snippet);
    }

    /** Nyckel som är unik för en chunk i ett visst dokument. */
    public String chunkKey() {
        return documentId + "#" + chunkIndex;
    }
}
