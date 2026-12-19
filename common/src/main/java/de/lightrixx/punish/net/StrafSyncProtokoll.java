package de.lightrixx.punish.net;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

final class StrafSyncProtokoll {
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
        if (anzahl < 0 || anzahl > 100_000) {
            throw new IOException("Ungültige " + art + "-Anzahl: " + anzahl);
        }
        List<T> liste = new ArrayList<>(Math.min(anzahl, 1024));
        for (int i = 0; i < anzahl; i++) {
            liste.add(leser.lies(in));
        }
        return liste;
    }
}
