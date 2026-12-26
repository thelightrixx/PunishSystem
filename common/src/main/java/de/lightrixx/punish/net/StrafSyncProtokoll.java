package de.lightrixx.punish.net;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Vollständiger Strafabgleich für Teilnehmer mit bestätigter Snapshot-Fähigkeit. */
public final class StrafSyncProtokoll {
    public static final String HELLO_PRAEFIX = "straf1:";
    public static final int BEGINN = 0x2D;
    public static final int TEIL = 0x2E;
    public static final int ENDE = 0x2F;
    public static final int QUITTUNG = 0x30;
    public static final int ARTEN = 5;
    public static final int MAX_EINTRAEGE_JE_ART = 100_000;
    public static final long MAX_SNAPSHOT_BYTES = 64L * 1024 * 1024;
    private static final int TEIL_KOPF = 1 + Long.BYTES + Integer.BYTES;

    private StrafSyncProtokoll() {
    }

    @FunctionalInterface
    interface Schreiber<T> {
        void schreibe(DataOutput out, T eintrag) throws IOException;
    }

    @FunctionalInterface
    interface Leser<T> {
        T lies(DataInput in) throws IOException;
    }

    public record Bestaende(List<Protokoll.MuteEintrag> mutes, List<Protokoll.IpMuteEintrag> ipMutes,
                            List<Protokoll.BanEintrag> banns, List<Protokoll.TimeoutEintrag> timeouts,
                            List<Protokoll.FreezeEintrag> freezes) {
    }

    public record Start(long generation, int teile) {
    }

    public record Teil(long generation, int index, Protokoll.Paket paket) {
    }

    public static List<byte[]> pakete(long generation, Bestaende stand, boolean snapshot) throws IOException {
        var pakete = new Paketfolge();
        if (snapshot) {
            sammelpakete(pakete, generation, Protokoll.MUTE_SYNC, stand.mutes(), Protokoll::schreibeMute);
            sammelpakete(pakete, generation, Protokoll.IP_MUTE_SYNC, stand.ipMutes(), Protokoll::schreibeIpMute);
            sammelpakete(pakete, generation, Protokoll.BAN_SYNC, stand.banns(), Protokoll::schreibeBan);
            sammelpakete(pakete, generation, Protokoll.TIMEOUT_SYNC, stand.timeouts(), Protokoll::schreibeTimeout);
            sammelpakete(pakete, generation, Protokoll.FREEZE_SYNC, stand.freezes(), Protokoll::schreibeFreeze);
            int teile = pakete.liste.size();
            pakete.addFirst(Protokoll.nachricht(BEGINN, out -> {
                out.writeLong(generation);
                out.writeInt(teile);
            }));
            pakete.add(markierung(ENDE, generation));
        } else {
            // v8-Altpartner kennen den gemeinsamen Rahmen mit einzelnen SETZEN-Nachrichten.
            pakete.add(Protokoll.syncBegin(generation));
            einzelpakete(pakete, Protokoll.MUTE_SETZEN, stand.mutes(), Protokoll::schreibeMute);
            einzelpakete(pakete, Protokoll.IP_MUTE_SETZEN, stand.ipMutes(), Protokoll::schreibeIpMute);
            einzelpakete(pakete, Protokoll.BAN_SETZEN, stand.banns(), Protokoll::schreibeBan);
            einzelpakete(pakete, Protokoll.TIMEOUT_SETZEN, stand.timeouts(), Protokoll::schreibeTimeout);
            einzelpakete(pakete, Protokoll.FREEZE_SETZEN, stand.freezes(), Protokoll::schreibeFreeze);
            pakete.add(Protokoll.syncEnd(generation));
        }
        return pakete.liste;
    }

    // Den Speicherbedarf bereits beim Erzeugen begrenzen, vor Signatur und Transportkopien.
    private static final class Paketfolge {
        private final List<byte[]> liste = new ArrayList<>();
        private long bytes;

        private void pruefe(byte[] paket) throws IOException {
            bytes += (long) paket.length + Protokoll.MAX_PLUGIN_PAKET - Protokoll.MAX_PLUGIN_NUTZPAKET;
            if (bytes > MAX_SNAPSHOT_BYTES) {
                throw new IOException("Vollabgleich überschreitet das Limit von 64 MiB inklusive Rahmen.");
            }
        }

        void add(byte[] paket) throws IOException {
            pruefe(paket);
            liste.add(paket);
        }

        void addFirst(byte[] paket) throws IOException {
            pruefe(paket);
            liste.addFirst(paket);
        }
    }

    private static <T> void sammelpakete(Paketfolge pakete, long generation, int typ, List<T> liste,
                                        Schreiber<T> schreiber) throws IOException {
        if (liste.size() > MAX_EINTRAEGE_JE_ART) {
            throw new IOException("Zu viele Strafen einer Art für den Vollabgleich.");
        }
        int budget = Protokoll.MAX_PLUGIN_NUTZPAKET - TEIL_KOPF - 1 - Integer.BYTES;
        List<byte[]> eintraege = new ArrayList<>();
        int bytes = 0;
        for (T eintrag : liste) {
            byte[] kodiert = Protokoll.nachricht(typ, out -> schreiber.schreibe(out, eintrag));
            int laenge = kodiert.length - 1;
            if (laenge > budget) {
                throw new IOException("Einzelne Strafe übersteigt das Paketbudget.");
            }
            if (bytes + laenge > budget) {
                teilHinzufuegen(pakete, generation, typ, eintraege);
                eintraege.clear();
                bytes = 0;
            }
            eintraege.add(kodiert);
            bytes += laenge;
        }
        teilHinzufuegen(pakete, generation, typ, eintraege);
    }

    private static void teilHinzufuegen(Paketfolge pakete, long generation, int typ, List<byte[]> eintraege)
            throws IOException {
        int index = pakete.liste.size();
        pakete.add(Protokoll.nachricht(TEIL, out -> {
            out.writeLong(generation);
            out.writeInt(index);
            out.writeByte(typ);
            out.writeInt(eintraege.size());
            for (byte[] eintrag : eintraege) {
                out.write(eintrag, 1, eintrag.length - 1);
            }
        }));
    }

    private static <T> void einzelpakete(Paketfolge pakete, int typ, List<T> liste, Schreiber<T> schreiber)
            throws IOException {
        if (liste.size() > MAX_EINTRAEGE_JE_ART) {
            throw new IOException("Zu viele Strafen einer Art für den Altpartner.");
        }
        for (T eintrag : liste) {
            byte[] paket = Protokoll.nachricht(typ, out -> schreiber.schreibe(out, eintrag));
            if (paket.length > Protokoll.MAX_PLUGIN_NUTZPAKET) {
                throw new IOException("Einzelne Strafe übersteigt das Paketbudget des Altpartners.");
            }
            pakete.add(paket);
        }
    }

    public static Start leseStart(java.io.DataInputStream in) throws IOException {
        long generation = leseMarkierung(in);
        int teile = in.readInt();
        if (teile < ARTEN || teile > ARTEN * MAX_EINTRAEGE_JE_ART || in.available() != 0) {
            throw new IOException("Ungültige Anzahl Strafsnapshot-Teile.");
        }
        return new Start(generation, teile);
    }

    public static Teil leseTeil(java.io.DataInputStream in) throws IOException {
        return new Teil(leseMarkierung(in), in.readInt(), Protokoll.paket(in.readAllBytes()));
    }

    public static byte[] markierung(int typ, long generation) throws IOException {
        return Protokoll.nachricht(typ, out -> out.writeLong(generation));
    }

    public static long leseMarkierung(DataInput in) throws IOException {
        return Protokoll.leseSyncGeneration(in);
    }

    static <T> byte[] schreiben(int typ, List<T> eintraege, Schreiber<T> schreiber) throws IOException {
        List<T> liste = eintraege == null ? List.of() : eintraege;
        return Protokoll.nachricht(typ, out -> {
            out.writeInt(liste.size());
            for (T eintrag : liste) {
                schreiber.schreibe(out, eintrag);
            }
        });
    }

    static <T> List<T> lesen(DataInput in, String art, Leser<T> leser) throws IOException {
        int anzahl = in.readInt();
        if (anzahl < 0 || anzahl > MAX_EINTRAEGE_JE_ART) {
            throw new IOException("Ungültige " + art + "-Anzahl: " + anzahl);
        }
        List<T> liste = new ArrayList<>(Math.min(anzahl, 1024));
        for (int i = 0; i < anzahl; i++) {
            liste.add(leser.lies(in));
        }
        return liste;
    }
}
