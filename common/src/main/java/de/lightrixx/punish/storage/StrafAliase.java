package de.lightrixx.punish.storage;

import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.storage.mysql.MysqlVerbindung;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Beibehaltung der physischen Primärschlüssel älterer SQL-Bestände ohne Umschreiben beim Laden. */
final class StrafAliase {

    private record Schluessel(String ziel, String scope) { }

    private final Map<Schluessel, Schluessel> alt = new HashMap<>();

    void merke(String ziel, String scope, String rohZiel, String rohScope) {
        var normiert = new Schluessel(ziel, scope);
        var original = new Schluessel(rohZiel, rohScope);
        if (!normiert.equals(original)) { alt.put(normiert, original); }
    }

    void binde(PreparedStatement sql, String ziel, String scope) throws SQLException {
        var key = new Schluessel(ziel, scope);
        var physisch = alt.getOrDefault(key, key);
        sql.setString(1, physisch.ziel());
        sql.setString(2, physisch.scope());
    }

    @FunctionalInterface
    interface Leser<T> {
        T lesen(ResultSet zeile) throws SQLException;
    }

    // Der Aufruf wird unmittelbar vor der Änderung in derselben SQL-Transaktion ausgeführt.
    // FOR UPDATE liest die aktuelle Zeile, auch wenn schon eine ältere Lesesicht besteht.
    <T> void pruefeRevision(MysqlVerbindung mysql, String tabelle, String spalte, String ziel, String scope,
                            T erwartet, Leser<T> leser) {
        if (SpeicherTransaktion.mysql() == null) {
            throw new IllegalStateException("Revisionsprüfung benötigt eine gemeinsame Speicheraktion.");
        }
        String sql = "SELECT * FROM " + tabelle + " WHERE " + spalte + " = ? AND scope = ? FOR UPDATE";
        try (var verbindung = mysql.verbindung(); var abfrage = verbindung.prepareStatement(sql)) {
            binde(abfrage, ziel, scope);
            try (var zeilen = abfrage.executeQuery()) {
                T vorhanden = zeilen.next() ? leser.lesen(zeilen) : null;
                if (!Objects.equals(erwartet, vorhanden)) {
                    throw new IllegalStateException("Strafe wurde zwischenzeitlich geändert. Bestand neu laden.");
                }
            }
        } catch (IllegalStateException konflikt) {
            throw konflikt;
        } catch (SQLException | IllegalArgumentException fehler) {
            throw new IllegalStateException("Revisionsprüfung in " + tabelle + " fehlgeschlagen.", fehler);
        }
    }

    static ServerScope scope(String roh) {
        if (roh == null) { return ServerScope.unbekannt(); }
        var ergebnis = ServerScope.ausSpeicherwert(roh);
        if (ergebnis.typ() == ServerScope.Typ.UNBEKANNT
                && !ServerScope.UNBEKANNT_WERT.equalsIgnoreCase(roh.trim())) {
            throw new IllegalArgumentException("Ungültiger expliziter Server-Scope.");
        }
        return ergebnis;
    }
}
