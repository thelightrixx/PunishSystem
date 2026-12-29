package de.lightrixx.punish.storage.mysql;

import de.lightrixx.punish.core.OfflineVerzeichnis;
import de.lightrixx.punish.storage.BanRepository;
import de.lightrixx.punish.storage.FreezeRepository;
import de.lightrixx.punish.storage.HistoryRepository;
import de.lightrixx.punish.storage.IoExecutor;
import de.lightrixx.punish.storage.IpBanRepository;
import de.lightrixx.punish.storage.IpMuteRepository;
import de.lightrixx.punish.storage.IpTimeoutRepository;
import de.lightrixx.punish.storage.MuteRepository;
import de.lightrixx.punish.storage.NoteRepository;
import de.lightrixx.punish.storage.Nummernstand;
import de.lightrixx.punish.storage.PlayerCache;
import de.lightrixx.punish.storage.ReportRepository;
import de.lightrixx.punish.storage.SpeicherTransaktion;
import de.lightrixx.punish.storage.TimeoutRepository;
import de.lightrixx.punish.storage.VerpassteBroadcastsRepository;
import de.lightrixx.punish.storage.VerstossRepository;
import de.lightrixx.punish.storage.WarnRepository;
import de.lightrixx.punish.storage.YamlSpeicher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

public final class YamlNachMysqlMigrator {

    private static final Logger LOG = LoggerFactory.getLogger(YamlNachMysqlMigrator.class);

    private YamlNachMysqlMigrator() {
    }

    public static int migrieren(File datenOrdner, File pluginOrdner, YamlSpeicher yaml,
                                IoExecutor io, OfflineVerzeichnis verzeichnis, MysqlVerbindung mysql,
                                int ipRetentionTage) {
        Objects.requireNonNull(datenOrdner, "Der Datenordner darf nicht null sein.");
        Objects.requireNonNull(pluginOrdner, "Der Plugin-Ordner darf nicht null sein.");
        Objects.requireNonNull(yaml, "Der YAML-Speicher darf nicht null sein.");
        Objects.requireNonNull(io, "Der I/O-Executor darf nicht null sein.");
        Objects.requireNonNull(verzeichnis, "Das Offline-Verzeichnis darf nicht null sein.");
        Objects.requireNonNull(mysql, "Die MySQL-Verbindung darf nicht null sein.");
        return SpeicherTransaktion.ausfuehren(io, () -> {
            var staende = Nummernstand.migrationsQuelle(datenOrdner, yaml);
            int anzahl = vorbereiten(datenOrdner, pluginOrdner, new MigrationsQuelle(datenOrdner, yaml),
                    io, verzeichnis, mysql, ipRetentionTage);
            io.ausfuehren(() -> Nummernstand.migrieren(mysql, staende));
            return anzahl;
        });
    }

    private static int vorbereiten(File daten, File plugin, MigrationsQuelle quelle, IoExecutor io,
                                    OfflineVerzeichnis verzeichnis, MysqlVerbindung mysql, int ipRetentionTage) {
        var manifest = new ArrayList<Nachweis>();

        int bansAnzahl = quelle.karte(daten, "bans.yml");
        var bans = new BanRepository(daten, quelle, io);
        bans.laden();
        manifest.add(new Nachweis(MysqlSchema.T_BANS, bansAnzahl, bans.alle(), () -> {
            var ziel = new BanRepository(mysql, io);
            ziel.laden();
            return ziel.alle();
        }, () -> new BanRepository(mysql, io).migrationImport(bans.alle())));

        int ipbansAnzahl = quelle.liste("ipbans.yml", "ip-banns");
        var ipbans = new IpBanRepository(daten, quelle, io);
        ipbans.laden();
        manifest.add(new Nachweis(MysqlSchema.T_IP_BANS, ipbansAnzahl, ipbans.alle(), () -> {
            var ziel = new IpBanRepository(mysql, io);
            ziel.laden();
            return ziel.alle();
        }, () -> new IpBanRepository(mysql, io).migrationImport(ipbans.alle())));

        int mutesAnzahl = quelle.karte(daten, "mutes.yml");
        var mutes = new MuteRepository(daten, quelle, io);
        mutes.laden();
        manifest.add(new Nachweis(MysqlSchema.T_MUTES, mutesAnzahl, mutes.alle(), () -> {
            var ziel = new MuteRepository(mysql, io);
            ziel.laden();
            return ziel.alle();
        }, () -> new MuteRepository(mysql, io).migrationImport(mutes.alle())));

        int ipmutesAnzahl = quelle.liste("ipmutes.yml", "ip-mutes");
        var ipmutes = new IpMuteRepository(daten, quelle, io);
        ipmutes.laden();
        manifest.add(new Nachweis(MysqlSchema.T_IP_MUTES, ipmutesAnzahl, ipmutes.alle(), () -> {
            var ziel = new IpMuteRepository(mysql, io);
            ziel.laden();
            return ziel.alle();
        }, () -> new IpMuteRepository(mysql, io).migrationImport(ipmutes.alle())));

        int timeoutsAnzahl = quelle.karte(daten, "timeouts.yml");
        var timeouts = new TimeoutRepository(daten, quelle, io);
        timeouts.laden();
        manifest.add(new Nachweis(MysqlSchema.T_TIMEOUTS, timeoutsAnzahl, timeouts.alle(), () -> {
            var ziel = new TimeoutRepository(mysql, io);
            ziel.laden();
            return ziel.alle();
        }, () -> new TimeoutRepository(mysql, io).migrationImport(timeouts.alle())));

        int freezesAnzahl = quelle.karte(daten, "freezes.yml");
        var freezes = new FreezeRepository(daten, quelle, io);
        freezes.laden();
        manifest.add(new Nachweis(MysqlSchema.T_FREEZES, freezesAnzahl, freezes.alle(), () -> {
            var ziel = new FreezeRepository(mysql, io);
            ziel.laden();
            return ziel.alle();
        }, () -> new FreezeRepository(mysql, io).migrationImport(freezes.alle())));

        int iptimeoutsAnzahl = quelle.liste("iptimeouts.yml", "ip-timeouts");
        var iptimeouts = new IpTimeoutRepository(daten, quelle, io);
        iptimeouts.laden();
        manifest.add(new Nachweis(MysqlSchema.T_IP_TIMEOUTS, iptimeoutsAnzahl, iptimeouts.alle(), () -> {
            var ziel = new IpTimeoutRepository(mysql, io);
            ziel.laden();
            return ziel.alle();
        }, () -> new IpTimeoutRepository(mysql, io).migrationImport(iptimeouts.alle())));

        int warnsAnzahl = quelle.ordner("warns", "warns");
        var warns = new WarnRepository(daten, quelle, io);
        warns.laden();
        manifest.add(new Nachweis(MysqlSchema.T_WARNS, warnsAnzahl, zeilen(warns.alle()), () -> {
            var ziel = new WarnRepository(mysql, io);
            ziel.laden();
            return zeilen(ziel.alle());
        }, () -> new WarnRepository(mysql, io).migrationImport(warns.alle())));

        int verstoesseAnzahl = quelle.ordner("verstoesse", "verstoesse");
        var verstoesse = new VerstossRepository(daten, quelle, io);
        verstoesse.laden();
        manifest.add(new Nachweis(MysqlSchema.T_VERSTOESSE, verstoesseAnzahl, zeilen(verstoesse.alle()), () -> {
            var ziel = new VerstossRepository(mysql, io);
            ziel.laden();
            return zeilen(ziel.alle());
        }, () -> new VerstossRepository(mysql, io).migrationImport(verstoesse.alle())));

        int notizenAnzahl = quelle.ordner("notizen", "notizen");
        var notizen = new NoteRepository(daten, quelle, io);
        notizen.laden();
        manifest.add(new Nachweis(MysqlSchema.T_NOTIZEN, notizenAnzahl, zeilen(notizen.alle()), () -> {
            var ziel = new NoteRepository(mysql, io);
            ziel.laden();
            return zeilen(ziel.alle());
        }, () -> new NoteRepository(mysql, io).migrationImport(notizen.alle())));

        int reportsAnzahl = quelle.liste("reports.yml", "reports");
        var reports = new ReportRepository(daten, quelle, io);
        reports.laden();
        manifest.add(new Nachweis(MysqlSchema.T_REPORTS, reportsAnzahl, reports.alle(), () -> {
            var ziel = new ReportRepository(mysql, io);
            ziel.laden();
            if (ziel.zaehlerStand() > reports.zaehlerStand()) {
                throw new IllegalStateException("Zähler in MySQL ist neuer als in reports.yml.");
            }
            return ziel.alle();
        }, () -> new ReportRepository(mysql, io).migrationImport(reports.alle(), reports.zaehlerStand())));

        int historyAnzahl = quelle.ordner("history", "eintraege");
        int archivAnzahl = quelle.ordner("history/archive", "eintraege");
        var history = new HistoryRepository(daten, quelle, io);
        history.laden();
        manifest.add(new Nachweis(MysqlSchema.T_HISTORY, historyAnzahl, zeilen(history.alleSchluessel()), () -> {
            var ziel = new HistoryRepository(mysql, io);
            ziel.laden();
            return zeilen(ziel.alleSchluessel());
        }, () -> new HistoryRepository(mysql, io).migrationImport(history.alleSchluessel())));

        var archiv = history.archivEintraege();
        manifest.add(new Nachweis(MysqlSchema.T_HISTORY_ARCHIV, archivAnzahl, zeilen(archiv),
                () -> zeilen(new HistoryRepository(mysql, io).archivEintraege()),
                () -> new HistoryRepository(mysql, io).migrationImportArchiv(archiv)));

        int spielerAnzahl = quelle.karte(plugin, "player_cache.yml");
        var cache = new PlayerCache(plugin, quelle, io, verzeichnis);
        cache.setIpRetentionTage(ipRetentionTage);
        var spieler = cache.ladeFuerMigration();
        var zielCache = new PlayerCache(mysql, io, verzeichnis);
        manifest.add(new Nachweis(MysqlSchema.T_SPIELER, spielerAnzahl, spieler, zielCache::ladeFuerMigration,
                () -> new PlayerCache(mysql, io, verzeichnis).migrationImport(spieler)));
        var ips = cache.migrationsHistorie(spieler);
        manifest.add(new Nachweis(MysqlSchema.T_IP_HISTORIE, ips.size(), ips,
                () -> zielCache.migrationsHistorie(spieler), null));

        var anzahl = quelle.nachrichten();
        var missed = new VerpassteBroadcastsRepository(daten, quelle, io);
        missed.laden();
        var zielMissed = new VerpassteBroadcastsRepository(mysql, io);
        manifest.add(new Nachweis(MysqlSchema.T_MISSED_BROADCASTS, anzahl.eintraege(), missed.momentaufnahme(), () -> {
            zielMissed.laden();
            return zielMissed.momentaufnahme();
        }, () -> new VerpassteBroadcastsRepository(mysql, io)
                .migrationImport(missed.momentaufnahme(), missed.cursorMomentaufnahme())));
        manifest.add(new Nachweis(MysqlSchema.T_MISSED_CURSOR, anzahl.cursor(), missed.cursorMomentaufnahme().entrySet(),
                () -> zielMissed.cursorMomentaufnahme().entrySet(), null));

        // Ein Altstand aus einem abgebrochenen Lauf darf nur identische Teilmengen enthalten.
        for (Nachweis nachweis : manifest) { nachweis.pruefen(mysql, false); }
        int gesamt = 0;
        for (Nachweis nachweis : manifest) {
            if (nachweis.schreiben() != null) {
                int geschrieben = nachweis.schreiben().getAsInt();
                if (geschrieben != nachweis.anzahl()) { throw nachweis.abweichung(); }
                gesamt += geschrieben;
            }
        }
        // Der letzte Schreibauftrag liest über dieselbe Verbindung vor dem gemeinsamen Commit zurück.
        io.ausfuehren(() -> {
            for (Nachweis nachweis : manifest) { nachweis.pruefen(mysql, true); }
            var kontrollReports = new ReportRepository(mysql, io);
            kontrollReports.laden();
            if (kontrollReports.zaehlerStand() != reports.zaehlerStand()) {
                throw new IllegalStateException("Reportzähler nach Import abweichend.");
            }
        });
        SpeicherTransaktion.protokolliereErfolg(LOG, "YAML-Import verifiziert. {} Einträge, {} Cursor und {} IP-Zuordnungen.",
                gesamt, anzahl.cursor(), ips.size());
        return gesamt;
    }

    private static Collection<?> zeilen(Map<?, ? extends List<?>> gruppen) {
        List<Object> zeilen = new ArrayList<>();
        gruppen.forEach((id, liste) -> liste.forEach(wert -> zeilen.add(Map.entry(id, wert))));
        return zeilen;
    }

    private record Nachweis(String tabelle, int anzahl, Collection<?> soll,
                            Supplier<Collection<?>> lesen, IntSupplier schreiben) {
        private void pruefen(MysqlVerbindung mysql, boolean vollstaendig) {
            if (soll.size() != anzahl) { throw abweichung(); }
            long zeilen = 0;
            try (Connection verbindung = mysql.verbindung();
                 Statement statement = verbindung.createStatement();
                 ResultSet daten = statement.executeQuery("SELECT 1 FROM " + tabelle + " FOR UPDATE")) {
                while (daten.next()) { zeilen++; }
            } catch (Exception e) {
                throw new IllegalStateException("Migrationsprüfung für " + tabelle + " fehlgeschlagen.", e);
            }
            Collection<?> ist = lesen.get();
            var erwartet = new HashSet<Object>(soll);
            if (zeilen != ist.size() || (vollstaendig && zeilen != anzahl)
                    || erwartet.size() != anzahl || new HashSet<>(ist).size() != zeilen
                    || !erwartet.containsAll(ist)) {
                throw abweichung();
            }
        }

        private IllegalStateException abweichung() {
            return new IllegalStateException("Migration angehalten. Ungültige, doppelte oder abweichende Einträge für "
                    + tabelle + ". YAML-Quelle, Quarantäne und MySQL-Bestand vor dem Neustart prüfen.");
        }
    }
}
