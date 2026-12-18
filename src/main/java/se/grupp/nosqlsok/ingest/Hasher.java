package se.grupp.nosqlsok.ingest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Beräknar SHA-256 av filinnehållet. Samma innehåll ger alltid samma hash,
 * oavsett filnamn, vilket används för att hitta dubbletter och ändrade filer.
 */
public final class Hasher {

    private Hasher() {
    }

    public static String sha256(String content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(content.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 saknas i Java-installationen", e);
        }
    }
}
