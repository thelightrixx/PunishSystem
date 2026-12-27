package de.lightrixx.punish.velocity;

import de.lightrixx.punish.storage.Karten;
import de.lightrixx.punish.storage.mysql.MysqlKonfiguration;
import de.lightrixx.punish.storage.mysql.SpeicherTyp;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Locale;
import java.util.Map;

final class SpeicherEinstellungen {

    private static final Logger LOG = LoggerFactory.getLogger(SpeicherEinstellungen.class);

    private SpeicherEinstellungen() {
    }

    static boolean gueltigerTyp(Object roh) {
        if (!(roh instanceof String text) || text.isBlank()) { return false; }
        try {
            SpeicherTyp.ausWertStrikt(text);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    static SpeicherTyp typ(Map<String, Object> speicher) {
        Object roh = speicher.get("typ");
        if (roh == null) {
            return SpeicherTyp.MYSQL;
        }
        if (!(roh instanceof String text)) {
            LOG.warn("speicher.typ ist kein Text (Wert: '{}'), nutze mysql.", roh);
            return SpeicherTyp.MYSQL;
        }
        SpeicherTyp typ;
        try {
            typ = SpeicherTyp.ausWertStrikt(text);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("speicher.typ ist ungültig: '" + text + "'", e);
        }
        if (typ != SpeicherTyp.MYSQL) {
            LOG.warn("speicher.typ=yaml ist veraltet. Verwende für Netzwerke MySQL.");
        }
        return typ;
    }

    static boolean migration(Map<String, Object> speicher) {
        Object roh = speicher.get("migration-beim-start");
        if (roh == null) {
            return true;
        }
        if (roh instanceof Boolean bool) {
            return bool;
        }
        String text = String.valueOf(roh).trim().toLowerCase(Locale.ROOT);
        if (List.of("true", "yes", "on", "1").contains(text)) {
            return true;
        }
        if (List.of("false", "no", "off", "0").contains(text)) {
            return false;
        }
        // Ein unbekannter Wert startet keine Migration; das entspricht dem bisherigen
        // Verhalten und verhindert einen unbeabsichtigten YAML-Import.
        LOG.warn("speicher.migration-beim-start ist kein gültiger Boolean (Wert: '{}'), nutze false.", roh);
        return false;
    }

    static MysqlKonfiguration mysql(Map<String, Object> speicher) {
        Map<String, Object> unter = Karten.abschnitt(speicher, "mysql");
        if (unter == null) {
            unter = Map.of();
        }
        String host = Karten.text(unter, "host", "127.0.0.1");
        long port = Karten.zahl(unter, "port", 3306L);
        String datenbank = Karten.text(unter, "datenbank", "punishsystem");
        String benutzer = Karten.text(unter, "benutzer", "punish");
        Object passwortRoh = unter.get("passwort");
        String passwort = passwortRoh == null ? "" : String.valueOf(passwortRoh);
        Object sslRoh = unter.get("use-ssl");
        if (sslRoh != null && !(sslRoh instanceof Boolean)) {
            LOG.warn("speicher.mysql.use-ssl ist kein Boolean (Wert: '{}'), werte als Text aus.", sslRoh);
        }
        boolean useSsl = sslRoh != null && Karten.wahr(unter, "use-ssl", false);
        long poolMax = Karten.zahl(unter, "pool-max", 10L);
        try {
            return new MysqlKonfiguration(host, Math.toIntExact(port), datenbank, benutzer, passwort, useSsl,
                    Math.toIntExact(poolMax));
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("speicher.mysql.port oder pool-max ist außerhalb des Integer-Bereichs.", e);
        } catch (IllegalArgumentException e) {
            LOG.error("speicher.mysql ist ungültig: {}", e.getMessage());
            throw e;
        }
    }
}
