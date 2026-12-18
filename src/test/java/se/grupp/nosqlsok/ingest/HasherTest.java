package se.grupp.nosqlsok.ingest;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HasherTest {

    @Test
    @DisplayName("Ger känt SHA-256-värde för \"abc\"")
    void knownValue() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Hasher.sha256("abc"));
    }

    @Test
    @DisplayName("Svenska tecken hashas som UTF-8")
    void swedishCharactersUseUtf8() {
        assertEquals("42b9531b9d0dca8a6bb391cd159bddcac13eb45a421eb51b703056bededdcd5d",
                Hasher.sha256("Malmö är en stad i Skåne."));
    }

    @Test
    @DisplayName("Samma innehåll ger samma hash, vilket används för att hitta dubbletter")
    void sameContentSameHash() {
        assertEquals(Hasher.sha256("Reykjavik är Islands huvudstad."),
                Hasher.sha256("Reykjavik är Islands huvudstad."));
    }

    @Test
    @DisplayName("Minsta ändring ger en helt ny hash, vilket används för att hitta ändrade filer")
    void smallChangeNewHash() {
        assertNotEquals(Hasher.sha256("Reykjavik är Islands huvudstad."),
                Hasher.sha256("Reykjavik är Islands huvudstad!"));
    }

    @Test
    @DisplayName("Hashen är 64 tecken hexadecimalt")
    void hashFormat() {
        String hash = Hasher.sha256("vad som helst");
        assertEquals(64, hash.length());
        assertTrue(hash.matches("[0-9a-f]{64}"));
    }
}
