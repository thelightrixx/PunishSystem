package de.lightrixx.punish.net;

import java.io.DataInput;
import java.io.EOFException;
import java.io.IOException;
import java.util.Objects;
import java.util.UUID;

import static de.lightrixx.punish.net.Protokoll.CHATFILTER_STEUERUNG;
import static de.lightrixx.punish.net.Protokoll.CHATFILTER_TREFFER;
import static de.lightrixx.punish.net.Protokoll.CHATFILTER_WORT;
import static de.lightrixx.punish.net.Protokoll.ChatfilterSteuerung;
import static de.lightrixx.punish.net.Protokoll.ChatfilterTreffer;
import static de.lightrixx.punish.net.Protokoll.MAX_CHATFILTER_WORT;
import static de.lightrixx.punish.net.Protokoll.leseUuid;
import static de.lightrixx.punish.net.Protokoll.nachricht;
import static de.lightrixx.punish.net.Protokoll.schreibeUuid;

final class ChatfilterProtokoll {
    private ChatfilterProtokoll() {
    }

    static byte[] chatfilterTreffer(ChatfilterTreffer treffer) throws IOException {
        Objects.requireNonNull(treffer, "treffer");
        return nachricht(CHATFILTER_TREFFER, out -> {
            schreibeUuid(out, treffer.uuid());
            out.writeUTF(treffer.name());
            out.writeUTF(treffer.kanal());
            out.writeUTF(treffer.quelle());
            out.writeDouble(treffer.bewertung());
            out.writeUTF(treffer.textHash());
            out.writeUTF(treffer.text());
            out.writeLong(treffer.zeitpunkt());
            out.writeBoolean(treffer.beobachtung());
        });
    }

    static ChatfilterTreffer leseChatfilterTreffer(DataInput in) throws IOException {
        UUID uuid = leseUuid(in);
        if (uuid == null) {
            throw new IOException("ChatfilterTreffer ohne UUID");
        }
        try {
            String name = in.readUTF();
            String kanal = in.readUTF();
            String quelle = in.readUTF();
            double score = in.readDouble();
            String hash = in.readUTF();
            String text = in.readUTF();
            long zeit = in.readLong();
            boolean beobachtung;
            try {
                beobachtung = in.readBoolean();
            } catch (EOFException e) {
                // Ältere Bridges senden noch kein Beobachtungskennzeichen.
                beobachtung = false;
            }
            return new ChatfilterTreffer(uuid, name, kanal, quelle, score, hash, text, zeit, beobachtung);
        } catch (IllegalArgumentException e) {
            throw new IOException("Ungültiger ChatfilterTreffer: " + e.getMessage(), e);
        }
    }

    static byte[] chatfilterSteuerung(Boolean filterAn, Boolean kiAn) throws IOException {
        return nachricht(CHATFILTER_STEUERUNG, out -> {
            out.writeByte(modus(filterAn));
            out.writeByte(modus(kiAn));
        });
    }

    private static int modus(Boolean an) {
        if (an == null) {
            return 0;
        }
        return an ? 2 : 1;
    }

    static ChatfilterSteuerung leseChatfilterSteuerung(DataInput in) throws IOException {
        try {
            return new ChatfilterSteuerung(in.readUnsignedByte(), in.readUnsignedByte());
        } catch (IllegalArgumentException e) {
            throw new IOException("Ungültige ChatfilterSteuerung: " + e.getMessage(), e);
        }
    }

    static byte[] chatfilterWort(String wort) throws IOException {
        String sauber = wort == null ? "" : wort.trim();
        return nachricht(CHATFILTER_WORT, out -> out.writeUTF(sauber));
    }

    static String leseChatfilterWort(DataInput in) throws IOException {
        String wort = in.readUTF();
        if (wort == null || wort.isBlank() || wort.length() > MAX_CHATFILTER_WORT) {
            throw new IOException("Ungültiges Chatfilter-Wort.");
        }
        if (wort.contains("\n") || wort.contains("\r")) {
            throw new IOException("Ungültiges Chatfilter-Wort.");
        }
        return wort.trim();
    }
}
