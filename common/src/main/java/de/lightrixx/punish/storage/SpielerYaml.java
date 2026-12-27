package de.lightrixx.punish.storage;

import de.lightrixx.punish.model.CachedPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

final class SpielerYaml {
    private static final Logger LOG = LoggerFactory.getLogger(SpielerYaml.class);
    private static final String SCHLUESSEL_NAME = "name";
    private static final String SCHLUESSEL_LETZTE_IP = "letzte-ip";
    private static final String SCHLUESSEL_ZULETZT_GESEHEN = "zuletzt-gesehen";

    private SpielerYaml() {
    }

    record Bestand(Map<UUID, CachedPlayer> spieler, ConcurrentHashMap<String, Object> quarantaene) { }

    static Bestand lesen(Map<String, Object> daten, boolean bereinigen) {
        var spieler = new HashMap<UUID, CachedPlayer>();
        var quarantaene = new ConcurrentHashMap<String, Object>();
        for (String schluessel : daten.keySet()) {
            try {
                UUID uuid = UUID.fromString(schluessel);
                Map<String, Object> abschnitt = Karten.abschnitt(daten, schluessel);
                if (abschnitt == null) {
                    throw new IllegalArgumentException("Kein Abschnitt für Schlüssel " + schluessel);
                }
                String name = Karten.text(abschnitt, SCHLUESSEL_NAME, "Unbekannt");
                String letzteIp = Karten.text(abschnitt, SCHLUESSEL_LETZTE_IP, "unbekannt");
                if (letzteIp == null || letzteIp.isBlank()) {
                    letzteIp = "unbekannt";
                }
                long zuletztGesehen = Karten.zahl(abschnitt, SCHLUESSEL_ZULETZT_GESEHEN, 0L);
                if (zuletztGesehen <= 0) {
                    if (!bereinigen) {
                        throw new IllegalArgumentException("Ungültige Kontaktzeit in der Migrationsquelle.");
                    }
                    // Unbekanntes Alter begründet weder eine frische IP noch einen aktuellen Namen.
                    zuletztGesehen = 1L;
                }
                spieler.put(uuid, new CachedPlayer(uuid, name, letzteIp, zuletztGesehen));
            } catch (IllegalArgumentException e) {
                LOG.error("Ungültiger Cache-Eintrag '{}'. Er bleibt in Quarantäne, bis die YAML-Datei korrigiert wird.",
                        schluessel, e);
                Object roh = daten.get(schluessel);
                if (roh != null) { quarantaene.put(schluessel, roh); }
            }
        }
        return new Bestand(spieler, quarantaene);
    }

    static Map<String, Object> schreiben(List<CachedPlayer> eintraege, Map<String, Object> rohQuarantaene) {
        Map<String, Object> daten = new LinkedHashMap<>();
        for (CachedPlayer spieler : eintraege) {
            String pfad = spieler.uuid().toString();
            Map<String, Object> abschnitt = new LinkedHashMap<>();
            abschnitt.put(SCHLUESSEL_NAME, spieler.name());
            abschnitt.put(SCHLUESSEL_LETZTE_IP, spieler.letzteIp());
            abschnitt.put(SCHLUESSEL_ZULETZT_GESEHEN, spieler.zuletztGesehen());
            daten.put(pfad, abschnitt);
        }
        rohQuarantaene.forEach(daten::putIfAbsent);
        return daten;
    }
}
