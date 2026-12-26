package de.lightrixx.punish.velocity;

import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.util.PluginVersion;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** Version, Variante und Vormerkung gehören zur selben bestätigten Transportsitzung. */
final class BridgeMeldungen {
    // HELLO wird alle zwei Minuten wiederholt. Ein einzelner Ausfall ist tolerierbar.
    private static final long FRIST = TimeUnit.MINUTES.toNanos(5);

    record Ansicht(String version, String variante, String detail, boolean verbunden) {}
    private record Meldung(Object bindung, Protokoll.UpdateStand stand, long zeit) {}
    private final ConcurrentHashMap<String, Meldung> meldungen = new ConcurrentHashMap<>();

    void trenne(String name) {
        meldungen.remove(name);
    }

    void empfangen(String name, Object bindung, Protokoll.UpdateStand stand, long jetzt) {
        if (bindung != null) meldungen.put(name, new Meldung(bindung, stand, jetzt));
    }

    Ansicht lies(String name, Object bindung, long jetzt) {
        var meldung = meldungen.get(name);
        if (bindung == null) return fehlt("getrennt oder noch nicht verbunden");
        if (meldung == null || meldung.bindung() != bindung) return fehlt("wartet auf Meldung dieser Sitzung");
        long alter = jetzt - meldung.zeit();
        String zeit = "vor " + TimeUnit.NANOSECONDS.toSeconds(alter) + " s";
        if (alter >= FRIST) return fehlt("letzte Meldung " + zeit + ", Verbindung prüfen");
        var stand = meldung.stand();
        boolean varianteBekannt = Protokoll.UPDATE_VARIANTEN.contains(stand.variante());
        String version = varianteBekannt && PluginVersion.istGueltig(stand.version())
                ? stand.version() : "unbekannt";
        String variante = varianteBekannt ? stand.variante() : "unbekannt";
        String pending = switch (stand.vorgemerkt()) {
            case "keine" -> "keine Vormerkung";
            case "unklar" -> "Update-Ordner prüfen";
            case "unbekannt" -> "Vormerkung unbekannt";
            default -> "vorgemerkt " + stand.vorgemerkt() + " (" + stand.quelle() + "), Neustart prüfen";
        };
        return new Ansicht(version, variante, "Sitzung bestätigt " + zeit + ", " + pending, true);
    }

    private static Ansicht fehlt(String grund) {
        return new Ansicht("unbekannt", "unbekannt", grund, false);
    }
}
