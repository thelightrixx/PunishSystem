package de.lightrixx.punish.net;

import java.io.DataInputStream;
import java.io.IOException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

/**
 * Anhang innerhalb des signierten v8-Pakets. Alte Leser enden nach den bekannten Feldern.
 * Die ID ist pro Versuch neu, die Transportbindung bleibt auf beiden Seiten lokal.
 */
public record UpdateTransfer(UUID versuch, String sha256) {
    private static final int KENNUNG = 0x55504401;

    public UpdateTransfer {
        Objects.requireNonNull(versuch, "versuch");
        if (sha256 == null || !sha256.matches("[0-9a-fA-F]{64}")) {
            throw new IllegalArgumentException("Ungültige SHA-256-Summe.");
        }
        sha256 = sha256.toLowerCase(java.util.Locale.ROOT);
    }

    public byte[] ergaenze(byte[] paket) throws IOException {
        return Protokoll.nachricht(paket[0] & 0xff, out -> {
            out.write(paket, 1, paket.length - 1);
            out.writeInt(KENNUNG);
            out.writeLong(versuch.getMostSignificantBits());
            out.writeLong(versuch.getLeastSignificantBits());
            out.write(HexFormat.of().parseHex(sha256));
        });
    }

    /** Nur ein exakt am Ende der v8-Felder abgeschlossenes Paket ist eine Altnachricht. */
    public static UpdateTransfer liesAnhang(DataInputStream nutzdaten) throws IOException {
        // Protokoll.paket liefert einen auf genau dieses Paket begrenzten ByteArrayInputStream.
        if (nutzdaten.available() == 0) {
            return null;
        }
        if (nutzdaten.available() != 52 || nutzdaten.readInt() != KENNUNG) {
            throw new IOException("Ungültiger Update-Anhang.");
        }
        var id = new UUID(nutzdaten.readLong(), nutzdaten.readLong());
        return new UpdateTransfer(id, HexFormat.of().formatHex(nutzdaten.readNBytes(32)));
    }
}
