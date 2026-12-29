package de.lightrixx.punish.storage;

import de.lightrixx.punish.model.CachedPlayer;
import de.lightrixx.punish.storage.PlayerCache.IpHistorienEintrag;
import de.lightrixx.punish.storage.mysql.MysqlSchema;
import de.lightrixx.punish.storage.mysql.MysqlVerbindung;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** SQL-Zugriffe auf Spieler und ihre IP-Historie, einschließlich der Prüfung vor einer Löschung. */
final class SpielerMysql {
    private static final Logger LOG = LoggerFactory.getLogger(SpielerMysql.class);
    private final SqlZugang mysql;

    SpielerMysql(MysqlVerbindung mysql) {
        this.mysql = mysql::verbindung;
    }

    Map<UUID, CachedPlayer> ladeSpieler() {
        Map<UUID, CachedPlayer> tmpCache = new HashMap<>();
        try (Connection verbindung = mysql.verbindung();
             Statement statement = verbindung.createStatement();
             ResultSet ergebnis = statement.executeQuery(
                     "SELECT uuid, name, letzte_ip, zuletzt_gesehen FROM " + MysqlSchema.T_SPIELER)) {
            while (ergebnis.next()) {
                try {
                    UUID uuid = UUID.fromString(ergebnis.getString("uuid"));
                    String name = ergebnis.getString("name");
                    String letzteIp = ergebnis.getString("letzte_ip");
                    if (letzteIp == null || letzteIp.isBlank()) {
                        letzteIp = "unbekannt";
                    }
                    long zuletztGesehen = ergebnis.getLong("zuletzt_gesehen");
                    if (zuletztGesehen <= 0) {
                        zuletztGesehen = 1L;
                    }
                    CachedPlayer spieler = new CachedPlayer(uuid, name, letzteIp, zuletztGesehen);
                    tmpCache.put(uuid, spieler);
                } catch (IllegalArgumentException e) {
                    LOG.error("Eine PlayerCache-Zeile ist ungültig und wird übersprungen.", e);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("PlayerCache konnte nicht aus MySQL geladen werden – "
                    + "Start/Reload verweigert (Fail-Closed, kein leerer Bestand).", e);
        }
        return tmpCache;
    }

    Map<String, ConcurrentHashMap<UUID, IpHistorienEintrag>> ladeHistorie() {
        ConcurrentHashMap<String, ConcurrentHashMap<UUID, IpHistorienEintrag>> tmpHistorie =
                new ConcurrentHashMap<>();
        try (Connection verbindung = mysql.verbindung();
             Statement statement = verbindung.createStatement();
             ResultSet ergebnis = statement.executeQuery(
                     "SELECT ip, uuid, name, zuletzt_gesehen FROM " + MysqlSchema.T_IP_HISTORIE)) {
            while (ergebnis.next()) {
                try {
                    String ip = ergebnis.getString("ip");
                    UUID uuid = UUID.fromString(ergebnis.getString("uuid"));
                    String name = ergebnis.getString("name");
                    long zuletztGesehen = ergebnis.getLong("zuletzt_gesehen");
                    IpHistorienEintrag eintrag = new IpHistorienEintrag(ip, uuid, name, zuletztGesehen);
                    String kanonisch = PlayerCache.kanonischeIpAus(eintrag.ip());
                    if (kanonisch == null) {
                        continue;
                    }
                    tmpHistorie.computeIfAbsent(kanonisch, k -> new ConcurrentHashMap<>())
                            .merge(uuid, eintrag, (alt, neu) ->
                                    alt.zuletztGesehen() >= neu.zuletztGesehen() ? alt : neu);
                } catch (IllegalArgumentException e) {
                    LOG.error("Eine IP-Historien-Zeile ist ungültig und wird übersprungen.", e);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("IP-Historie konnte nicht aus MySQL geladen werden – "
                    + "Start/Reload verweigert (Fail-Closed, kein leerer Bestand).", e);
        }
        return tmpHistorie;
    }

    void loescheAbgelaufeneKontakte(long grenze) {
        try (Connection verbindung = mysql.verbindung();
             PreparedStatement loeschen = verbindung.prepareStatement(
                     "DELETE FROM " + MysqlSchema.T_IP_HISTORIE + " WHERE zuletzt_gesehen < ?")) {
            loeschen.setLong(1, grenze);
            loeschen.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Abgelaufene IP-Historie konnte nicht aus MySQL entfernt werden.", e);
        }
    }

    void loescheHistorie(String kanonisch) {
        try (Connection verbindung = mysql.verbindung();
             PreparedStatement loeschen = verbindung.prepareStatement(
                     "DELETE FROM " + MysqlSchema.T_IP_HISTORIE + " WHERE ip = ?")) {
            var varianten = new LinkedHashSet<String>();
            varianten.add(kanonisch);
            if (kanonisch.contains(":")) {
                try (var lesen = verbindung.prepareStatement(
                        "SELECT DISTINCT ip FROM " + MysqlSchema.T_IP_HISTORIE + " WHERE ip LIKE '%:%'");
                     var rs = lesen.executeQuery()) {
                    while (rs.next()) {
                        String roh = rs.getString(1);
                        if (kanonisch.equals(PlayerCache.kanonischeIpAus(roh))) { varianten.add(roh); }
                    }
                }
            }
            for (String variante : varianten) {
                loeschen.setString(1, variante);
                loeschen.executeUpdate();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("IP-Historie konnte nicht gelöscht werden: " + kanonisch, e);
        }
    }

    void pruefeIpKontakte(String ip, Map<UUID, IpHistorienEintrag> erwartet) {
        // Ältere SQL-Zeitpunkte sind bei gedrosselten Wiederholungen desselben Kontakts möglich.
        String bedingung = ip.contains(":") ? "ip LIKE '%:%'" : "ip = ?";
        try (var verbindung = mysql.verbindung();
             var lesen = verbindung.prepareStatement("SELECT ip, uuid, zuletzt_gesehen FROM "
                     + MysqlSchema.T_IP_HISTORIE + " WHERE " + bedingung + " FOR UPDATE")) {
            if (!ip.contains(":")) { lesen.setString(1, ip); }
            try (var zeilen = lesen.executeQuery()) {
                while (zeilen.next()) {
                    if (!ip.equals(PlayerCache.kanonischeIpAus(zeilen.getString(1)))) { continue; }
                    var alt = erwartet.get(UUID.fromString(zeilen.getString(2)));
                    if (alt == null || alt.zuletztGesehen() < zeilen.getLong(3)) {
                        throw new IllegalStateException("IP-Kontakte haben sich geändert. Bestand neu laden.");
                    }
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("IP-Kontakte konnten nicht überprüft werden.", e);
        }
    }

    void anonymisiereKontakt(CachedPlayer erwartet) {
        try (var verbindung = mysql.verbindung();
             var update = verbindung.prepareStatement("UPDATE " + MysqlSchema.T_SPIELER
                     + " SET letzte_ip = 'unbekannt' WHERE uuid = ? AND letzte_ip = ? AND zuletzt_gesehen <= ?")) {
            update.setString(1, erwartet.uuid().toString());
            update.setString(2, erwartet.letzteIp());
            update.setLong(3, erwartet.zuletztGesehen());
            if (update.executeUpdate() != 1) {
                throw new IllegalStateException("Spielerkontakt hat sich geändert. Bestand neu laden.");
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Spielerkontakt konnte nicht anonymisiert werden.", e);
        }
    }

    void stelleIpHistorieWiederHer(String ip, Map<UUID, IpHistorienEintrag> vorher) {
        StrafMysql.schreiben(mysql, "IP-Historien-Rollback fehlgeschlagen: " + ip, verbindung -> {
            try (PreparedStatement loeschen = verbindung.prepareStatement(
                    "DELETE FROM " + MysqlSchema.T_IP_HISTORIE + " WHERE ip = ?")) {
                loeschen.setString(1, ip);
                loeschen.executeUpdate();
            }
            if (vorher != null) {
                for (IpHistorienEintrag eintrag : vorher.values()) { schreibeIpHistorie(verbindung, eintrag.alsSpieler()); }
            }
        });
    }

    void speichereSpieler(CachedPlayer spieler, List<UUID> opfer) {
        StrafMysql.schreiben(mysql, "PlayerCache-Schreibvorgang fehlgeschlagen: " + spieler.uuid(), verbindung -> {
            if (opfer != null && !opfer.isEmpty()) {
                try (PreparedStatement loeschen = verbindung.prepareStatement(
                        "DELETE FROM " + MysqlSchema.T_SPIELER + " WHERE uuid = ?")) {
                    for (UUID uuid : opfer) {
                        if (uuid == null || uuid.equals(spieler.uuid())) {
                            continue;
                        }
                        loeschen.setString(1, uuid.toString());
                        loeschen.addBatch();
                    }
                    loeschen.executeBatch();
                }
            }
            try (PreparedStatement upsert = verbindung.prepareStatement(
                    "INSERT INTO " + MysqlSchema.T_SPIELER
                            + " (uuid, name, letzte_ip, zuletzt_gesehen) VALUES (?, ?, ?, ?)"
                            + " ON DUPLICATE KEY UPDATE name = IF(zuletzt_gesehen <= VALUES(zuletzt_gesehen), VALUES(name), name),"
                            + " letzte_ip = IF(zuletzt_gesehen <= VALUES(zuletzt_gesehen), VALUES(letzte_ip), letzte_ip),"
                            + " zuletzt_gesehen = GREATEST(zuletzt_gesehen, VALUES(zuletzt_gesehen))")) {
                upsert.setString(1, spieler.uuid().toString());
                upsert.setString(2, spieler.name());
                upsert.setString(3, spieler.letzteIp());
                upsert.setLong(4, spieler.zuletztGesehen());
                upsert.executeUpdate();
            }
            schreibeIpHistorie(verbindung, spieler);
        });
    }

    private void schreibeIpHistorie(Connection verbindung, CachedPlayer spieler) throws SQLException {
        String kanonisch = PlayerCache.kanonischeIpAus(spieler.letzteIp());
        if (kanonisch == null) {
            return;
        }
        try (PreparedStatement upsert = verbindung.prepareStatement(
                "INSERT INTO " + MysqlSchema.T_IP_HISTORIE
                        + " (ip, uuid, name, zuletzt_gesehen) VALUES (?, ?, ?, ?)"
                        + " ON DUPLICATE KEY UPDATE name = VALUES(name),"
                        + " zuletzt_gesehen = GREATEST(zuletzt_gesehen, VALUES(zuletzt_gesehen))")) {
            upsert.setString(1, kanonisch);
            upsert.setString(2, spieler.uuid().toString());
            upsert.setString(3, spieler.name());
            upsert.setLong(4, spieler.zuletztGesehen());
            upsert.executeUpdate();
        }
    }

    void speichereAlle(List<CachedPlayer> snapshot) {
        try (Connection verbindung = mysql.verbindung();
             PreparedStatement upsert = verbindung.prepareStatement(
                     "INSERT INTO " + MysqlSchema.T_SPIELER
                             + " (uuid, name, letzte_ip, zuletzt_gesehen) VALUES (?, ?, ?, ?)"
                             + " ON DUPLICATE KEY UPDATE name = VALUES(name),"
                             + " letzte_ip = VALUES(letzte_ip), zuletzt_gesehen = VALUES(zuletzt_gesehen)");
             PreparedStatement historie = verbindung.prepareStatement(
                     "INSERT INTO " + MysqlSchema.T_IP_HISTORIE
                             + " (ip, uuid, name, zuletzt_gesehen) VALUES (?, ?, ?, ?)"
                             + " ON DUPLICATE KEY UPDATE name = VALUES(name),"
                             + " zuletzt_gesehen = GREATEST(zuletzt_gesehen, VALUES(zuletzt_gesehen))")) {
            for (CachedPlayer spieler : snapshot) {
                if (spieler == null) {
                    continue;
                }
                upsert.setString(1, spieler.uuid().toString());
                upsert.setString(2, spieler.name());
                upsert.setString(3, spieler.letzteIp());
                upsert.setLong(4, spieler.zuletztGesehen());
                upsert.addBatch();
                String kanonisch = PlayerCache.kanonischeIpAus(spieler.letzteIp());
                if (kanonisch != null) {
                    historie.setString(1, kanonisch);
                    historie.setString(2, spieler.uuid().toString());
                    historie.setString(3, spieler.name());
                    historie.setLong(4, spieler.zuletztGesehen());
                    historie.addBatch();
                }
            }
            upsert.executeBatch();
            historie.executeBatch();
        } catch (SQLException e) {
            LOG.error("PlayerCache konnte nicht nach MySQL geschrieben werden ({} Einträge).",
                    snapshot.size(), e);
            throw new IllegalStateException("PlayerCache-Batchschreibvorgang fehlgeschlagen ("
                    + snapshot.size() + " Einträge).", e);
        }
    }
}
