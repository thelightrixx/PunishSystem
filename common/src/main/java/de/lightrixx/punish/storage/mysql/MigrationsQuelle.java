package de.lightrixx.punish.storage.mysql;

import de.lightrixx.punish.storage.YamlSpeicher;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Unveränderter Lesestand für die fachlichen Loader. Kein Reparieren defekter Quellen beim Import. */
final class MigrationsQuelle implements YamlSpeicher {

    private final Map<Path, LadeStatus> dateien = new HashMap<>();
    private final YamlSpeicher quelle;
    private final File daten;

    MigrationsQuelle(File daten, YamlSpeicher quelle) {
        this.daten = daten;
        this.quelle = quelle;
    }

    private Map<String, Object> erfasse(File datei) {
        Path pfad = datei.toPath().toAbsolutePath().normalize();
        if (!Files.notExists(pfad, LinkOption.NOFOLLOW_LINKS)
                && !Files.isRegularFile(pfad, LinkOption.NOFOLLOW_LINKS)) {
            throw defekt(datei);
        }
        LadeStatus status = quelle.ladenOhneWiederherstellung(datei);
        if (status == null || status.fehler() || status.dateiVorhanden() != datei.isFile()) {
            throw defekt(datei);
        }
        Object quarantiniert = status.daten().get("quarantaene");
        if (status.daten().containsKey("quarantaene")
                && (!(quarantiniert instanceof List<?> liste) || !liste.isEmpty())) {
            throw defekt(datei);
        }
        dateien.put(pfad, status);
        return status.daten();
    }

    int karte(File ordner, String name) {
        File datei = new File(ordner, name);
        var werte = erfasse(datei);
        if (werte.values().stream().anyMatch(wert -> !(wert instanceof Map))) {
            throw defekt(datei);
        }
        return werte.size();
    }

    int liste(String dateiname, String feld) {
        File datei = new File(daten, dateiname);
        return liste(datei, erfasse(datei), feld);
    }

    private int liste(File datei, Map<String, Object> roh, String feld) {
        if (roh.isEmpty()) { return 0; }
        if ("reports".equals(feld) && roh.containsKey("zaehler")) {
            try {
                if (Long.parseLong(String.valueOf(roh.get("zaehler"))) < 0) { throw defekt(datei); }
            } catch (NumberFormatException e) {
                throw new IllegalStateException("Ungültiger Reportzähler in " + datei, e);
            }
        }
        if (!(roh.get(feld) instanceof List<?> liste)
                || liste.stream().anyMatch(eintrag -> !(eintrag instanceof Map))) {
            throw defekt(datei);
        }
        return liste.size();
    }

    int ordner(String name, String feld) {
        File ordner = new File(daten, name);
        if (Files.notExists(ordner.toPath(), LinkOption.NOFOLLOW_LINKS)) { return 0; }
        File[] teile = ordner.listFiles((dir, teil) -> teil.endsWith(".yml"));
        if (teile == null || !Files.isDirectory(ordner.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            throw defekt(ordner);
        }
        int anzahl = 0;
        for (File teil : teile) {
            String id = teil.getName().substring(0, teil.getName().length() - 4);
            if (name.equals("history/archive") && id.length() > 36) { id = id.substring(0, 36); }
            try {
                if (!UUID.fromString(id).toString().equalsIgnoreCase(id)) { throw defekt(teil); }
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException("Ungültiger Dateiname im Importordner " + ordner, e);
            }
            anzahl += liste(teil, erfasse(teil), feld);
        }
        return anzahl;
    }

    record Nachrichten(int eintraege, int cursor) { }

    Nachrichten nachrichten() {
        File datei = new File(daten, "missed_broadcasts.yml");
        var roh = erfasse(datei);
        if (!Set.of("eintraege", "cursor").containsAll(roh.keySet())
                || !(roh.getOrDefault("cursor", Map.of()) instanceof Map<?, ?> cursor)) {
            throw defekt(datei);
        }
        for (Object wert : cursor.values()) {
            if (!(wert instanceof Integer || wert instanceof Long) || ((Number) wert).longValue() <= 0) {
                throw defekt(datei);
            }
        }
        return new Nachrichten(roh.containsKey("eintraege") ? liste(datei, roh, "eintraege") : 0, cursor.size());
    }

    @Override public LadeStatus ladenMitStatus(File datei) {
        var stand = dateien.get(datei.toPath().toAbsolutePath().normalize());
        if (stand == null) { throw defekt(datei); }
        return stand;
    }

    @Override public Map<String, Object> laden(File datei) {
        return ladenMitStatus(datei).daten();
    }

    @Override public void speichern(Map<String, Object> daten, File datei) {
        throw new IllegalStateException("Schreibversuch auf eine Migrationsquelle " + datei);
    }

    private static IllegalStateException defekt(File datei) {
        return new IllegalStateException("Migration angehalten. Quelle und Sicherung prüfen, dann erneut starten. Datei " + datei);
    }
}
