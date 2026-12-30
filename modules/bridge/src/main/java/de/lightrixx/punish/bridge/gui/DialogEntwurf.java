package de.lightrixx.punish.bridge.gui;

import de.lightrixx.punish.bridge.gui.GuiSitzung.Aktion;
import de.lightrixx.punish.net.DialogProfil;

import java.util.List;
import java.util.regex.Pattern;

import static de.lightrixx.punish.net.Protokoll.MAX_GUI_BEFEHL;

/** Ein Entwurf bleibt beim Wechsel zwischen Formular, Vorlagen und Vorschau erhalten. */
final class DialogEntwurf {
    static final List<Aktion> HAUPTAKTIONEN = List.of(Aktion.WARN, Aktion.KICK, Aktion.MUTE, Aktion.BAN);

    private static final Pattern REGLERZEIT = Pattern.compile("([1-9][0-9]?)([smhdw])");

    final GuiSitzung eingabe = new GuiSitzung();
    private String einheit;
    private int wert = 1;
    private String frei = "";

    DialogEntwurf(String name, Aktion art, String einheit) {
        eingabe.ziel(name);
        eingabe.aktion(art);
        this.einheit = einheit;
    }

    static String label(Aktion art) {
        return switch (art) {
            case WARN -> "Warnen";
            case KICK -> "Kicken";
            case MUTE -> "Stummschalten";
            case BAN -> "Bannen";
            case PERMABANN -> "Dauerhaft bannen";
            case TIMEOUT -> "Timeout";
            case FREEZE -> "Einfrieren";
            case VERSTOSS -> "Verstoß eintragen";
            case NOTE -> "Notiz schreiben";
            default -> throw new IllegalArgumentException("Aufheben nur über die Spielerakte.");
        };
    }

    String einheit() { return einheit; }
    int wert() { return wert; }
    String frei() { return frei; }

    boolean regler(String neu, int zahl) {
        int maximum = DialogWerte.maximum(neu);
        if (zahl < 1 || zahl > DialogWerte.maximum(einheit)) {
            throw new IllegalArgumentException("Dauer außerhalb des Reglers.");
        }
        einheit = neu;
        wert = Math.min(zahl, maximum);
        return zahl == wert;
    }

    void freieZeit(String zeit) {
        if (!zeit.isBlank() && !GuiSitzung.gueltigeDauer(eingabe.aktion(), zeit)) {
            throw new IllegalArgumentException("Ungültige Dauer.");
        }
        frei = zeit;
    }

    void vorlage(String grund, String zeit) {
        eingabe.grund(grund);
        if (!eingabe.aktion().brauchtDauer() || zeit.isBlank()) { return; }
        var treffer = REGLERZEIT.matcher(zeit);
        if (treffer.matches()) {
            int n = Integer.parseInt(treffer.group(1));
            String e = DialogProfil.EINHEITEN.get("smhdw".indexOf(treffer.group(2)));
            if (n <= DialogWerte.maximum(e)) {
                einheit = e;
                wert = n;
                frei = "";
                return;
            }
        }
        freieZeit(zeit);
    }

    String pruefen() {
        var art = eingabe.aktion();
        if (!DialogWerte.grund(eingabe.grund())) {
            return art == Aktion.NOTE ? "Bitte eine Notiz ohne Befehlsoptionen eingeben."
                    : "Bitte einen Grund ohne Befehlsoptionen eingeben.";
        }
        if (art.brauchtDauer()) {
            eingabe.dauer(frei.isEmpty() ? DialogWerte.dauer(einheit, wert) : frei);
        }
        if (!eingabe.bereitZumSenden() || eingabe.baueZeile().length() > MAX_GUI_BEFEHL) {
            return "Bitte Ziel, Dauer und Länge der Eingabe prüfen.";
        }
        return "";
    }

    String vorschau(boolean befehl) {
        var art = eingabe.aktion();
        String zeit = frei.isEmpty() ? wert + " " + einheit : frei;
        if (frei.isEmpty() && wert == 1) {
            zeit = "1 " + switch (einheit) {
                case "Tage" -> "Tag";
                default -> einheit.substring(0, einheit.length() - 1);
            };
        }
        return "Spieler: " + eingabe.ziel() + "\nAktion: " + label(art)
                + (art == Aktion.NOTE ? "\nNotiz: " : "\nGrund: ") + eingabe.grund()
                + (art.brauchtDauer() ? "\nDauer: " + zeit : "")
                + (eingabe.punkte() == null ? "" : "\nStufe: " + eingabe.stufe() + " · " + eingabe.punkte() + " Punkte")
                + "\nGilt für: " + (art.brauchtScope() && !eingabe.scope().equals("--global")
                        ? DialogWerte.bereich(eingabe.scope()) : "Alle Server")
                + (eingabe.silent() ? "\nStille Ausführung" : "")
                + (befehl ? "\n\n" + eingabe.vorschau() : "");
    }
}
