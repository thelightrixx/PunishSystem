package de.lightrixx.punish.storage;

import de.lightrixx.punish.model.IpBanRecord;
import de.lightrixx.punish.model.IpStrafSchluessel;
import de.lightrixx.punish.model.IpTimeoutRecord;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.storage.mysql.MysqlSchema;
import de.lightrixx.punish.storage.mysql.MysqlVerbindung;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class IpTimeoutRepository {

    private static final Logger LOG = LoggerFactory.getLogger(IpTimeoutRepository.class);
    private static final String DATEI_NAME = "iptimeouts.yml";
    private static final String QUARANTAENE = "quarantaene";
    private static final String SCHLUESSEL_LISTE = "ip-timeouts";
    private static final String SCHLUESSEL_IP = "ip";
    private static final String SCHLUESSEL_GRUND = "grund";
    private static final String SCHLUESSEL_AUSFUEHRER = "ausfuehrer";
    private static final String SCHLUESSEL_ERSTELLT_AM = "erstellt-am";
    private static final String SCHLUESSEL_ABLAUF_AM = "ablauf-am";
    private static final String SCHLUESSEL_SCOPE = "scope";

    private volatile Map<IpStrafSchluessel, IpTimeoutRecord> timeouts = new ConcurrentHashMap<>();

    private volatile java.util.List<Object> rohQuarantaeneListe = java.util.List.of();
    private final File datei;
    private final YamlSpeicher yamlSpeicher;
    private final IoExecutor ioExecutor;
    private final MysqlVerbindung mysql;
    private volatile StrafAliase aliase = new StrafAliase();

    public IpTimeoutRepository(File datenOrdner, YamlSpeicher yamlSpeicher, IoExecutor ioExecutor) {
        Objects.requireNonNull(datenOrdner, "Der Datenordner darf nicht null sein.");
        this.yamlSpeicher = Objects.requireNonNull(yamlSpeicher, "Das YAML-Werkzeug darf nicht null sein.");
        this.ioExecutor = Objects.requireNonNull(ioExecutor, "Der I/O-Executor darf nicht null sein.");
        this.datei = new File(datenOrdner, DATEI_NAME);
        this.mysql = null;
    }

    public IpTimeoutRepository(MysqlVerbindung mysql, IoExecutor ioExecutor) {
        this.mysql = Objects.requireNonNull(mysql, "Die MySQL-Verbindung darf nicht null sein.");
        this.ioExecutor = Objects.requireNonNull(ioExecutor, "Der I/O-Executor darf nicht null sein.");
        this.datei = null;
        this.yamlSpeicher = null;
    }


    public IoExecutor ioExecutor() {
        return ioExecutor;
    }

    private Map<IpStrafSchluessel, IpTimeoutRecord> bestand() {
        return SpeicherTransaktion.karte(this, timeouts);
    }

    public <T> T dauerhaft(java.util.function.Supplier<T> arbeit) {
        return SpeicherTransaktion.ausfuehren(ioExecutor, () -> {
            SpeicherTransaktion.sichereArbeitskarte(this, timeouts, (vorher, geaendert) -> {
            if (mysql == null) {
                speichern();
            } else {
                for (var key : geaendert) {
                    var alt = vorher.get(key);
                    if (alt == null) { loescheZeileNachMysql(key.ip(), ServerScope.ausSpeicherwert(key.scope())); }
                    else { upsertZeileNachMysql(alt); }
                }
            }
            }, neu -> timeouts = neu);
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
                LOG.warn("IP-Timeout-Reload ohne Idle-Barriere (Queue={}) – stale-Save-Race möglich.",
                        ioExecutor.anzahlAusstehend());
            }
        } catch (Exception e) {
            LOG.debug("Idle-Wait vor IP-Timeout-Reload übersprungen.", e);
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
            if (daten.containsKey(SCHLUESSEL_LISTE) && !(daten.get(SCHLUESSEL_LISTE) instanceof java.util.List)) {
                LOG.error("Die IP-Timeout-Datei {} hat einen unbrauchbaren '{}'-Abschnitt – "
                        + "halte den bisherigen Bestand (Fail-Closed).", datei.getName(), SCHLUESSEL_LISTE);
                return;
            }
            ConcurrentHashMap<IpStrafSchluessel, IpTimeoutRecord> tmp = new ConcurrentHashMap<>();
            Map<IpStrafSchluessel, Object> quellen = new java.util.HashMap<>();
            List<Object> tmpRoh = new ArrayList<>(Karten.liste(daten, QUARANTAENE));
            if (daten.get(QUARANTAENE) != null && !(daten.get(QUARANTAENE) instanceof List<?>)) {
                tmpRoh.add(daten.get(QUARANTAENE));
            }
            java.util.List<?> rohListe = Karten.liste(daten, SCHLUESSEL_LISTE);
            if (rohListe == null) {
                rohListe = java.util.List.of();
            }
            for (Object rohObj : rohListe) {
                Map<String, Object> eintrag = Karten.abschnitt(rohObj);
                if (eintrag == null) {
                    LOG.error("Ein IP-Timeout-Eintrag ist korrupt (kein Map) und wird QUARANTIERT (nicht gelöscht).");
                    if (rohObj != null) {
                        tmpRoh.add(rohObj);
                    }
                    continue;
                }
                try {
                    String ip = eintrag.get(SCHLUESSEL_IP) instanceof String wert ? wert : null;
                    String grund = eintrag.get(SCHLUESSEL_GRUND) instanceof String wert ? wert : "";
                    String ausfuehrer = eintrag.get(SCHLUESSEL_AUSFUEHRER) instanceof String wert ? wert : "Konsole";
                    long erstelltAm = eintrag.get(SCHLUESSEL_ERSTELLT_AM) instanceof Number zahl ? zahl.longValue() : 0L;
                    long ablaufAm = eintrag.get(SCHLUESSEL_ABLAUF_AM) instanceof Number zahl ? zahl.longValue() : 0L;
                    String scopeRoh = (String) eintrag.get(SCHLUESSEL_SCOPE);
                    ServerScope scope = StrafAliase.scope(scopeRoh);
                    if (erstelltAm <= 0) {
                        if (ablaufAm > 0 && ablaufAm <= System.currentTimeMillis()) {
                            LOG.info("Abgelaufener IP-Timeout-Eintrag für {} wird verworfen (kein gültiges erstellt-am).",
                                    ip);
                            continue;
                        }
                        LOG.warn("IP-Timeout-Eintrag hat ungültiges erstellt-am, heile auf jetzt.");
                        erstelltAm = System.currentTimeMillis();
                    }
                    if (ablaufAm <= 0) {
                        LOG.error("IP-Timeout-Eintrag hat fehlendes/ungültiges ablauf-am und wird QUARANTIERT (nicht geheilt).");
                        tmpRoh.add(rohObj);
                        continue;
                    }
                    IpTimeoutRecord timeout = new IpTimeoutRecord(ip, grund, ausfuehrer, erstelltAm, ablaufAm, scope);
                    IpStrafSchluessel key = IpStrafSchluessel.von(timeout.ip(), scope);
                    tmp.put(key, timeout);
                    Object vorher = quellen.put(key, rohObj);
                    if (vorher != null) {
                        LOG.warn("Doppelter IP-Timeout-Eintrag für {} (Scope '{}') – letzter gewinnt, "
                                        + "der überschriebene Eintrag wird quarantänisiert.",
                                timeout.ip(), scope.speicherwert());
                        tmpRoh.add(vorher);
                    }
                } catch (Exception e) {
                    LOG.error("Ein IP-Timeout-Eintrag ist korrupt und wird QUARANTIERT (nicht gelöscht).", e);
                    tmpRoh.add(rohObj);
                }
            }

            if (ladeStatus.fehler()) {
                LOG.error("iptimeouts.yml konnte nicht gelesen werden ({} Einträge im Memory) – "
                        + "behalte alten Stand (Fail-Closed).", alteGroesse);
            } else {
                timeouts = tmp;
                rohQuarantaeneListe = java.util.Collections.unmodifiableList(tmpRoh);
                if (!tmpRoh.isEmpty()) {
                    LOG.warn("{} korrupte IP-Timeout-Einträge in Quarantäne (bleiben auf Disk erhalten).", tmpRoh.size());
                }
            }
            LOG.info("Es wurden {} IP-Timeouts aus der Datei geladen.", bestand().size());
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    public boolean timeoutVerhaengenWennFrei(IpTimeoutRecord timeout) {
        if (!SpeicherTransaktion.istGesichert(this)) {
            return dauerhaft(() -> timeoutVerhaengenWennFrei(timeout));
        }
        Objects.requireNonNull(timeout, "Der IP-Timeout darf nicht null sein.");
        StoreLock.LOCK.writeLock().lock();
        try {
            long jetzt = System.currentTimeMillis();
            for (java.util.Map.Entry<IpStrafSchluessel, IpTimeoutRecord> eintrag : bestand().entrySet()) {
                IpTimeoutRecord bestehend = eintrag.getValue();
                if (bestehend != null && eintrag.getKey().ip().equals(timeout.ip())
                        && bestehend.istAktiv(jetzt) && bestehend.scope().decktAb(timeout.scope())) {
                    return false;
                }
            }
            var vorher = bestand().put(IpStrafSchluessel.von(timeout.ip(), timeout.scope()), timeout);
            sichereRevision(timeout, vorher);
            if (mysql != null) {
                final IpTimeoutRecord snapshot = timeout;
                ioExecutor.ausfuehren(() -> upsertZeileNachMysql(snapshot));
            } else {
                speichern();
            }
            return true;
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
            java.util.Map<IpStrafSchluessel, IpTimeoutRecord> abgelaufen = new java.util.HashMap<>();
            bestand().forEach((key, record) -> {
                if (record.istAbgelaufen(jetztMillis)) {
                    abgelaufen.put(key, record);
                }
            });
            int entfernt = 0;
            for (java.util.Map.Entry<IpStrafSchluessel, IpTimeoutRecord> eintrag : abgelaufen.entrySet()) {
                if (bestand().remove(eintrag.getKey(), eintrag.getValue())) {
                    entfernt++;
                }
            }
            if (entfernt > 0) {
                if (mysql != null) {
                    final java.util.List<IpStrafSchluessel> keys = java.util.List.copyOf(abgelaufen.keySet());
                    abgelaufen.values().forEach(alt -> sichereRevision(alt, alt));
                    ioExecutor.ausfuehren(() -> loescheBatchNachMysql(keys));
                } else {
                    speichern();
                }
                SpeicherTransaktion.protokolliereErfolg(LOG, "Es wurden {} abgelaufene IP-Timeouts bereinigt.", entfernt);
            }
            return entfernt;
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    public Optional<IpTimeoutRecord> timeoutAufheben(String ip, ServerScope scope) {
        if (!SpeicherTransaktion.istGesichert(this)) {
            return dauerhaft(() -> timeoutAufheben(ip, scope));
        }
        String normalisiert = normalisieren(ip);
        if (normalisiert == null) {
            return Optional.empty();
        }
        Objects.requireNonNull(scope, "Der Scope darf nicht null sein.");
        StoreLock.LOCK.writeLock().lock();
        try {
            IpTimeoutRecord entfernt = bestand().remove(IpStrafSchluessel.von(normalisiert, scope));
            if (entfernt != null) {
                if (mysql != null) {
                    sichereRevision(entfernt, entfernt);
                    ioExecutor.ausfuehren(() -> loescheZeileNachMysql(normalisiert, scope));
                } else {
                    speichern();
                }
            }
            return Optional.ofNullable(entfernt);
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    public Optional<IpTimeoutRecord> timeoutAufhebenWenn(String ip, ServerScope scope,
                                                          java.util.function.Predicate<IpTimeoutRecord> bedingung) {
        if (!SpeicherTransaktion.istGesichert(this)) {
            return dauerhaft(() -> timeoutAufhebenWenn(ip, scope, bedingung));
        }
        String normalisiert = normalisieren(ip);
        if (normalisiert == null) {
            return Optional.empty();
        }
        Objects.requireNonNull(scope, "Der Scope darf nicht null sein.");
        Objects.requireNonNull(bedingung, "Die Bedingung darf nicht null sein.");
        StoreLock.LOCK.writeLock().lock();
        try {
            IpStrafSchluessel key = IpStrafSchluessel.von(normalisiert, scope);
            IpTimeoutRecord bestehend = bestand().get(key);
            if (bestehend != null && bedingung.test(bestehend) && bestand().remove(key, bestehend)) {
                if (mysql != null) {
                    sichereRevision(bestehend, bestehend);
                    ioExecutor.ausfuehren(() -> loescheZeileNachMysql(normalisiert, scope));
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

    public Optional<IpTimeoutRecord> ersetzenWenn(String ip, ServerScope scope,
                                                 java.util.function.Predicate<IpTimeoutRecord> bedingung,
                                                 IpTimeoutRecord neu) {
        if (!SpeicherTransaktion.istGesichert(this)) {
            return dauerhaft(() -> ersetzenWenn(ip, scope, bedingung, neu));
        }
        String normalisiert = normalisieren(ip);
        if (normalisiert == null) {
            return Optional.empty();
        }
        Objects.requireNonNull(scope, "Der Scope darf nicht null sein.");
        Objects.requireNonNull(bedingung, "Die Bedingung darf nicht null sein.");
        Objects.requireNonNull(neu, "Der neue IP-Timeout darf nicht null sein.");
        if (!normalisiert.equals(neu.ip())) {
            throw new IllegalArgumentException("Der neue IP-Timeout passt nicht zum Schlüssel " + normalisiert);
        }
        if (!IpStrafSchluessel.von(normalisiert, scope)
                .equals(IpStrafSchluessel.von(neu.ip(), neu.scope()))) {
            throw new IllegalArgumentException("Scope-Wechsel per Edit ist nicht erlaubt.");
        }
        StoreLock.LOCK.writeLock().lock();
        try {
            IpStrafSchluessel key = IpStrafSchluessel.von(normalisiert, scope);
            IpTimeoutRecord bestehend = bestand().get(key);
            if (bestehend != null && bedingung.test(bestehend)
                    && bestand().replace(key, bestehend, neu)) {
                if (mysql != null) {
                    sichereRevision(bestehend, bestehend);
                    final IpTimeoutRecord snapshot = neu;
                    ioExecutor.ausfuehren(() -> upsertZeileNachMysql(snapshot));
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

    public java.util.Collection<IpTimeoutRecord> alle() {
        return List.copyOf(bestand().values());
    }

    public List<IpTimeoutRecord> alleFuer(String ip) {
        String normalisiert = normalisieren(ip);
        if (normalisiert == null) {
            return List.of();
        }
        List<IpTimeoutRecord> treffer = new ArrayList<>();
        for (java.util.Map.Entry<IpStrafSchluessel, IpTimeoutRecord> eintrag : bestand().entrySet()) {
            if (eintrag.getKey().ip().equals(normalisiert) && eintrag.getValue() != null) {
                treffer.add(eintrag.getValue());
            }
        }
        return List.copyOf(treffer);
    }

    public Optional<IpTimeoutRecord> finden(String ip, ServerScope scope) {
        String normalisiert = normalisieren(ip);
        if (normalisiert == null) {
            return Optional.empty();
        }
        Objects.requireNonNull(scope, "Der Scope darf nicht null sein.");
        return Optional.ofNullable(bestand().get(IpStrafSchluessel.von(normalisiert, scope)));
    }

    public Optional<IpTimeoutRecord> findeAbdeckend(String ip, ServerScope ziel, long jetztMillis) {
        String normalisiert = normalisieren(ip);
        if (normalisiert == null) {
            return Optional.empty();
        }
        Objects.requireNonNull(ziel, "Der Ziel-Scope darf nicht null sein.");
        IpTimeoutRecord exakt = null;
        IpTimeoutRecord abdeckend = null;
        for (java.util.Map.Entry<IpStrafSchluessel, IpTimeoutRecord> eintrag : bestand().entrySet()) {
            if (!eintrag.getKey().ip().equals(normalisiert)) {
                continue;
            }
            IpTimeoutRecord kandidat = eintrag.getValue();
            if (kandidat == null || !kandidat.istAktiv(jetztMillis)
                    || !kandidat.scope().decktAb(ziel)) {
                continue;
            }
            if (eintrag.getKey().scope().equals(ziel.speicherwert())) {
                exakt = kandidat;
                break;
            }
            if (abdeckend == null) {
                abdeckend = kandidat;
            }
        }
        return Optional.ofNullable(exakt != null ? exakt : abdeckend);
    }

    public boolean istAbgedeckt(String ip, ServerScope ziel, long jetztMillis) {
        return findeAbdeckend(ip, ziel, jetztMillis).isPresent();
    }

    private void speichern() {
        java.util.Collection<IpTimeoutRecord> snapshot = List.copyOf(bestand().values());
        if (mysql != null) {
            List<IpTimeoutRecord> kopie = List.copyOf(snapshot);
            ioExecutor.ausfuehren(() -> speichereNachMysql(kopie));
            return;
        }
        java.util.List<Object> rohSnapshot = rohQuarantaeneListe;
        Map<String, Object> root = konfigurationErstellen(snapshot, rohSnapshot);
        ioExecutor.ausfuehrenMitSchluessel(datei.getName(), () -> yamlSpeicher.speichern(root, datei));
    }

    public int migrationImport(Collection<IpTimeoutRecord> alle) {
        Objects.requireNonNull(alle, "Die IP-Timeout-Liste darf nicht null sein.");
        if (mysql == null) {
            throw new IllegalStateException("Migration nur im MySQL-Modus möglich.");
        }
        StoreLock.LOCK.writeLock().lock();
        try {
            ConcurrentHashMap<IpStrafSchluessel, IpTimeoutRecord> neu = new ConcurrentHashMap<>();
            for (IpTimeoutRecord timeout : alle) {
                if (timeout == null) {
                    continue;
                }
                neu.put(IpStrafSchluessel.von(timeout.ip(), timeout.scope()), timeout);
            }
            timeouts = neu;
            List<IpTimeoutRecord> snapshot = List.copyOf(neu.values());
            ioExecutor.ausfuehren(() -> speichereNachMysql(snapshot));
            return neu.size();
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    private void sichereRevision(IpTimeoutRecord ziel, IpTimeoutRecord erwartet) {
        if (mysql != null) {
            ioExecutor.ausfuehren(() -> aliase.pruefeRevision(mysql, MysqlSchema.T_IP_TIMEOUTS, "ip",
                    ziel.ip(), ziel.scope().speicherwert(), erwartet, IpTimeoutRepository::zeileLesen));
        }
    }

    private void ladeAusMysql() {
        StoreLock.LOCK.writeLock().lock();
        try {
            ConcurrentHashMap<IpStrafSchluessel, IpTimeoutRecord> tmp = new ConcurrentHashMap<>();
            StrafAliase neu = new StrafAliase();
            try (Connection verbindung = mysql.verbindung();
                 Statement statement = verbindung.createStatement();
                 ResultSet ergebnis = statement.executeQuery(
                         "SELECT ip, scope, grund, ausfuehrer, erstellt_am, ablauf_am"
                                 + " FROM " + MysqlSchema.T_IP_TIMEOUTS)) {
                while (ergebnis.next()) {
                    IpTimeoutRecord timeout = zeileLesen(ergebnis);
                    var key = IpStrafSchluessel.von(timeout.ip(), timeout.scope());
                    if (tmp.putIfAbsent(key, timeout) != null) {
                        throw new IllegalStateException("Mehrere SQL-Zeilen für denselben Strafschlüssel. Altbestand prüfen.");
                    }
                    neu.merke(timeout.ip(), timeout.scope().speicherwert(),
                            ergebnis.getString("ip"), ergebnis.getString("scope"));
                }
            } catch (Exception e) {
                throw new IllegalStateException("IP-Timeouts konnten nicht aus MySQL geladen werden – Start/Reload verweigert (Fail-Closed, kein leerer Bestand).", e);
            }
            aliase = neu;
            timeouts = tmp;
            LOG.info("Es wurden {} IP-Timeouts aus MySQL geladen.", bestand().size());
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    private void speichereNachMysql(Collection<IpTimeoutRecord> snapshot) {
        Connection verbindung = null;
        boolean autoCommit = true;
        try {
            verbindung = mysql.verbindung();
            autoCommit = verbindung.getAutoCommit();
            verbindung.setAutoCommit(false);
            try (Statement loeschen = verbindung.createStatement()) {
                loeschen.execute("DELETE FROM " + MysqlSchema.T_IP_TIMEOUTS);
            }
            try (PreparedStatement einfuegen = verbindung.prepareStatement(
                    "INSERT INTO " + MysqlSchema.T_IP_TIMEOUTS
                            + " (ip, scope, grund, ausfuehrer, erstellt_am, ablauf_am)"
                            + " VALUES (?, ?, ?, ?, ?, ?)")) {
                for (IpTimeoutRecord timeout : snapshot) {
                    if (timeout == null) {
                        continue;
                    }
                    einfuegen.setString(1, timeout.ip());
                    einfuegen.setString(2, timeout.scope().speicherwert());
                    einfuegen.setString(3, timeout.grund());
                    einfuegen.setString(4, timeout.ausfuehrer());
                    einfuegen.setLong(5, timeout.erstelltAm());
                    einfuegen.setLong(6, timeout.ablaufAm());
                    einfuegen.addBatch();
                }
                einfuegen.executeBatch();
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
            LOG.error("IP-Timeouts konnten nicht nach MySQL geschrieben werden.", e);
            throw new IllegalStateException("IP-Timeouts konnten nicht nach MySQL geschrieben werden.", e);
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

    void upsertZeileNachMysql(IpTimeoutRecord timeout) {
        java.util.Objects.requireNonNull(timeout, "Der IP-Timeout darf nicht null sein.");
        try (Connection verbindung = mysql.verbindung();
                PreparedStatement upsert = verbindung.prepareStatement(
                        "INSERT INTO " + MysqlSchema.T_IP_TIMEOUTS
                                + " (ip, scope, grund, ausfuehrer, erstellt_am, ablauf_am)"
                                + " VALUES (?, ?, ?, ?, ?, ?)"
                                + " ON DUPLICATE KEY UPDATE grund = VALUES(grund),"
                                + " ausfuehrer = VALUES(ausfuehrer), erstellt_am = VALUES(erstellt_am),"
                                + " ablauf_am = VALUES(ablauf_am)")) {
            aliase.binde(upsert, timeout.ip(), timeout.scope().speicherwert());
            upsert.setString(3, timeout.grund());
            upsert.setString(4, timeout.ausfuehrer());
            upsert.setLong(5, timeout.erstelltAm());
            upsert.setLong(6, timeout.ablaufAm());
            upsert.executeUpdate();
        } catch (Exception e) {
            LOG.error("IP-Timeout-Zeile für {} konnte nicht nach MySQL geschrieben werden.", timeout.ip(), e);
            throw new IllegalStateException("IP-Timeout-Zeile konnte nicht nach MySQL geschrieben werden.", e);
        }
    }

    void loescheZeileNachMysql(String ip, ServerScope scope) {
        if (ip == null) {
            return;
        }
        java.util.Objects.requireNonNull(scope, "Der Scope darf nicht null sein.");
        try (Connection verbindung = mysql.verbindung();
                PreparedStatement loeschen = verbindung.prepareStatement(
                        "DELETE FROM " + MysqlSchema.T_IP_TIMEOUTS + " WHERE ip = ? AND scope = ?")) {
            aliase.binde(loeschen, ip, scope.speicherwert());
            loeschen.executeUpdate();
        } catch (Exception e) {
            LOG.error("IP-Timeout-Zeile für {} konnte nicht aus MySQL gelöscht werden.", ip, e);
            throw new IllegalStateException("IP-Timeout-Zeile konnte nicht aus MySQL gelöscht werden.", e);
        }
    }

    void loescheBatchNachMysql(java.util.Collection<IpStrafSchluessel> keys) {
        if (keys == null || keys.isEmpty()) {
            return;
        }
        Connection verbindung = null;
        boolean autoCommit = true;
        try {
            verbindung = mysql.verbindung();
            autoCommit = verbindung.getAutoCommit();
            verbindung.setAutoCommit(false);
            try (PreparedStatement loeschen = verbindung.prepareStatement(
                    "DELETE FROM " + MysqlSchema.T_IP_TIMEOUTS + " WHERE ip = ? AND scope = ?")) {
                for (IpStrafSchluessel key : keys) {
                    if (key == null) {
                        continue;
                    }
                    aliase.binde(loeschen, key.ip(), key.scope());
                    loeschen.addBatch();
                }
                loeschen.executeBatch();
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
            LOG.error("IP-Timeout-Batch-Löschung ({} Zeilen) fehlgeschlagen.", keys.size(), e);
            throw new IllegalStateException("IP-Timeout-Batch-Löschung fehlgeschlagen.", e);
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

    private static IpTimeoutRecord zeileLesen(ResultSet ergebnis) throws Exception {
        return new IpTimeoutRecord(ergebnis.getString("ip"),
                ergebnis.getString("grund"),
                ergebnis.getString("ausfuehrer"),
                ergebnis.getLong("erstellt_am"),
                ergebnis.getLong("ablauf_am"),
                StrafAliase.scope(ergebnis.getString("scope")));
    }

    private Map<String, Object> konfigurationErstellen(java.util.Collection<IpTimeoutRecord> eintraege,
                                                      java.util.List<?> rohQuarantaeneListe) {
        Map<String, Object> root = new LinkedHashMap<>();
        List<Object> liste = new ArrayList<>();
        for (IpTimeoutRecord timeout : eintraege) {
            Map<String, Object> eintrag = new LinkedHashMap<>();
            eintrag.put(SCHLUESSEL_IP, timeout.ip());
            eintrag.put(SCHLUESSEL_GRUND, timeout.grund());
            eintrag.put(SCHLUESSEL_AUSFUEHRER, timeout.ausfuehrer());
            eintrag.put(SCHLUESSEL_ERSTELLT_AM, timeout.erstelltAm());
            eintrag.put(SCHLUESSEL_ABLAUF_AM, timeout.ablaufAm());
            eintrag.put(SCHLUESSEL_SCOPE, timeout.scope().speicherwert());
            liste.add(eintrag);
        }
        if (!rohQuarantaeneListe.isEmpty()) {
            root.put(QUARANTAENE, rohQuarantaeneListe);
        }
        root.put(SCHLUESSEL_LISTE, liste);
        return root;
    }

    private String normalisieren(String ip) {
        if (ip == null) {
            return null;
        }
        try {
            return IpBanRecord.kanonisieren(ip);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
