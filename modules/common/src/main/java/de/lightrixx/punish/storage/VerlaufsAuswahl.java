package de.lightrixx.punish.storage;

import de.lightrixx.punish.model.HistoryEntry;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/** Auswertung der bestätigten Akten oder der aktuellen Arbeitskopie, ohne Speicherzugriffe. */
final class VerlaufsAuswahl {
    private VerlaufsAuswahl() {
    }

    private static final Comparator<HistoryEntry> AUFSTEIGEND =
            Comparator.comparingLong(HistoryEntry::zeitstempel).thenComparingLong(HistoryEntry::id);

    record Auswahl(List<HistoryEntry> eintraege, int anzahl) {}

    private record Kopf(List<HistoryEntry> liste, int position) {
        HistoryEntry eintrag() {
            return liste.get(position);
        }
    }

    static Auswahl global(Collection<List<HistoryEntry>> listen, int limit, int zaehlgrenze) {
        // Pro geordneter Liste genügt zunächst der jüngste Eintrag. Ein älterer Kopf
        // außerhalb der ersten „limit“ kann auch mit keinem Vorgänger zum Zug kommen.
        var ordnung = Comparator.comparing(Kopf::eintrag, AUFSTEIGEND);
        var koepfe = new PriorityQueue<Kopf>(ordnung);
        var unsortiert = neueAuswahl(limit);
        int anzahl = 0;
        boolean vollstaendig = true;
        for (var liste : listen) {
            if (liste.isEmpty()) continue;
            if (liste.size() > limit - anzahl) vollstaendig = false;
            if (!chronologisch(liste)) {
                anzahl += waehleNeueste(liste, unsortiert, limit, zaehlgrenze - anzahl);
                continue;
            }
            anzahl += Math.min(liste.size(), zaehlgrenze - anzahl);
            if (koepfe.size() == limit) {
                if (AUFSTEIGEND.compare(liste.getLast(), koepfe.element().eintrag()) <= 0) continue;
                koepfe.remove();
            }
            koepfe.add(new Kopf(liste, liste.size() - 1));
        }

        if (vollstaendig && unsortiert.isEmpty()) {
            var alle = new ArrayList<HistoryEntry>(anzahl);
            for (var kopf : koepfe) {
                alle.addAll(kopf.liste());
            }
            alle.sort(AUFSTEIGEND.reversed());
            return new Auswahl(List.copyOf(alle), anzahl);
        }
        var kandidaten = new PriorityQueue<Kopf>(ordnung.reversed());
        kandidaten.addAll(koepfe);
        if (!unsortiert.isEmpty()) {
            var rest = umkehren(unsortiert).reversed();
            kandidaten.add(new Kopf(rest, rest.size() - 1));
        }
        var treffer = new ArrayList<HistoryEntry>(Math.min(limit, anzahl));
        while (!kandidaten.isEmpty() && treffer.size() < limit) {
            Kopf kopf = kandidaten.remove();
            treffer.add(kopf.eintrag());
            if (kopf.position() > 0) {
                kandidaten.add(new Kopf(kopf.liste(), kopf.position() - 1));
            }
        }
        return new Auswahl(List.copyOf(treffer), anzahl);
    }

    private static boolean chronologisch(List<HistoryEntry> liste) {
        HistoryEntry vorher = null;
        for (var eintrag : liste) {
            if (eintrag == null || vorher != null && AUFSTEIGEND.compare(vorher, eintrag) > 0) {
                return false;
            }
            vorher = eintrag;
        }
        return true;
    }

    private static PriorityQueue<HistoryEntry> neueAuswahl(int limit) {
        return new PriorityQueue<>(Math.min(16, limit), AUFSTEIGEND);
    }

    private static void waehleNeueste(List<HistoryEntry> liste, PriorityQueue<HistoryEntry> queue, int limit) {
        waehleNeueste(liste, queue, limit, 0);
    }

    private static int waehleNeueste(List<HistoryEntry> liste, PriorityQueue<HistoryEntry> queue,
                                     int limit, int zaehlgrenze) {
        int anzahl = 0;
        for (HistoryEntry eintrag : liste) {
            if (eintrag == null) {
                continue;
            }
            anzahl++;
            if (queue.size() < limit) {
                queue.offer(eintrag);
            } else if (AUFSTEIGEND.compare(eintrag, queue.peek()) > 0) {
                queue.poll();
                queue.offer(eintrag);
            }
        }
        return Math.min(zaehlgrenze, anzahl);
    }

    static List<HistoryEntry> neueste(List<HistoryEntry> liste, int limit) {
        int cap = Math.min(limit, 5000);
        PriorityQueue<HistoryEntry> queue = neueAuswahl(cap);
        waehleNeueste(liste, queue, cap);
        return umkehren(queue);
    }

    private static List<HistoryEntry> umkehren(PriorityQueue<HistoryEntry> queue) {
        List<HistoryEntry> ergebnis = new ArrayList<>(queue.size());
        while (!queue.isEmpty()) {
            HistoryEntry naechster = queue.poll();
            if (naechster != null) {
                ergebnis.add(naechster);
            }
        }
        List<HistoryEntry> umgekehrt = new ArrayList<>(ergebnis.size());
        for (int i = ergebnis.size() - 1; i >= 0; i--) umgekehrt.add(ergebnis.get(i));
        return umgekehrt;
    }
}
