package de.lightrixx.punish.storage;

import de.lightrixx.punish.model.IpStrafSchluessel;
import de.lightrixx.punish.model.StrafSchluessel;
import de.lightrixx.punish.storage.mysql.MysqlVerbindung;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

final class StrafMysql {
    private StrafMysql() {
    }

    record Bestand<K, T>(Map<K, T> eintraege, StrafAliase aliase) { }

    static <T> Bestand<StrafSchluessel, T> spieler(MysqlVerbindung mysql, String sql, String art,
                                                  StrafAliase.Leser<T> leser, Function<T, StrafSchluessel> ziel) {
        return laden(mysql, sql, art, leser, ziel, "uuid", key -> key.uuid().toString(), StrafSchluessel::scope);
    }

    static <T> Bestand<IpStrafSchluessel, T> ips(MysqlVerbindung mysql, String sql, String art,
                                                StrafAliase.Leser<T> leser, Function<T, IpStrafSchluessel> ziel) {
        return laden(mysql, sql, art, leser, ziel, "ip", IpStrafSchluessel::ip, IpStrafSchluessel::scope);
    }

    // Der vollständige Bestand und die physischen Schlüssel dürfen nur gemeinsam übernommen werden.
    private static <K, T> Bestand<K, T> laden(MysqlVerbindung mysql, String sql, String art,
                                              StrafAliase.Leser<T> leser, Function<T, K> ziel, String spalte,
                                              Function<K, String> id, Function<K, String> scope) {
        var eintraege = new ConcurrentHashMap<K, T>();
        var aliase = new StrafAliase();
        try (var verbindung = mysql.verbindung();
             var statement = verbindung.createStatement();
             var ergebnis = statement.executeQuery(sql)) {
            while (ergebnis.next()) {
                T strafe = leser.lesen(ergebnis);
                K key = ziel.apply(strafe);
                if (eintraege.putIfAbsent(key, strafe) != null) {
                    throw new IllegalStateException("Mehrere SQL-Zeilen für denselben Strafschlüssel. Altbestand prüfen.");
                }
                aliase.merke(id.apply(key), scope.apply(key), ergebnis.getString(spalte), ergebnis.getString("scope"));
            }
            return new Bestand<>(eintraege, aliase);
        } catch (SQLException | RuntimeException e) {
            throw new IllegalStateException(art + " konnten nicht aus MySQL geladen werden – "
                    + "Start/Reload verweigert (Fail-Closed, kein leerer Bestand).", e);
        }
    }

    static void loescheSpieler(MysqlVerbindung mysql, String tabelle, StrafAliase aliase,
                               Collection<StrafSchluessel> schluessel) {
        loesche(mysql, tabelle, aliase, schluessel, "uuid", key -> key.uuid().toString(), StrafSchluessel::scope);
    }

    static void loescheIps(MysqlVerbindung mysql, String tabelle, StrafAliase aliase,
                           Collection<IpStrafSchluessel> schluessel) {
        loesche(mysql, tabelle, aliase, schluessel, "ip", IpStrafSchluessel::ip, IpStrafSchluessel::scope);
    }

    private static <K> void loesche(MysqlVerbindung mysql, String tabelle, StrafAliase aliase,
                                    Collection<K> schluessel, String spalte,
                                    Function<K, String> id, Function<K, String> scope) {
        if (schluessel == null || schluessel.isEmpty()) { return; }
        schreiben(mysql, "Batch-Löschung in " + tabelle + " fehlgeschlagen.", verbindung -> {
            String sql = "DELETE FROM " + tabelle + " WHERE " + spalte + " = ? AND scope = ?";
            try (var loeschen = verbindung.prepareStatement(sql)) {
                for (K key : schluessel) {
                    if (key == null) { continue; }
                    aliase.binde(loeschen, id.apply(key), scope.apply(key));
                    loeschen.addBatch();
                }
                loeschen.executeBatch();
            }
        });
    }

    @FunctionalInterface
    interface Schreibauftrag {
        void ausfuehren(Connection verbindung) throws SQLException;
    }

    static void schreiben(MysqlVerbindung mysql, String meldung, Schreibauftrag auftrag) {
        // Bei einer Gesamtaktion steuert MysqlTransaktion Commit und Freigabe. Bei Einzelaufträgen
        // setzt der Pool die Verbindung beim Schließen zurück. Nach fehlgeschlagenem Rollback
        // könnte ein manuelles Umschalten auf AutoCommit unvollständige Änderungen bestätigen.
        try (Connection verbindung = mysql.verbindung()) {
            verbindung.setAutoCommit(false);
            try {
                auftrag.ausfuehren(verbindung);
                verbindung.commit();
            } catch (SQLException | RuntimeException | Error fehler) {
                try {
                    verbindung.rollback();
                } catch (SQLException rollbackFehler) {
                    fehler.addSuppressed(rollbackFehler);
                }
                throw fehler;
            }
        } catch (SQLException | RuntimeException fehler) {
            throw new IllegalStateException(meldung, fehler);
        }
    }
}
