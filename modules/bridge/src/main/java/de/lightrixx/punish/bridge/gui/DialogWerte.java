package de.lightrixx.punish.bridge.gui;

import de.lightrixx.punish.net.DialogProfil;

import java.util.List;

final class DialogWerte {
    private DialogWerte() {}

    static boolean unterstuetzt(String version) {
        if (version == null) { return false; }
        return version.matches("1\\.21\\.(?:[89]|[1-9][0-9]+)") || version.startsWith("26.");
    }

    static int maximum(String einheit) {
        return switch (einheit) {
            case "Sekunden", "Minuten" -> 59;
            case "Stunden" -> 23;
            case "Tage" -> 30;
            case "Wochen" -> 52;
            default -> throw new IllegalArgumentException("Unbekannte Zeiteinheit.");
        };
    }

    static String dauer(String einheit, int wert) {
        if (wert < 1 || wert > maximum(einheit)) { throw new IllegalArgumentException("Ungültige Dauer."); }
        return wert + List.of("s", "m", "h", "d", "w").get(DialogProfil.EINHEITEN.indexOf(einheit));
    }

    static String bereich(String flag) {
        if (flag.equals("--global")) { return "Global"; }
        return flag.startsWith("--server=") ? flag.substring(9) : flag.substring(2);
    }

    static boolean grund(String text) {
        return GuiSitzung.gueltigerGrund(text) && !text.matches("(?i).*(?:^|\\s)(?:--\\S*|-s|level=\\S*)(?:\\s|$).*");
    }
}
