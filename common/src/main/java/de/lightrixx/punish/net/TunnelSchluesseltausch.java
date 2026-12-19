package de.lightrixx.punish.net;

import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;

/** Ein X25519-Schlüsselpaar pro Anmeldung. Beide öffentlichen Schlüssel sind Teil des Sitzungskontexts. */
final class TunnelSchluesseltausch {
    // X25519 SubjectPublicKeyInfo nach RFC 8410.
    static final int LAENGE = 44;
    private final KeyPair paar;

    TunnelSchluesseltausch() throws IOException {
        try {
            paar = KeyPairGenerator.getInstance("X25519").generateKeyPair();
            if (oeffentlich().length != LAENGE) {
                throw new IOException("Unerwartetes X25519-Schlüsselformat.");
            }
        } catch (GeneralSecurityException e) {
            throw new IOException("X25519-Schlüsselpaar konnte nicht erzeugt werden.", e);
        }
    }

    byte[] oeffentlich() {
        return paar.getPublic().getEncoded();
    }

    record Schluessel(byte[] id, byte[] hin, byte[] zurueck) { }

    Schluessel ableiten(boolean proxy, String name, byte[] anfrage, byte[] gegenstelle,
                         byte[] hin, byte[] zurueck) throws IOException {
        try {
            var fremd = KeyFactory.getInstance("X25519").generatePublic(new X509EncodedKeySpec(gegenstelle));
            var austausch = KeyAgreement.getInstance("X25519");
            austausch.init(paar.getPrivate());
            austausch.doPhase(fremd, true);
            byte[] geheim = austausch.generateSecret();
            try {
                byte[] kennung = ("punish-session-v8:x25519:" + name + ":").getBytes(StandardCharsets.UTF_8);
                byte[] kontext = ByteBuffer.allocate(kennung.length + anfrage.length + 2 * LAENGE)
                        .put(kennung).put(anfrage).put(proxy ? gegenstelle : oeffentlich())
                        .put(proxy ? oeffentlich() : gegenstelle).array();
                byte[] id = Arrays.copyOf(MessageDigest.getInstance("SHA-256").digest(kontext), 16);
                return new Schluessel(id, hkdf(hin, geheim, kontext, (byte) 1),
                        hkdf(zurueck, geheim, kontext, (byte) 2));
            } finally {
                Arrays.fill(geheim, (byte) 0);
            }
        } catch (GeneralSecurityException e) {
            throw new IOException("X25519-Schlüsselaustausch fehlgeschlagen.", e);
        }
    }

    // HKDF-SHA256 (RFC 5869), ein Ausgabeblock pro Richtung mit dem jeweiligen PSK als Salt.
    private static byte[] hkdf(byte[] salt, byte[] geheim, byte[] kontext, byte richtung)
            throws GeneralSecurityException {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(salt, "HmacSHA256"));
        byte[] prk = mac.doFinal(geheim);
        try {
            mac.init(new SecretKeySpec(prk, "HmacSHA256"));
            mac.update(kontext);
            mac.update(richtung);
            mac.update((byte) 1);
            return mac.doFinal();
        } finally {
            Arrays.fill(prk, (byte) 0);
        }
    }
}
