package de.lightrixx.punish.storage;

import de.lightrixx.punish.storage.mysql.MysqlSchema;
import de.lightrixx.punish.storage.mysql.MysqlVerbindung;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Der Höchststand überlebt auch die Löschung der letzten Zeile einer Liste. */
public final class Nummernstand {

    private final Map<String, Long> reserviert = new HashMap<>();
    private final File daten;
    private final YamlSpeicher yaml;
    private final MysqlVerbindung mysql;
    private final IoExecutor io;

    Nummernstand(File daten, YamlSpeicher yaml, MysqlVerbindung mysql, IoExecutor io) {
        this.daten = daten;
        this.yaml = yaml;
        this.mysql = mysql;
        this.io = io;
    }

    static long groessteRohnummer(Iterable<?> werte, String feld, long grenze) {
        long maximum = 0;
        for (Object wert : werte) {
            if (!(wert instanceof Map<?, ?> karte)) { continue; }
            Object nummer = karte.get(feld);
            if (nummer == null) { continue; }
            String text = nummer.toString().trim();
            if (!text.matches("[+]?[0-9]{1,19}")) { continue; }
            var zahl = new java.math.BigInteger(text);
            if (zahl.compareTo(java.math.BigInteger.valueOf(grenze)) <= 0) {
                maximum = Math.max(maximum, zahl.longValueExact());
            }
        }
        return maximum;
    }

    int naechste(String bereich, UUID spieler, long minimum) {
        return Math.toIntExact(aktualisieren(bereich + "-" + spieler, minimum, true));
    }

    void erhalte(String bereich, UUID spieler, long minimum) {
        if (minimum > 0) { aktualisieren(bereich + "-" + spieler, minimum, false); }
    }

    long historie(long minimum, boolean erhoehen) {
        return aktualisieren("history", minimum, erhoehen);
    }

    private long aktualisieren(String name, long minimum, boolean erhoehen) {
        if (mysql != null) { return sql(mysql, name, minimum, erhoehen); }
        File datei = new File(new File(daten, "nummern"), name + ".yml");
        long bisher = reserviert.computeIfAbsent(name, key -> lesen(datei, yaml));
        long neu = Math.addExact(Math.max(minimum, bisher), erhoehen ? 1 : 0);
        // Auch beim nächsten Versuch nach einem Rollback den reservierten Wert sichern.
        reserviert.put(name, neu);
        io.ausfuehrenMitSchluessel(datei.getPath(), () -> yaml.speichern(Map.of("stand", neu), datei));
        return neu;
    }

    private static long lesen(File datei, YamlSpeicher yaml) {
        if (Files.notExists(datei.toPath(), LinkOption.NOFOLLOW_LINKS)) { return 0; }
        if (!Files.isRegularFile(datei.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalStateException("Ungültige Zählerdatei " + datei);
        }
        var status = yaml.ladenOhneWiederherstellung(datei);
        Object wert = status.daten().get("stand");
        if (status.fehler() || !status.dateiVorhanden() || !(wert instanceof Integer || wert instanceof Long)
                || ((Number) wert).longValue() < 0) {
            throw new IllegalStateException("Nummernstand unlesbar. Sicherung prüfen: " + datei);
        }
        return ((Number) wert).longValue();
    }

    private static long sql(MysqlVerbindung mysql, String name, long minimum, boolean erhoehen) {
        String key = "nr." + name;
        if (!SpeicherTransaktion.istAktiv()) {
            throw new IllegalStateException("Nummernvergabe außerhalb der Speicheraktion.");
        }
        // Das UPSERT sperrt auch eine gerade erst angelegte Zählerzeile bis zum Commit.
        try (var verbindung = mysql.verbindung();
             var anlegen = verbindung.prepareStatement("INSERT INTO " + MysqlSchema.T_META
                     + " (schluessel,wert) VALUES (?, '0') ON DUPLICATE KEY UPDATE schluessel=schluessel");
             var lesen = verbindung.prepareStatement("SELECT wert FROM " + MysqlSchema.T_META
                     + " WHERE schluessel=? FOR UPDATE")) {
            anlegen.setString(1, key);
            anlegen.executeUpdate();
            lesen.setString(1, key);
            long bisher;
            try (var rs = lesen.executeQuery()) {
                if (!rs.next()) { throw new IllegalStateException("Nummernstand fehlt."); }
                bisher = Long.parseLong(rs.getString(1));
            }
            if (bisher < 0) { throw new IllegalStateException("Negativer Nummernstand."); }
            long neu = Math.addExact(Math.max(minimum, bisher), erhoehen ? 1 : 0);
            if (neu != bisher) { MysqlSchema.metaSchreiben(verbindung, key, Long.toString(neu)); }
            return neu;
        } catch (Exception e) {
            throw new IllegalStateException("MySQL-Nummernstand konnte nicht gesichert werden für " + name, e);
        }
    }

    public static Map<String, Long> migrationsQuelle(File daten, YamlSpeicher yaml) {
        File ordner = new File(daten, "nummern");
        if (Files.notExists(ordner.toPath(), LinkOption.NOFOLLOW_LINKS)) { return Map.of(); }
        File[] dateien = ordner.listFiles((dir, name) -> name.endsWith(".yml"));
        if (dateien == null || !Files.isDirectory(ordner.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalStateException("Zählerverzeichnis unlesbar.");
        }
        Map<String, Long> staende = new HashMap<>();
        for (File datei : dateien) {
            String name = datei.getName().substring(0, datei.getName().length() - 4);
            if (!name.equals("history") && !name.matches("(warns|verstoesse|notizen)-[0-9a-f-]{36}")) {
                throw new IllegalStateException("Unbekannte Zählerdatei " + datei);
            }
            staende.put(name, lesen(datei, yaml));
        }
        return Map.copyOf(staende);
    }

    public static void migrieren(MysqlVerbindung mysql, Map<String, Long> staende) {
        staende.forEach((name, stand) -> {
            if (sql(mysql, name, stand, false) != stand) {
                throw new IllegalStateException("Neuerer SQL-Nummernstand für " + name);
            }
        });
    }
}
