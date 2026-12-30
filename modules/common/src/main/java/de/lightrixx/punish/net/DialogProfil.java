package de.lightrixx.punish.net;

import java.util.List;

/** Persönliche Bedienung. Rechte und Bestätigungspflichten bleiben unabhängig vom Profil. */
public record DialogProfil(String start, String einheit, int zeilen, boolean ton, boolean details,
                           boolean reports, boolean strafen, boolean filter, String bereich) {
    public static final List<String> START = List.of("Zentrale", "Reports", "Fälle", "Klassisch");
    public static final List<String> EINHEITEN = List.of("Sekunden", "Minuten", "Stunden", "Tage", "Wochen");
    public static final DialogProfil STANDARD = new DialogProfil("Zentrale", "Minuten", 10, true, false,
            true, true, true, "Global");

    public DialogProfil {
        if (!START.contains(start) || !EINHEITEN.contains(einheit) || zeilen < 3 || zeilen > 15
                || !List.of("Global", "Aktueller Server").contains(bereich)) {
            throw new IllegalArgumentException("Ungültige Einstellungen.");
        }
    }

    public String kodiert() {
        return String.join("|", start, einheit, Integer.toString(zeilen), wert(ton), wert(details),
                wert(reports), wert(strafen), wert(filter), bereich);
    }

    private static String wert(boolean aktiv) {
        return aktiv ? "1" : "0";
    }

    public static DialogProfil lesen(String text) {
        String[] feld = text.split("[|]", -1);
        if (feld.length != 9) { throw new IllegalArgumentException("Profil unvollständig."); }
        for (int i = 3; i <= 7; i++) {
            if (!feld[i].matches("[01]")) { throw new IllegalArgumentException("Ungültiger Schalter."); }
        }
        return new DialogProfil(feld[0], feld[1], Integer.parseInt(feld[2]), feld[3].equals("1"),
                feld[4].equals("1"), feld[5].equals("1"), feld[6].equals("1"), feld[7].equals("1"), feld[8]);
    }
}
