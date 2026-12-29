package de.lightrixx.punish.storage;

import de.lightrixx.punish.model.HistoryEntry;
import de.lightrixx.punish.model.HistoryType;
import de.lightrixx.punish.storage.mysql.MysqlSchema;
import de.lightrixx.punish.storage.mysql.MysqlVerbindung;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

final class VerlaufMysql {
    private static final Logger LOG = LoggerFactory.getLogger(VerlaufMysql.class);
    private final SqlZugang mysql;

    VerlaufMysql(MysqlVerbindung mysql) {
        this.mysql = mysql::verbindung;
    }

    Map<UUID, List<HistoryEntry>> archivEintraege() {
        Map<UUID, List<HistoryEntry>> archiv = new LinkedHashMap<>();
        try (Connection verbindung = mysql.verbindung();
             Statement statement = verbindung.createStatement();
             ResultSet zeilen = statement.executeQuery(
                     "SELECT id, schluessel, typ, ausfuehrer, ziel, grund, zeitstempel, ablauf,"
                             + " aktiv, scope, herkunft FROM " + MysqlSchema.T_HISTORY_ARCHIV
                             + " ORDER BY schluessel, id")) {
            while (zeilen.next()) {
                String text = zeilen.getString("schluessel");
                UUID schluessel = UUID.fromString(text);
                if (!schluessel.toString().equalsIgnoreCase(text)) {
                    throw new IllegalArgumentException("Ungültige Archiv-UUID: " + text);
                }
                archiv.computeIfAbsent(schluessel, k -> new ArrayList<>()).add(zeileLesen(zeilen));
            }
        } catch (SQLException | IllegalArgumentException e) {
            throw new IllegalStateException("History-Archiv konnte nicht vollständig aus MySQL gelesen werden.", e);
        }
        archiv.replaceAll((schluessel, liste) -> List.copyOf(liste));
        return Map.copyOf(archiv);
    }

    int importiereArchiv(Map<UUID, List<HistoryEntry>> alle) {
        if (alle.isEmpty()) {
            return 0;
        }
        int anzahl = 0;
        try (Connection verbindung = mysql.verbindung();
             PreparedStatement einfuegen = verbindung.prepareStatement(
                     "INSERT IGNORE INTO " + MysqlSchema.T_HISTORY_ARCHIV
                             + " (id, schluessel, typ, ausfuehrer, ziel, grund, zeitstempel,"
                             + " ablauf, aktiv, scope, herkunft, archiviert_am)"
                             + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            long jetzt = System.currentTimeMillis();
            for (Map.Entry<UUID, List<HistoryEntry>> eintrag : alle.entrySet()) {
                if (eintrag.getKey() == null || eintrag.getValue() == null) {
                    continue;
                }
                for (HistoryEntry history : eintrag.getValue()) {
                    if (history == null) {
                        continue;
                    }
                    bindeEintrag(einfuegen, eintrag.getKey(), history);
                    einfuegen.setLong(12, jetzt);
                    einfuegen.addBatch();
                    anzahl++;
                }
            }
            einfuegen.executeBatch();
            return anzahl;
        } catch (SQLException e) {
            LOG.error("YAML-History-Archiv konnte nicht nach MySQL migriert werden ({} Einträge).",
                    anzahl, e);
            throw new IllegalStateException("Migration des History-Archivs fehlgeschlagen.", e);
        }
    }

    record Bestand(Map<UUID, List<HistoryEntry>> eintraege, long maximaleId, int anzahl) { }

    Bestand laden() {
        ConcurrentHashMap<UUID, List<HistoryEntry>> tmp = new ConcurrentHashMap<>();
        long maximaleId = 0L;
        try (Connection verbindung = mysql.verbindung();
             Statement statement = verbindung.createStatement();
             ResultSet ergebnis = statement.executeQuery(
                     "SELECT id, schluessel, typ, ausfuehrer, ziel, grund, zeitstempel, ablauf,"
                             + " aktiv, scope, herkunft FROM " + MysqlSchema.T_HISTORY
                             + " ORDER BY schluessel, id")) {
            while (ergebnis.next()) {
                try {
                    HistoryEntry eintrag = zeileLesen(ergebnis);
                    UUID schluessel = UUID.fromString(ergebnis.getString("schluessel"));
                    tmp.computeIfAbsent(schluessel, k -> new ArrayList<>()).add(eintrag);
                    if (eintrag.id() > maximaleId) {
                        maximaleId = eintrag.id();
                    }
                } catch (IllegalArgumentException e) {
                    LOG.error("Eine History-Zeile ist ungültig und wird übersprungen.", e);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("History konnte nicht aus MySQL geladen werden – Start/Reload verweigert (Fail-Closed, kein leerer Bestand).", e);
        }
        ConcurrentHashMap<UUID, List<HistoryEntry>> fertig = new ConcurrentHashMap<>();
        int gesamt = 0;
        for (Map.Entry<UUID, List<HistoryEntry>> eintrag : tmp.entrySet()) {
            if (!eintrag.getValue().isEmpty()) {
                fertig.put(eintrag.getKey(), List.copyOf(eintrag.getValue()));
                gesamt += eintrag.getValue().size();
            }
        }
        try (var verbindung = mysql.verbindung();
             var sql = verbindung.createStatement();
             var rs = sql.executeQuery("SELECT MAX(id) FROM " + MysqlSchema.T_HISTORY_ARCHIV)) {
            if (rs.next()) { maximaleId = Math.max(maximaleId, rs.getLong(1)); }
        } catch (SQLException e) {
            throw new IllegalStateException("Höchste archivierte Verlaufsnummer konnte nicht gelesen werden.", e);
        }
        return new Bestand(fertig, maximaleId, gesamt);
    }

    void bereinigeIpZeilen(List<HistoryEntry> vorher, boolean loeschen) {
        // Nur bestätigte Ziele ändern. Eine zwischenzeitlich erweiterte Akte bleibt erhalten.
        String sql = (loeschen ? "DELETE FROM " + MysqlSchema.T_HISTORY
                : "UPDATE " + MysqlSchema.T_HISTORY + " SET ziel = 'anonymisiert (DSGVO)'")
                + " WHERE id = ? AND BINARY ziel = BINARY ? AND zeitstempel = ?";
        try (Connection verbindung = mysql.verbindung();
             PreparedStatement aenderung = verbindung.prepareStatement(sql)) {
            for (HistoryEntry eintrag : vorher) {
                aenderung.setLong(1, eintrag.id());
                aenderung.setString(2, eintrag.ziel());
                aenderung.setLong(3, eintrag.zeitstempel());
                aenderung.addBatch();
            }
            int[] anzahl = aenderung.executeBatch();
            if (anzahl.length != vorher.size() || Arrays.stream(anzahl).anyMatch(n -> n != 1)) {
                throw new IllegalStateException("IP-Verlauf hat sich geändert. Bestand neu laden.");
            }
        } catch (SQLException e) {
            throw new IllegalStateException("IP-Verlauf konnte nicht bereinigt werden.", e);
        }
    }

    void fuegeHinzu(UUID schluessel, HistoryEntry neu, Collection<Long> deaktivierteIds) {
        Objects.requireNonNull(schluessel, "Der Schlüssel darf nicht null sein.");
        Objects.requireNonNull(neu, "Der History-Eintrag darf nicht null sein.");
        StrafMysql.schreiben(mysql, "History-Eintrag konnte nicht nach MySQL geschrieben werden.", verbindung -> {
            if (deaktivierteIds != null && !deaktivierteIds.isEmpty()) {
                try (PreparedStatement update = verbindung.prepareStatement(
                        "UPDATE " + MysqlSchema.T_HISTORY + " SET aktiv = 0 WHERE id = ?")) {
                    for (Long id : deaktivierteIds) {
                        if (id == null) {
                            continue;
                        }
                        update.setLong(1, id);
                        update.addBatch();
                    }
                    update.executeBatch();
                }
            }
            try (PreparedStatement einfuegen = verbindung.prepareStatement(
                    "INSERT INTO " + MysqlSchema.T_HISTORY
                            + " (id, schluessel, typ, ausfuehrer, ziel, grund, zeitstempel,"
                            + " ablauf, aktiv, scope, herkunft)"
                            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                bindeEintrag(einfuegen, schluessel, neu);
                einfuegen.executeUpdate();
            }
        });
    }

    void speichereAkte(UUID schluessel, List<HistoryEntry> snapshot) {
        StrafMysql.schreiben(mysql, "History konnte nicht nach MySQL geschrieben werden.", verbindung -> {
            try (PreparedStatement loeschen = verbindung.prepareStatement(
                    "DELETE FROM " + MysqlSchema.T_HISTORY + " WHERE schluessel = ?")) {
                loeschen.setString(1, schluessel.toString());
                loeschen.executeUpdate();
            }
            if (snapshot != null && !snapshot.isEmpty()) {
                try (PreparedStatement einfuegen = verbindung.prepareStatement(
                        "INSERT INTO " + MysqlSchema.T_HISTORY
                                + " (id, schluessel, typ, ausfuehrer, ziel, grund, zeitstempel,"
                                + " ablauf, aktiv, scope, herkunft)"
                                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                    for (HistoryEntry eintrag : snapshot) {
                        if (eintrag == null) {
                            continue;
                        }
                        bindeEintrag(einfuegen, schluessel, eintrag);
                        einfuegen.addBatch();
                    }
                    einfuegen.executeBatch();
                }
            }
        });
    }

    boolean archiviere(UUID schluessel, List<HistoryEntry> snapshot) {
        try {
            StrafMysql.schreiben(mysql, "History-Archivierung fehlgeschlagen.", verbindung -> {
                try (PreparedStatement einfuegen = verbindung.prepareStatement(
                        "INSERT IGNORE INTO " + MysqlSchema.T_HISTORY_ARCHIV
                                + " (id, schluessel, typ, ausfuehrer, ziel, grund, zeitstempel,"
                                + " ablauf, aktiv, scope, herkunft, archiviert_am)"
                                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                    long jetzt = System.currentTimeMillis();
                    for (HistoryEntry eintrag : snapshot) {
                        if (eintrag == null) {
                            continue;
                        }
                        bindeEintrag(einfuegen, schluessel, eintrag);
                        einfuegen.setLong(12, jetzt);
                        einfuegen.addBatch();
                    }
                    einfuegen.executeBatch();
                }
                try (PreparedStatement loeschen = verbindung.prepareStatement(
                        "DELETE FROM " + MysqlSchema.T_HISTORY + " WHERE id = ?")) {
                    for (HistoryEntry eintrag : snapshot) {
                        if (eintrag == null) {
                            continue;
                        }
                        loeschen.setLong(1, eintrag.id());
                        loeschen.addBatch();
                    }
                    loeschen.executeBatch();
                }
            });
            return true;
        } catch (IllegalStateException e) {
            LOG.warn("History-Archivierung für {} nach MySQL fehlgeschlagen ({} Einträge).",
                    schluessel, snapshot.size(), e);
            return false;
        }
    }

    private static HistoryEntry zeileLesen(ResultSet ergebnis) throws SQLException {
        HistoryType typ;
        try {
            typ = HistoryType.valueOf(Objects.toString(ergebnis.getString("typ"), ""));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unbekannter History-Typ.", e);
        }
        Object ablaufRoh = ergebnis.getObject("ablauf");
        Long ablauf = ablaufRoh instanceof Number zahl ? zahl.longValue() : null;
        return new HistoryEntry(ergebnis.getLong("id"),
                typ,
                ergebnis.getString("ausfuehrer"),
                ergebnis.getString("ziel"),
                ergebnis.getString("grund"),
                ergebnis.getLong("zeitstempel"),
                ablauf,
                ergebnis.getBoolean("aktiv"),
                ergebnis.getString("scope"),
                ergebnis.getString("herkunft"));
    }

    private static void bindeEintrag(PreparedStatement einfuegen, UUID schluessel, HistoryEntry eintrag)
            throws SQLException {
        einfuegen.setLong(1, eintrag.id());
        einfuegen.setString(2, schluessel.toString());
        einfuegen.setString(3, eintrag.typ().name());
        einfuegen.setString(4, eintrag.ausfuehrer());
        einfuegen.setString(5, eintrag.ziel());
        einfuegen.setString(6, eintrag.grund());
        einfuegen.setLong(7, eintrag.zeitstempel());
        if (eintrag.ablauf() == null) {
            einfuegen.setNull(8, Types.BIGINT);
        } else {
            einfuegen.setLong(8, eintrag.ablauf());
        }
        einfuegen.setBoolean(9, eintrag.aktiv());
        einfuegen.setString(10, eintrag.scope());
        einfuegen.setString(11, eintrag.herkunft());
    }
}
