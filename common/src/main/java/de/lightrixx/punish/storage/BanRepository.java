package de.lightrixx.punish.storage;

import de.lightrixx.punish.model.BanRecord;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.model.StrafSchluessel;
import de.lightrixx.punish.storage.mysql.MysqlSchema;
import de.lightrixx.punish.storage.mysql.MysqlVerbindung;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

public final class BanRepository {

    public enum BannPersistenz {
        ERFOLG, BEREITS_GEBANNT, FEHLER
    }

    private static final Logger LOG = LoggerFactory.getLogger(BanRepository.class);
    private static final String DATEI_NAME = "bans.yml";
    private static final String SCHLUESSEL_SPIELER_NAME = "spieler-name";
    private static final String SCHLUESSEL_GRUND = "grund";
    private static final String SCHLUESSEL_AUSFUEHRER = "ausfuehrer";
    private static final String SCHLUESSEL_ERSTELLT_AM = "erstellt-am";
    private static final String SCHLUESSEL_ABLAUF_AM = "ablauf-am";
    private static final String SCHLUESSEL_AUTO_BANN = "auto-bann";
    private static final String SCHLUESSEL_SCOPE = "scope";
    private static final String MYSQL_BANN_LESEN = "SELECT uuid, scope, spieler_name, grund, ausfuehrer,"
            + " erstellt_am, ablauf_am, auto_bann FROM " + MysqlSchema.T_BANS;
    private static final String MYSQL_BANN_LOESCHEN = "DELETE FROM " + MysqlSchema.T_BANS
            + " WHERE uuid = ? AND scope = ?";
    private static final String MYSQL_BANN_REVISION_LOESCHEN = MYSQL_BANN_LOESCHEN
            + " AND BINARY spieler_name = BINARY ? AND BINARY grund = BINARY ?"
            + " AND BINARY ausfuehrer = BINARY ? AND erstellt_am = ? AND ablauf_am <=> ? AND auto_bann = ?";
    private static final String MYSQL_BANN_INSERT = "INSERT INTO " + MysqlSchema.T_BANS
            + " (uuid, scope, spieler_name, grund, ausfuehrer, erstellt_am, ablauf_am, auto_bann)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String MYSQL_BANN_UPSERT = MYSQL_BANN_INSERT
            + " ON DUPLICATE KEY UPDATE spieler_name = VALUES(spieler_name),"
            + " grund = VALUES(grund), ausfuehrer = VALUES(ausfuehrer),"
            + " erstellt_am = VALUES(erstellt_am), ablauf_am = VALUES(ablauf_am),"
            + " auto_bann = VALUES(auto_bann)";

    private volatile Map<StrafSchluessel, BanRecord> banns = new ConcurrentHashMap<>();

    private volatile ConcurrentHashMap<String, Object> rohQuarantaene = new ConcurrentHashMap<>();
    private final File datei;
    private final YamlSpeicher yamlSpeicher;
    private final IoExecutor ioExecutor;
    private final MysqlVerbindung mysql;
    private volatile StrafAliase aliase = new StrafAliase();

    public BanRepository(File datenOrdner, YamlSpeicher yamlSpeicher, IoExecutor ioExecutor) {
        Objects.requireNonNull(datenOrdner, "Der Datenordner darf nicht null sein.");
        this.yamlSpeicher = Objects.requireNonNull(yamlSpeicher, "Das YAML-Werkzeug darf nicht null sein.");
        this.ioExecutor = Objects.requireNonNull(ioExecutor, "Der I/O-Executor darf nicht null sein.");
        this.datei = new File(datenOrdner, DATEI_NAME);
        this.mysql = null;
    }

    public BanRepository(MysqlVerbindung mysql, IoExecutor ioExecutor) {
        this.mysql = Objects.requireNonNull(mysql, "Die MySQL-Verbindung darf nicht null sein.");
        this.ioExecutor = Objects.requireNonNull(ioExecutor, "Der I/O-Executor darf nicht null sein.");
        this.datei = null;
        this.yamlSpeicher = null;
    }


    public IoExecutor ioExecutor() {
        return ioExecutor;
    }

    private Map<StrafSchluessel, BanRecord> bestand() {
        return SpeicherTransaktion.karte(this, banns);
    }

    public <T> T dauerhaft(java.util.function.Supplier<T> arbeit) {
        return SpeicherTransaktion.ausfuehren(ioExecutor, () -> {
            SpeicherTransaktion.sichereArbeitskarte(this, banns, (vorher, geaendert) -> {
            if (mysql == null) {
                speichern();
            } else {
                for (var key : geaendert) {
                    var alt = vorher.get(key);
                    if (alt == null) { loescheZeileNachMysql(key.uuid(), ServerScope.ausSpeicherwert(key.scope())); }
                    else { upsertZeileNachMysql(alt); }
                }
            }
            }, neu -> banns = neu);
            return arbeit.get();
        });
    }

    public boolean istMysql() {
        return mysql != null;
    }

    public void laden() {
        try {
            boolean idle = ioExecutor.warteAufIdle(5, java.util.concurrent.TimeUnit.SECONDS);
            if (!idle) {
                LOG.warn("Ban-Reload ohne Idle-Barriere (Queue={}) – stale-Save-Race möglich.",
                        ioExecutor.anzahlAusstehend());
            }
        } catch (Exception e) {
            LOG.debug("Idle-Wait vor Ban-Reload übersprungen.", e);
        }
        if (mysql != null) {
            ladeAusMysql();
            return;
        }
        StoreLock.LOCK.writeLock().lock();
        try {
            int alteGroesse = bestand().size();
            YamlSpeicher.LadeStatus ladeStatus = YamlSpeicher.status(yamlSpeicher, datei);
            Map<String, Object> daten = ladeStatus.daten();
        java.util.concurrent.ConcurrentHashMap<StrafSchluessel, BanRecord> tmp = new java.util.concurrent.ConcurrentHashMap<>();
        java.util.concurrent.ConcurrentHashMap<String, Object> tmpRoh = new java.util.concurrent.ConcurrentHashMap<>();
        java.util.HashMap<StrafSchluessel, String> quelle = new java.util.HashMap<>();
        for (String schluessel : daten.keySet()) {
            if (schluessel.startsWith("quarantaene") && schluessel.contains("|")) {
                Object roh = daten.get(schluessel);
                if (roh != null) {
                    tmpRoh.put(schluessel, roh);
                }
                continue;
            }
            Map<String, Object> abschnitt = Karten.abschnitt(daten, schluessel);
            if (abschnitt == null) {
                LOG.error("Der Bann-Eintrag '{}' ist korrupt und wird QUARANTIERT (nicht gelöscht). "
                                + "Bitte YAML prüfen/fixen – Eintrag wird bei jedem Save unverändert "
                                + "zurückgeschrieben.",
                        schluessel);
                try {
                    Object roh = daten.get(schluessel);
                    if (roh != null) {
                        tmpRoh.put(schluessel, roh);
                    }
                } catch (Exception e) {
                    LOG.debug("Quarantäne-Sicherung für '{}' fehlgeschlagen.", schluessel, e);
                }
                continue;
            }
            try {

                UUID spielerUuid;
                ServerScope schluesselScope = null;
                int trenner = schluessel.lastIndexOf('|');
                if (trenner > 0) {
                    spielerUuid = UUID.fromString(schluessel.substring(0, trenner));
                    schluesselScope = StrafAliase.scope(schluessel.substring(trenner + 1));
                } else {
                    spielerUuid = UUID.fromString(schluessel);
                }
                String spielerName = Karten.text(abschnitt, SCHLUESSEL_SPIELER_NAME, "Unbekannt");
                String grund = Karten.text(abschnitt, SCHLUESSEL_GRUND, "");
                String ausfuehrer = Karten.text(abschnitt, SCHLUESSEL_AUSFUEHRER, "Konsole");
                long erstelltAm = Karten.zahl(abschnitt, SCHLUESSEL_ERSTELLT_AM, 0L);
                Long ablaufAm = Karten.zahlOderNull(abschnitt, SCHLUESSEL_ABLAUF_AM);
                boolean autoBann = Karten.wahr(abschnitt, SCHLUESSEL_AUTO_BANN, false);
                String scopeRoh = Karten.hat(abschnitt, SCHLUESSEL_SCOPE)
                        ? Karten.text(abschnitt, SCHLUESSEL_SCOPE, null)
                        : null;
                ServerScope scope = scopeRoh != null
                        ? StrafAliase.scope(scopeRoh)
                        : (schluesselScope != null ? schluesselScope : ServerScope.unbekannt());
                if (schluesselScope != null && !schluesselScope.equals(scope)) {
                    LOG.warn("Bann-Eintrag '{}': Schlüssel-Scope '{}' weicht vom Feld-Scope '{}' ab – "
                                    + "Schlüssel gewinnt (Eintrag wird beim nächsten Save geheilt).",
                            schluessel, schluesselScope.speicherwert(), scope.speicherwert());
                    scope = schluesselScope;
                }
                BanRecord bann = new BanRecord(
                        spielerUuid,
                        spielerName,
                        grund,
                        ausfuehrer,
                        erstelltAm,
                        ablaufAm,
                        autoBann,
                        scope);
                StrafSchluessel key = StrafSchluessel.von(spielerUuid, scope);
                String vorherQuelle = quelle.put(key, schluessel);
                if (tmp.put(key, bann) != null) {
                    LOG.warn("Doppelter Bann-Eintrag für {} (Scope '{}') – letzter gewinnt, "
                                    + "der überschriebene Eintrag wird quarantänisiert.",
                            spielerUuid, scope.speicherwert());
                    if (vorherQuelle != null) {
                        Object altRoh = daten.get(vorherQuelle);
                        if (altRoh != null) {
                            tmpRoh.put(DateiSicherung.quarantaeneSchluessel(vorherQuelle, daten, tmpRoh), altRoh);
                        }
                    }
                }
            } catch (Exception e) {
                LOG.error("Der Bann-Eintrag '{}' ist korrupt und wird QUARANTIERT (nicht gelöscht). "
                                + "Bitte YAML prüfen/fixen – Eintrag wird bei jedem Save unverändert "
                                + "zurückgeschrieben.",
                        schluessel, e);
                try {
                    Object roh = daten.get(schluessel);
                    if (roh != null) {
                        tmpRoh.put(schluessel, roh);
                    }
                } catch (Exception sichernFehler) {
                    LOG.debug("Quarantäne-Sicherung für '{}' fehlgeschlagen.", schluessel, sichernFehler);
                }
            }
        }            if (ladeStatus.fehler()) {
                LOG.error("bans.yml konnte nicht gelesen werden ({} Einträge im Memory) – " +
                        "behalte alten Stand (Fail-Closed). Prüfe .corrupt-Backup.", alteGroesse);
            } else {
            banns = tmp;
            rohQuarantaene = tmpRoh;
            if (!tmpRoh.isEmpty()) {
                LOG.warn("{} korrupte Bann-Einträge in Quarantäne (bleiben auf Disk erhalten).", tmpRoh.size());
            }
        }
        LOG.info("Es wurden {} Banns aus der Datei geladen.", bestand().size());
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    public int entferneAbgelaufene(long jetztMillis) {
        if (!SpeicherTransaktion.istGesichert(this)) {
            return dauerhaft(() -> entferneAbgelaufene(jetztMillis));
        }
        StoreLock.LOCK.writeLock().lock();
        try {
            java.util.Map<StrafSchluessel, BanRecord> abgelaufen = new java.util.HashMap<>();
            bestand().forEach((key, record) -> {
                if (record.istAbgelaufen(jetztMillis)) {
                    abgelaufen.put(key, record);
                }
            });
            int entfernt = 0;
            for (java.util.Map.Entry<StrafSchluessel, BanRecord> eintrag : abgelaufen.entrySet()) {

                if (bestand().remove(eintrag.getKey(), eintrag.getValue())) {
                    entfernt++;
                }
            }
            if (entfernt > 0) {
                if (mysql != null) {
                    var geloescht = List.copyOf(abgelaufen.values());
                    ioExecutor.ausfuehren(() -> loescheBatchNachMysql(geloescht));
                } else {
                    speichern();
                }
                SpeicherTransaktion.protokolliereErfolg(LOG, "Es wurden {} abgelaufene Banns bereinigt.", entfernt);
            }
            return entfernt;
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    public boolean bannenWennFrei(BanRecord bann) {
        if (!SpeicherTransaktion.istGesichert(this)) {
            return dauerhaft(() -> bannenWennFrei(bann));
        }
        Objects.requireNonNull(bann, "Der Bann darf nicht null sein.");
        StoreLock.LOCK.writeLock().lock();
        try {
            long jetzt = System.currentTimeMillis();
            for (Map.Entry<StrafSchluessel, BanRecord> eintrag : bestand().entrySet()) {
                BanRecord bestehend = eintrag.getValue();
                if (bestehend != null && eintrag.getKey().uuid().equals(bann.spielerUuid())
                        && bestehend.istAktiv(jetzt) && bestehend.scope().decktAb(bann.scope())) {
                    return false;
                }
            }
            var vorher = bestand().put(StrafSchluessel.von(bann.spielerUuid(), bann.scope()), bann);
            if (mysql != null) {
                ioExecutor.ausfuehren(() -> schreibeRevision(bann, vorher));
            } else {
                speichern();
            }
            return true;
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    public BannPersistenz bannenWennFreiDauerhaft(BanRecord bann) {
        if (SpeicherTransaktion.istAktiv()) {
            // Der äußere Commit bestätigt den Schreibauftrag und kann ihn bei
            // Teilfehlern zusammen mit dem übrigen Bestand zurücknehmen.
            return bannenWennFrei(bann) ? BannPersistenz.ERFOLG : BannPersistenz.BEREITS_GEBANNT;
        }
        Objects.requireNonNull(bann, "Der Bann darf nicht null sein.");
        if (mysql != null) {
            try {
                return dauerhaft(() -> bannenWennFreiDauerhaft(bann));
            } catch (RuntimeException fehler) {
                LOG.error("Bann für {} konnte nicht gespeichert werden.", bann.spielerUuid(), fehler);
                return BannPersistenz.FEHLER;
            }
        }
        // Ohne äußere Transaktion muss diese Methode selbst frühere Aufträge
        // abwarten, bevor sie den Bestand synchron schreibt.
        boolean eigeneSperre = !SpeicherTransaktion.istAktiv();
        if (eigeneSperre && !sperreNachSchreibqueue()) {
            return BannPersistenz.FEHLER;
        }
        try {
            long jetzt = System.currentTimeMillis();
            for (Map.Entry<StrafSchluessel, BanRecord> eintrag : bestand().entrySet()) {
                BanRecord bestehend = eintrag.getValue();
                if (bestehend != null && eintrag.getKey().uuid().equals(bann.spielerUuid())
                        && bestehend.istAktiv(jetzt) && bestehend.scope().decktAb(bann.scope())) {
                    return BannPersistenz.BEREITS_GEBANNT;
                }
            }
            StrafSchluessel key = StrafSchluessel.von(bann.spielerUuid(), bann.scope());
            bestand().put(key, bann);
            try {
                speichernDauerhaft();
                return BannPersistenz.ERFOLG;
            } catch (Exception e) {
                bestand().remove(key, bann);
                LOG.error("Bann für {} konnte nicht dauerhaft gespeichert werden.",
                        bann.spielerUuid(), e);
                return BannPersistenz.FEHLER;
            }
        } finally {
            if (eigeneSperre) {
                StoreLock.LOCK.writeLock().unlock();
            }
        }
    }

    public Collection<BanRecord> bannenAlleWennFrei(Collection<BanRecord> neueBanns) {
        if (!SpeicherTransaktion.istGesichert(this)) {
            return dauerhaft(() -> bannenAlleWennFrei(neueBanns));
        }
        Objects.requireNonNull(neueBanns, "Die Bann-Liste darf nicht null sein.");
        if (neueBanns.isEmpty()) {
            return List.of();
        }
        StoreLock.LOCK.writeLock().lock();
        try {
            List<BanRecord> gesetzt = new ArrayList<>();
            long jetzt = System.currentTimeMillis();
            for (BanRecord bann : neueBanns) {
                Objects.requireNonNull(bann, "Ein Bann in der Liste darf nicht null sein.");
                boolean blockiert = false;
                for (Map.Entry<StrafSchluessel, BanRecord> eintrag : bestand().entrySet()) {
                    BanRecord bestehend = eintrag.getValue();
                    if (bestehend != null && eintrag.getKey().uuid().equals(bann.spielerUuid())
                            && bestehend.istAktiv(jetzt) && bestehend.scope().decktAb(bann.scope())) {
                        blockiert = true;
                        break;
                    }
                }
                if (!blockiert) {
                    var vorher = bestand().put(StrafSchluessel.von(bann.spielerUuid(), bann.scope()), bann);
                    sichereRevision(bann, vorher);
                    gesetzt.add(bann);
                }
            }
            if (!gesetzt.isEmpty()) {
                if (mysql != null) {
                    final List<BanRecord> batch = List.copyOf(gesetzt);
                    ioExecutor.ausfuehren(() -> upsertBatchNachMysql(batch));
                } else {
                    speichern();
                }
            }
            return List.copyOf(gesetzt);
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    public Optional<BanRecord> entbannen(UUID spielerUuid, ServerScope scope) {
        if (!SpeicherTransaktion.istGesichert(this)) {
            return dauerhaft(() -> entbannen(spielerUuid, scope));
        }
        Objects.requireNonNull(spielerUuid, "Die Spieler-UUID darf nicht null sein.");
        Objects.requireNonNull(scope, "Der Scope darf nicht null sein.");
        StoreLock.LOCK.writeLock().lock();
        try {
            BanRecord entfernt = bestand().remove(StrafSchluessel.von(spielerUuid, scope));
            if (entfernt != null) {
                if (mysql != null) {
                    ioExecutor.ausfuehren(() -> loescheRevision(entfernt));
                } else {
                    speichern();
                }
            }
            return Optional.ofNullable(entfernt);
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    public boolean entbannenDauerhaft(UUID spielerUuid, ServerScope scope, BanRecord erwartet) {
        if (SpeicherTransaktion.istAktiv()) {
            return entbannenWenn(spielerUuid, scope,
                    bann -> erwartet == null || erwartet.equals(bann)).isPresent();
        }
        Objects.requireNonNull(spielerUuid, "Die Spieler-UUID darf nicht null sein.");
        Objects.requireNonNull(scope, "Der Scope darf nicht null sein.");
        boolean eigeneSperre = !SpeicherTransaktion.istAktiv();
        if (eigeneSperre && !sperreNachSchreibqueue()) {
            return false;
        }
        try {
            StrafSchluessel key = StrafSchluessel.von(spielerUuid, scope);
            BanRecord entfernt = bestand().get(key);
            if (entfernt == null || (erwartet != null && !entfernt.equals(erwartet))) {
                return false;
            }
            if (!bestand().remove(key, entfernt)) {
                return false;
            }
            try {
                if (mysql != null) {
                    loescheRevision(entfernt);
                } else {
                    speichernDauerhaft();
                }
                return true;
            } catch (Exception e) {
                bestand().putIfAbsent(key, entfernt);
                LOG.error("Bann-Rollback für {} konnte nicht dauerhaft gespeichert werden.",
                        spielerUuid, e);
                return false;
            }
        } finally {
            if (eigeneSperre) {
                StoreLock.LOCK.writeLock().unlock();
            }
        }
    }

    private boolean sperreNachSchreibqueue() {
        long frist = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        long verbleibend = frist - System.nanoTime();
        while (verbleibend > 0 && ioExecutor.warteAufAbarbeitung(verbleibend, TimeUnit.NANOSECONDS)) {
            var sperre = StoreLock.LOCK.writeLock();
            sperre.lock();
            if (!ioExecutor.hatAusstehendeAuftraege()) {
                return true;
            }
            sperre.unlock();
            verbleibend = frist - System.nanoTime();
        }
        LOG.warn("Dauerhafte Bann-Änderung abgebrochen: frühere Schreibaufträge noch nicht abgearbeitet.");
        return false;
    }

    private void speichernDauerhaft() {
        Collection<BanRecord> snapshot = List.copyOf(bestand().values());
        java.util.Map<String, Object> rohSnapshot = new java.util.HashMap<>(rohQuarantaene);
        Map<String, Object> root = konfigurationErstellen(snapshot, rohSnapshot);
        yamlSpeicher.speichern(root, datei);
    }

    public Optional<BanRecord> entbannenWenn(UUID spielerUuid, ServerScope scope, Predicate<BanRecord> bedingung) {
        if (!SpeicherTransaktion.istGesichert(this)) {
            return dauerhaft(() -> entbannenWenn(spielerUuid, scope, bedingung));
        }
        Objects.requireNonNull(spielerUuid, "Die Spieler-UUID darf nicht null sein.");
        Objects.requireNonNull(scope, "Der Scope darf nicht null sein.");
        Objects.requireNonNull(bedingung, "Die Bedingung darf nicht null sein.");
        StoreLock.LOCK.writeLock().lock();
        try {
            StrafSchluessel key = StrafSchluessel.von(spielerUuid, scope);
            BanRecord bestehend = bestand().get(key);
            if (bestehend != null && bedingung.test(bestehend)
                    && bestand().remove(key, bestehend)) {
                if (mysql != null) {
                    ioExecutor.ausfuehren(() -> loescheRevision(bestehend));
                } else {
                    speichern();
                }
                return Optional.of(bestehend);
            }
            return Optional.empty();
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    public Optional<BanRecord> ersetzenWenn(UUID spielerUuid, ServerScope scope,
                                           Predicate<BanRecord> bedingung, BanRecord neu) {
        if (!SpeicherTransaktion.istGesichert(this)) {
            return dauerhaft(() -> ersetzenWenn(spielerUuid, scope, bedingung, neu));
        }
        Objects.requireNonNull(spielerUuid, "Die Spieler-UUID darf nicht null sein.");
        Objects.requireNonNull(scope, "Der Scope darf nicht null sein.");
        Objects.requireNonNull(bedingung, "Die Bedingung darf nicht null sein.");
        Objects.requireNonNull(neu, "Der neue Bann darf nicht null sein.");
        if (!spielerUuid.equals(neu.spielerUuid())) {
            throw new IllegalArgumentException("Der neue Bann passt nicht zum Schlüssel " + spielerUuid);
        }
        if (!StrafSchluessel.von(spielerUuid, scope).equals(StrafSchluessel.von(neu.spielerUuid(), neu.scope()))) {
            throw new IllegalArgumentException("Scope-Wechsel per Edit ist nicht erlaubt "
                    + "(Pardon + Neu-Bann nutzen).");
        }
        StoreLock.LOCK.writeLock().lock();
        try {
            StrafSchluessel key = StrafSchluessel.von(spielerUuid, scope);
            BanRecord bestehend = bestand().get(key);
            if (bestehend != null && bedingung.test(bestehend)
                    && bestand().replace(key, bestehend, neu)) {
                if (mysql != null) {
                    ioExecutor.ausfuehren(() -> schreibeRevision(neu, bestehend));
                } else {
                    speichern();
                }
                return Optional.of(bestehend);
            }
            return Optional.empty();
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    public Collection<BanRecord> alleEntbannen() {
        return alleEntbannenNachScope(null);
    }

    public Collection<BanRecord> alleEntbannenNachScope(ServerScope filter) {
        if (!SpeicherTransaktion.istGesichert(this)) {
            return dauerhaft(() -> alleEntbannenNachScope(filter));
        }
        StoreLock.LOCK.writeLock().lock();
        try {
            if (bestand().isEmpty()) {
                return List.of();
            }

            java.util.Map<StrafSchluessel, BanRecord> snap = new java.util.HashMap<>(bestand());
            List<BanRecord> entfernt = new ArrayList<>(snap.size());
            for (java.util.Map.Entry<StrafSchluessel, BanRecord> eintrag : snap.entrySet()) {
                BanRecord record = eintrag.getValue();
                if (filter != null && (record == null || !record.scope().equals(filter))) {
                    continue;
                }
                if (bestand().remove(eintrag.getKey(), eintrag.getValue())) {
                    entfernt.add(eintrag.getValue());
                }
            }
            if (!entfernt.isEmpty()) {
                if (mysql != null) {
                    var geloescht = List.copyOf(entfernt);
                    ioExecutor.ausfuehren(() -> loescheBatchNachMysql(geloescht));
                } else {
                    speichern();
                }
            }
            return List.copyOf(entfernt);
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    public Optional<BanRecord> finden(UUID spielerUuid, ServerScope scope) {
        Objects.requireNonNull(spielerUuid, "Die Spieler-UUID darf nicht null sein.");
        Objects.requireNonNull(scope, "Der Scope darf nicht null sein.");
        return Optional.ofNullable(bestand().get(StrafSchluessel.von(spielerUuid, scope)));
    }

    public List<BanRecord> alleFuer(UUID spielerUuid) {
        Objects.requireNonNull(spielerUuid, "Die Spieler-UUID darf nicht null sein.");
        List<BanRecord> treffer = new ArrayList<>();
        for (Map.Entry<StrafSchluessel, BanRecord> eintrag : bestand().entrySet()) {
            if (eintrag.getKey().uuid().equals(spielerUuid) && eintrag.getValue() != null) {
                treffer.add(eintrag.getValue());
            }
        }
        return List.copyOf(treffer);
    }

    public Optional<BanRecord> findeAbdeckend(UUID spielerUuid, ServerScope ziel, long jetztMillis) {
        Objects.requireNonNull(spielerUuid, "Die Spieler-UUID darf nicht null sein.");
        Objects.requireNonNull(ziel, "Der Ziel-Scope darf nicht null sein.");
        BanRecord exakt = bestand().get(StrafSchluessel.von(spielerUuid, ziel));
        if (exakt != null && exakt.istAktiv(jetztMillis)) {
            return Optional.of(exakt);
        }
        BanRecord global = bestand().get(StrafSchluessel.von(spielerUuid, ServerScope.global()));
        if (global != null && global.istAktiv(jetztMillis) && global.scope().decktAb(ziel)) {
            return Optional.of(global);
        }
        BanRecord unbekannt = bestand().get(StrafSchluessel.von(spielerUuid, ServerScope.unbekannt()));
        if (unbekannt != null && unbekannt.istAktiv(jetztMillis) && unbekannt.scope().decktAb(ziel)) {
            return Optional.of(unbekannt);
        }
        BanRecord abdeckend = null;
        BanRecord treffer = null;
        for (Map.Entry<StrafSchluessel, BanRecord> eintrag : bestand().entrySet()) {
            if (!eintrag.getKey().uuid().equals(spielerUuid)) {
                continue;
            }
            BanRecord kandidat = eintrag.getValue();
            if (kandidat == null || !kandidat.istAktiv(jetztMillis)
                    || !kandidat.scope().decktAb(ziel)) {
                continue;
            }
            if (eintrag.getKey().scope().equals(ziel.speicherwert())) {
                treffer = kandidat;
                break;
            }
            if (abdeckend == null) {
                abdeckend = kandidat;
            }
        }
        return Optional.ofNullable(treffer != null ? treffer : abdeckend);
    }

    public boolean istAbgedeckt(UUID spielerUuid, ServerScope ziel, long jetztMillis) {
        return findeAbdeckend(spielerUuid, ziel, jetztMillis).isPresent();
    }

    public Collection<BanRecord> alle() {
        return List.copyOf(bestand().values());
    }

    private void speichern() {
        Collection<BanRecord> snapshot = List.copyOf(bestand().values());
        java.util.Map<String, Object> rohSnapshot = new java.util.HashMap<>(rohQuarantaene);
        Map<String, Object> root = konfigurationErstellen(snapshot, rohSnapshot);
        ioExecutor.ausfuehrenMitSchluessel(datei.getName(), () -> yamlSpeicher.speichern(root, datei));
    }

    public int migrationImport(Collection<BanRecord> alle) {
        Objects.requireNonNull(alle, "Die Bann-Liste darf nicht null sein.");
        if (mysql == null) {
            throw new IllegalStateException("Migration nur im MySQL-Modus möglich.");
        }
        StoreLock.LOCK.writeLock().lock();
        try {
            ConcurrentHashMap<StrafSchluessel, BanRecord> neu = new ConcurrentHashMap<>();
            for (BanRecord bann : alle) {
                if (bann == null) {
                    continue;
                }
                neu.put(StrafSchluessel.von(bann.spielerUuid(), bann.scope()), bann);
            }
            banns = neu;
            List<BanRecord> snapshot = List.copyOf(neu.values());
            ioExecutor.ausfuehren(() -> speichereBatchNachMysql(snapshot));
            return neu.size();
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    private void sichereRevision(BanRecord ziel, BanRecord erwartet) {
        if (mysql != null) {
            ioExecutor.ausfuehren(() -> aliase.pruefeRevision(mysql, MysqlSchema.T_BANS, "uuid",
                    ziel.spielerUuid().toString(), ziel.scope().speicherwert(), erwartet, BanRepository::zeileLesen));
        }
    }

    private void ladeAusMysql() {
        StoreLock.LOCK.writeLock().lock();
        try {
            ConcurrentHashMap<StrafSchluessel, BanRecord> tmp = new ConcurrentHashMap<>();
            StrafAliase neu = new StrafAliase();
            try (Connection verbindung = mysql.verbindung();
                 Statement statement = verbindung.createStatement();
                 ResultSet ergebnis = statement.executeQuery(MYSQL_BANN_LESEN)) {
                while (ergebnis.next()) {
                    BanRecord bann = zeileLesen(ergebnis);
                    var key = StrafSchluessel.von(bann.spielerUuid(), bann.scope());
                    if (tmp.putIfAbsent(key, bann) != null) {
                        throw new IllegalStateException("Mehrere SQL-Zeilen für denselben Strafschlüssel. Altbestand prüfen.");
                    }
                    neu.merke(bann.spielerUuid().toString(), bann.scope().speicherwert(),
                            ergebnis.getString("uuid"), ergebnis.getString("scope"));
                }
            } catch (Exception e) {
                throw new IllegalStateException("Banns konnten nicht aus MySQL geladen werden – Start/Reload verweigert (Fail-Closed, kein leerer Bestand).", e);
            }
            aliase = neu;
            banns = tmp;
            LOG.info("Es wurden {} Banns aus MySQL geladen.", bestand().size());
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    void speichereBatchNachMysql(Collection<BanRecord> snapshot) {
        Map<MysqlBannSchluessel, BanRecord> zuSchreiben = new LinkedHashMap<>();
        for (BanRecord bann : snapshot) {
            if (bann != null) {
                var key = new MysqlBannSchluessel(bann.spielerUuid().toString(), bann.scope().speicherwert());
                if (zuSchreiben.putIfAbsent(key, bann) != null) {
                    throw new IllegalArgumentException("Doppelter Bann-Schlüssel im Snapshot: " + key);
                }
            }
        }

        try (Connection verbindung = mysql.verbindung()) {
            // InnoDB sperrt auch die Lücken im Primärindex. So kann zwischen
            // dem Abgleich und dem Commit keine weitere Zeile eingefügt werden.
            verbindung.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            verbindung.setAutoCommit(false);
            try {
                List<MysqlBannSchluessel> zuLoeschen = new ArrayList<>();
                try (Statement statement = verbindung.createStatement();
                     ResultSet ergebnis = statement.executeQuery(MYSQL_BANN_LESEN + " FOR UPDATE")) {
                    while (ergebnis.next()) {
                        // Alte Schreibweisen müssen mit dem gespeicherten Schlüssel gelöscht werden.
                        var key = new MysqlBannSchluessel(ergebnis.getString("uuid"), ergebnis.getString("scope"));
                        BanRecord soll = zuSchreiben.get(key);
                        if (soll == null) {
                            zuLoeschen.add(key);
                        } else if (entsprichtDatenbankzeile(soll, ergebnis)) {
                            zuSchreiben.remove(key);
                        }
                    }
                }
                if (!zuLoeschen.isEmpty()) {
                    try (PreparedStatement loeschen = verbindung.prepareStatement(MYSQL_BANN_LOESCHEN)) {
                        for (var key : zuLoeschen) {
                            loeschen.setString(1, key.uuid());
                            loeschen.setString(2, key.scope());
                            loeschen.addBatch();
                        }
                        loeschen.executeBatch();
                    }
                }
                if (!zuSchreiben.isEmpty()) {
                    try (PreparedStatement upsert = verbindung.prepareStatement(MYSQL_BANN_UPSERT)) {
                        schreibeUpsertBatch(upsert, zuSchreiben.values());
                    }
                }
                verbindung.commit();
            } catch (Exception e) {
                try {
                    verbindung.rollback();
                } catch (SQLException rollbackFehler) {
                    e.addSuppressed(rollbackFehler);
                }
                throw e;
            }
        } catch (Exception e) {
            LOG.error("Banns konnten nicht nach MySQL geschrieben werden.", e);
            throw new IllegalStateException("Banns konnten nicht nach MySQL geschrieben werden.", e);
        }
    }

    private record MysqlBannSchluessel(String uuid, String scope) {
    }

    private static boolean entsprichtDatenbankzeile(BanRecord bann, ResultSet zeile) throws SQLException {
        return bann.spielerName().equals(zeile.getString("spieler_name"))
                && bann.grund().equals(zeile.getString("grund"))
                && bann.ausfuehrer().equals(zeile.getString("ausfuehrer"))
                && bann.erstelltAm() == zeile.getLong("erstellt_am")
                && Objects.equals(bann.ablaufAm(), ablaufLesen(zeile))
                && bann.autoBann() == zeile.getBoolean("auto_bann");
    }

    private void loescheRevision(BanRecord erwartet) {
        try (Connection verbindung = mysql.verbindung();
             var loeschen = verbindung.prepareStatement(MYSQL_BANN_REVISION_LOESCHEN)) {
            bindeUpsert(loeschen, erwartet);
            if (loeschen.executeUpdate() != 1) {
                throw new IllegalStateException("Bann wurde zwischenzeitlich geändert. Bestand neu laden.");
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Bann-Revision konnte nicht aufgehoben werden.", e);
        }
    }

    private void schreibeRevision(BanRecord neu, BanRecord vorher) {
        if (vorher != null) {
            // Der gemeinsame SQL-Commit macht Prüfung und Ersatz unteilbar.
            loescheRevision(vorher);
        }
        schreibeZeile(neu, MYSQL_BANN_INSERT);
    }

    void upsertZeileNachMysql(BanRecord bann) {
        schreibeZeile(bann, MYSQL_BANN_UPSERT);
    }

    private void schreibeZeile(BanRecord bann, String sql) {
        Objects.requireNonNull(bann, "Der Bann darf nicht null sein.");
        Connection verbindung = null;
        boolean autoCommit = true;
        try {
            verbindung = mysql.verbindung();
            autoCommit = verbindung.getAutoCommit();
            verbindung.setAutoCommit(false);
            try (PreparedStatement upsert = verbindung.prepareStatement(sql)) {
                bindeUpsert(upsert, bann);
                upsert.executeUpdate();
            }
            verbindung.commit();
        } catch (Exception e) {
            try {
                if (verbindung != null) {
                    verbindung.rollback();
                }
            } catch (Exception rollbackFehler) {
                LOG.debug("Rollback fehlgeschlagen.", rollbackFehler);
            }
            LOG.error("Bann-Zeile für {} konnte nicht nach MySQL geschrieben werden.",
                    bann.spielerUuid(), e);
            throw new IllegalStateException("Bann-Zeile konnte nicht nach MySQL geschrieben werden.", e);
        } finally {
            if (verbindung != null) {
                try {
                    verbindung.setAutoCommit(autoCommit);
                } catch (Exception restoreFehler) {
                    LOG.debug("autoCommit konnte nicht wiederhergestellt werden.", restoreFehler);
                }
                try {
                    verbindung.close();
                } catch (Exception closeFehler) {
                    LOG.debug("MySQL-Verbindung konnte nicht geschlossen werden.", closeFehler);
                }
            }
        }
    }

    void loescheZeileNachMysql(UUID spielerUuid, ServerScope scope) {
        Objects.requireNonNull(spielerUuid, "Die Spieler-UUID darf nicht null sein.");
        Objects.requireNonNull(scope, "Der Scope darf nicht null sein.");
        try (Connection verbindung = mysql.verbindung();
                PreparedStatement loeschen = verbindung.prepareStatement(MYSQL_BANN_LOESCHEN)) {
            aliase.binde(loeschen, spielerUuid.toString(), scope.speicherwert());
            loeschen.executeUpdate();
        } catch (Exception e) {
            LOG.error("Bann-Zeile für {} konnte nicht aus MySQL gelöscht werden.", spielerUuid, e);
            throw new IllegalStateException("Bann-Zeile konnte nicht aus MySQL gelöscht werden.", e);
        }
    }

    private void loescheBatchNachMysql(Collection<BanRecord> records) {
        try (Connection verbindung = mysql.verbindung();
             var loeschen = verbindung.prepareStatement(MYSQL_BANN_REVISION_LOESCHEN)) {
            for (var erwartet : records) {
                bindeUpsert(loeschen, erwartet);
                loeschen.addBatch();
            }
            int[] zaehler = loeschen.executeBatch();
            if (zaehler.length != records.size() || java.util.Arrays.stream(zaehler).anyMatch(n -> n != 1)) {
                throw new IllegalStateException("Bannbestand hat sich geändert. Bestand neu laden.");
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Bann-Revisionen konnten nicht aufgehoben werden.", e);
        }
    }

    void upsertBatchNachMysql(java.util.Collection<BanRecord> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        Connection verbindung = null;
        boolean autoCommit = true;
        try {
            verbindung = mysql.verbindung();
            autoCommit = verbindung.getAutoCommit();
            verbindung.setAutoCommit(false);
            try (PreparedStatement upsert = verbindung.prepareStatement(MYSQL_BANN_UPSERT)) {
                schreibeUpsertBatch(upsert, records);
            }
            verbindung.commit();
        } catch (Exception e) {
            try {
                if (verbindung != null) {
                    verbindung.rollback();
                }
            } catch (Exception rollbackFehler) {
                LOG.debug("Rollback fehlgeschlagen.", rollbackFehler);
            }
            LOG.error("Bann-Batch-Upsert ({} Zeilen) fehlgeschlagen.", records.size(), e);
            throw new IllegalStateException("Bann-Batch-Upsert fehlgeschlagen.", e);
        } finally {
            if (verbindung != null) {
                try {
                    verbindung.setAutoCommit(autoCommit);
                } catch (Exception restoreFehler) {
                    LOG.debug("autoCommit konnte nicht wiederhergestellt werden.", restoreFehler);
                }
                try {
                    verbindung.close();
                } catch (Exception closeFehler) {
                    LOG.debug("MySQL-Verbindung konnte nicht geschlossen werden.", closeFehler);
                }
            }
        }
    }

    private void schreibeUpsertBatch(PreparedStatement upsert, Collection<BanRecord> records) throws SQLException {
        for (BanRecord bann : records) {
            if (bann != null) {
                bindeUpsert(upsert, bann);
                upsert.addBatch();
            }
        }
        upsert.executeBatch();
    }

    private void bindeUpsert(PreparedStatement upsert, BanRecord bann) throws SQLException {
        aliase.binde(upsert, bann.spielerUuid().toString(), bann.scope().speicherwert());
        upsert.setString(3, bann.spielerName());
        upsert.setString(4, bann.grund());
        upsert.setString(5, bann.ausfuehrer());
        upsert.setLong(6, bann.erstelltAm());
        if (bann.ablaufAm() == null) {
            upsert.setNull(7, Types.BIGINT);
        } else {
            upsert.setLong(7, bann.ablaufAm());
        }
        upsert.setBoolean(8, bann.autoBann());
    }

    private static Long ablaufLesen(ResultSet ergebnis) throws SQLException {
        Object ablaufRoh = ergebnis.getObject("ablauf_am");
        return ablaufRoh instanceof Number zahl ? zahl.longValue() : null;
    }

    private static BanRecord zeileLesen(ResultSet ergebnis) throws SQLException {
        UUID uuid = UUID.fromString(ergebnis.getString("uuid"));
        ServerScope scope = StrafAliase.scope(ergebnis.getString("scope"));
        return new BanRecord(uuid,
                ergebnis.getString("spieler_name"),
                ergebnis.getString("grund"),
                ergebnis.getString("ausfuehrer"),
                ergebnis.getLong("erstellt_am"),
                ablaufLesen(ergebnis),
                ergebnis.getBoolean("auto_bann"),
                scope);
    }

    private Map<String, Object> konfigurationErstellen(Collection<BanRecord> eintraege,
                                                      java.util.Map<String, Object> rohQuarantaene) {
        Map<String, Object> root = new LinkedHashMap<>();
        for (BanRecord bann : eintraege) {
            String pfad = bann.spielerUuid() + "|" + bann.scope().speicherwert();
            Map<String, Object> abschnitt = new LinkedHashMap<>();
            abschnitt.put(SCHLUESSEL_SPIELER_NAME, bann.spielerName());
            abschnitt.put(SCHLUESSEL_GRUND, bann.grund());
            abschnitt.put(SCHLUESSEL_AUSFUEHRER, bann.ausfuehrer());
            abschnitt.put(SCHLUESSEL_ERSTELLT_AM, bann.erstelltAm());
            if (bann.ablaufAm() != null) {
                abschnitt.put(SCHLUESSEL_ABLAUF_AM, bann.ablaufAm());
            }
            abschnitt.put(SCHLUESSEL_AUTO_BANN, bann.autoBann());
            abschnitt.put(SCHLUESSEL_SCOPE, bann.scope().speicherwert());
            root.put(pfad, abschnitt);
        }
        if (rohQuarantaene != null) {
            for (java.util.Map.Entry<String, Object> roh : rohQuarantaene.entrySet()) {
                if (roh.getKey() == null) {
                    continue;
                }
                try {
                    String ziel = roh.getKey();
                    if (root.containsKey(ziel)) {
                        ziel = "quarantaene|" + roh.getKey();
                        int nummer = 2;
                        while (root.containsKey(ziel)) {
                            ziel = "quarantaene" + nummer++ + "|" + roh.getKey();
                        }
                    }
                    root.put(ziel, roh.getValue());
                } catch (Exception e) {
                    LOG.warn("Quarantäne-Eintrag '{}' konnte nicht zurückgeschrieben werden.", roh.getKey(), e);
                }
            }
        }
        return root;
    }
}
