package de.lightrixx.punish.storage;

import de.lightrixx.punish.model.VerstossStufe;
import de.lightrixx.punish.model.WarnRecord;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

public final class WarnRepository {

    private static final Logger LOG = LoggerFactory.getLogger(WarnRepository.class);
    private static final String UNTERORDNER = "warns";
    private static final String SCHLUESSEL_LISTE = "warns";
    private static final String SCHLUESSEL_NUMMER = "nummer";
    private static final String SCHLUESSEL_SPIELER_NAME = "spieler-name";
    private static final String SCHLUESSEL_GRUND = "grund";
    private static final String SCHLUESSEL_AUSFUEHRER = "ausfuehrer";
    private static final String SCHLUESSEL_ERSTELLT_AM = "erstellt-am";

    private record WarnId(UUID uuid, int nummer) { }
    private final Map<WarnId, Long> fristen = new LinkedHashMap<>();
    private static final long FRIST = 60L * 60L * 1000L;
    private static final int MAX_VORMERKUNGEN = 1000;

    private void ladeFristen() {
        fristen.clear();
        long jetzt = System.currentTimeMillis();
        warns.forEach((uuid, liste) -> liste.forEach(warn -> {
            if (warn.vormerkung() != null && warn.istAktiv(jetzt, FRIST)) {
                fristen.put(new WarnId(uuid, warn.nummer()), warn.erstelltAm());
            }
        }));
    }

    private void sichereFristen() {
        SpeicherTransaktion.sichereKarte(fristen, fristen, (vorher, geaendert) -> { });
    }

    public boolean vormerken(UUID uuid, WarnRecord warn, WarnRecord.Vormerkung vormerkung) {
        return dauerhaft(() -> {
            sichereFristen();
            long jetzt = System.currentTimeMillis();
            fristen.values().removeIf(erstellt -> erstellt <= jetzt - FRIST);
            if (fristen.size() >= MAX_VORMERKUNGEN || !warn.istAktiv(jetzt, FRIST)) {
                return false;
            }
            aktualisieren(uuid, warn.nummer(), alt -> alt.mitVormerkung(vormerkung)).orElseThrow();
            fristen.put(new WarnId(uuid, warn.nummer()), warn.erstelltAm());
            return true;
        });
    }

    public void erledigen(UUID uuid, WarnRecord warn) {
        dauerhaft(() -> {
            sichereFristen();
            fristen.remove(new WarnId(uuid, warn.nummer()));
            return aktualisieren(uuid, warn.nummer(), alt -> alt.mitVormerkung(null)).orElseThrow();
        });
    }

    public boolean fristAktiv(WarnRecord warn, long jetzt) {
        return warn.istAktiv(jetzt, FRIST);
    }

    private static String kodiere(WarnRecord warn) {
        var offen = warn.vormerkung();
        if (offen == null) { return null; }
        return offen.schwelle() + ":" + offen.stufe().name() + ":" + offen.silent() + ":" + offen.ausloeser();
    }

    private static WarnRecord.Vormerkung dekodiere(Object wert) {
        if (wert == null) { return null; }
        String[] teile = wert.toString().split(":", 4);
        if (teile.length != 4 || !(teile[2].equals("true") || teile[2].equals("false"))) {
            throw new IllegalArgumentException("Ungültige Warn-Vormerkung.");
        }
        return new WarnRecord.Vormerkung(Integer.parseInt(teile[0]), VerstossStufe.valueOf(teile[1]),
                Boolean.parseBoolean(teile[2]), teile[3]);
    }
    private volatile Map<UUID, List<WarnRecord>> warns = new ConcurrentHashMap<>();

    private volatile ConcurrentHashMap<UUID, List<Object>> rohQuarantaene = new ConcurrentHashMap<>();
    private DateiSicherung.ShardPfade shardPfade = new DateiSicherung.ShardPfade();
    private final File warnsOrdner;
    private final YamlSpeicher yamlSpeicher;
    private final IoExecutor ioExecutor;
    private final MysqlVerbindung mysql;
    private final Nummernstand nummern;

    public WarnRepository(File datenOrdner, YamlSpeicher yamlSpeicher, IoExecutor ioExecutor) {
        Objects.requireNonNull(datenOrdner, "Der Datenordner darf nicht null sein.");
        this.yamlSpeicher = Objects.requireNonNull(yamlSpeicher, "Der YAML-Speicher darf nicht null sein.");
        this.ioExecutor = Objects.requireNonNull(ioExecutor, "Der I/O-Executor darf nicht null sein.");
        this.warnsOrdner = new File(datenOrdner, UNTERORDNER);
        this.mysql = null;
        this.nummern = new Nummernstand(datenOrdner, yamlSpeicher, null, ioExecutor);
    }

    public WarnRepository(MysqlVerbindung mysql, IoExecutor ioExecutor) {
        this.mysql = Objects.requireNonNull(mysql, "Die MySQL-Verbindung darf nicht null sein.");
        this.ioExecutor = Objects.requireNonNull(ioExecutor, "Der I/O-Executor darf nicht null sein.");
        this.warnsOrdner = null;
        this.yamlSpeicher = null;
        this.nummern = new Nummernstand(null, null, mysql, ioExecutor);
    }


    public IoExecutor ioExecutor() {
        return ioExecutor;
    }

    private Map<UUID, List<WarnRecord>> bestand() {
        return SpeicherTransaktion.karte(this, warns);
    }

    public <T> T dauerhaft(java.util.function.Supplier<T> arbeit) {
        return SpeicherTransaktion.ausfuehren(ioExecutor, () -> {
            SpeicherTransaktion.sichereArbeitskarte(this, warns, (vorher, geaendert) -> {
            for (var key : geaendert) {
                persistiere(key);
            }
            }, neu -> warns = neu);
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
                LOG.warn("Warn-Reload ohne Idle-Barriere (Queue={}) – stale-Save-Race möglich.",
                        ioExecutor.anzahlAusstehend());
            }
        } catch (Exception e) {
            LOG.debug("Idle-Wait vor Warn-Reload übersprungen.", e);
        }
        if (mysql != null) {
            ladeAusMysql();
            return;
        }
        StoreLock.LOCK.writeLock().lock();
        try {
            var stand = DateiSicherung.ladeSpielerdateien(warnsOrdner, bestand(), rohQuarantaene, this::ladenDatei);
            warns = stand.eintraege();
            ladeFristen();
            rohQuarantaene = stand.rohdaten();
            shardPfade = stand.pfade();
            LOG.info("Spielerdateien aus {} geladen ({} mit Einträgen, {} schreibgeschützt).",
                    warnsOrdner, warns.size(), shardPfade.gesperrt().size());
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    public record HinzufuegeErgebnis(WarnRecord record, int anzahl) {
    }

    public WarnRecord hinzufuegen(UUID spielerUuid, String spielerName, String grund, String ausfuehrer) {
        return hinzufuegenMitAnzahl(spielerUuid, spielerName, grund, ausfuehrer).record();
    }

    public HinzufuegeErgebnis hinzufuegenMitAnzahl(UUID spielerUuid, String spielerName, String grund, String ausfuehrer) {
        if (!SpeicherTransaktion.istGesichert(this)) {
            return dauerhaft(() -> hinzufuegenMitAnzahl(spielerUuid, spielerName, grund, ausfuehrer));
        }
        Objects.requireNonNull(spielerUuid, "Die Spieler-UUID darf nicht null sein.");
        Objects.requireNonNull(spielerName, "Der Spielername darf nicht null sein.");
        Objects.requireNonNull(grund, "Der Grund darf nicht null sein.");
        Objects.requireNonNull(ausfuehrer, "Der Ausführende darf nicht null sein.");
        StoreLock.LOCK.writeLock().lock();
        try {
            shardPfade.pruefeSchreibzugriff(spielerUuid);
            List<WarnRecord> neueListe = bestand().compute(spielerUuid, (uuid, alte) -> {
                List<WarnRecord> basis = (alte == null) ? List.of() : alte;
                int gueltig = basis.stream().filter(Objects::nonNull)
                        .mapToInt(WarnRecord::nummer).max().orElse(0);
                long gesperrt = Nummernstand.groessteRohnummer(
                        rohQuarantaene.getOrDefault(spielerUuid, List.of()), SCHLUESSEL_NUMMER, Integer.MAX_VALUE);
                int neueNummer = nummern.naechste(UNTERORDNER, spielerUuid, Math.max(gueltig, gesperrt));
                WarnRecord neu = new WarnRecord(neueNummer, spielerName, grund, ausfuehrer,
                        System.currentTimeMillis());
                List<WarnRecord> erweitert = new ArrayList<>(basis);
                erweitert.add(neu);
                return List.copyOf(erweitert);
            });
            WarnRecord neu = Objects.requireNonNull(neueListe.getLast());
            if (mysql != null) {
                final WarnRecord snapshot = neu;
                ioExecutor.ausfuehren(() -> upsertZeileNachMysql(spielerUuid, snapshot));
            } else {
                persistiere(spielerUuid);
            }
            return new HinzufuegeErgebnis(neu, neueListe.size());
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    public Optional<WarnRecord> entfernen(UUID spielerUuid, int nummer) {
        if (!SpeicherTransaktion.istGesichert(this)) {
            return dauerhaft(() -> entfernen(spielerUuid, nummer));
        }
        Objects.requireNonNull(spielerUuid, "Die Spieler-UUID darf nicht null sein.");
        StoreLock.LOCK.writeLock().lock();
        try {
            shardPfade.pruefeSchreibzugriff(spielerUuid);
            nummern.erhalte(UNTERORDNER, spielerUuid, bestand().getOrDefault(spielerUuid, List.of()).stream()
                    .mapToInt(WarnRecord::nummer).max().orElse(0));
            AtomicReference<WarnRecord> entfernt = new AtomicReference<>();
            bestand().computeIfPresent(spielerUuid, (uuid, alte) -> {
                List<WarnRecord> verbleibend = new ArrayList<>();
                for (WarnRecord warn : alte) {
                    if (warn == null) {
                        continue;
                    }
                    if (warn.nummer() == nummer) {
                        entfernt.set(warn);
                    } else {
                        verbleibend.add(warn);
                    }
                }
                return verbleibend.isEmpty() ? null : List.copyOf(verbleibend);
            });
            WarnRecord entfernter = entfernt.get();
            if (entfernter != null) {
                if (entfernter.vormerkung() != null) {
                    sichereFristen();
                    fristen.remove(new WarnId(spielerUuid, nummer));
                }
                if (mysql != null) {
                    ioExecutor.ausfuehren(() -> loescheZeileNachMysql(spielerUuid, nummer));
                } else {
                    persistiere(spielerUuid);
                }
            }
            return Optional.ofNullable(entfernter);
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    public Optional<WarnRecord> bearbeiten(UUID spielerUuid, int nummer, String neuerGrund) {
        Objects.requireNonNull(neuerGrund, "Der neue Grund darf nicht null sein.");
        return dauerhaft(() -> aktualisieren(spielerUuid, nummer, warn -> warn.mitGrund(neuerGrund)));
    }

    private Optional<WarnRecord> aktualisieren(UUID spielerUuid, int nummer,
                                               java.util.function.UnaryOperator<WarnRecord> aenderung) {
        Objects.requireNonNull(spielerUuid, "Die Spieler-UUID darf nicht null sein.");
        StoreLock.LOCK.writeLock().lock();
        try {
            shardPfade.pruefeSchreibzugriff(spielerUuid);
            AtomicReference<WarnRecord> bearbeitet = new AtomicReference<>();
            bestand().computeIfPresent(spielerUuid, (uuid, alte) -> {
                List<WarnRecord> neuListe = new ArrayList<>();
                for (WarnRecord warn : alte) {
                    if (warn == null) {
                        continue;
                    }
                    if (warn.nummer() == nummer) {
                        WarnRecord aktualisiert = aenderung.apply(warn);
                        bearbeitet.set(aktualisiert);
                        neuListe.add(aktualisiert);
                    } else {
                        neuListe.add(warn);
                    }
                }
                return List.copyOf(neuListe);
            });
            WarnRecord bearbeiteter = bearbeitet.get();
            if (bearbeiteter != null) {
                if (mysql != null) {
                    final WarnRecord snapshot = bearbeiteter;
                    ioExecutor.ausfuehren(() -> upsertZeileNachMysql(spielerUuid, snapshot));
                } else {
                    persistiere(spielerUuid);
                }
            }
            return Optional.ofNullable(bearbeiteter);
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    public List<WarnRecord> finden(UUID spielerUuid) {
        Objects.requireNonNull(spielerUuid, "Die Spieler-UUID darf nicht null sein.");
        List<WarnRecord> liste = bestand().get(spielerUuid);
        return liste == null ? List.of() : List.copyOf(liste);
    }

    public int anzahl(UUID spielerUuid) {
        Objects.requireNonNull(spielerUuid, "Die Spieler-UUID darf nicht null sein.");
        List<WarnRecord> liste = bestand().get(spielerUuid);
        return liste == null ? 0 : liste.size();
    }

    public java.util.Map<UUID, List<WarnRecord>> alle() {
        java.util.Map<UUID, List<WarnRecord>> kopie = new java.util.HashMap<>();
        bestand().forEach((uuid, liste) -> {
            if (uuid != null && liste != null && !liste.isEmpty()) {
                kopie.put(uuid, List.copyOf(liste));
            }
        });
        return java.util.Map.copyOf(kopie);
    }

    public int migrationImport(java.util.Map<UUID, List<WarnRecord>> alle) {
        Objects.requireNonNull(alle, "Die Warn-Liste darf nicht null sein.");
        if (mysql == null) {
            throw new IllegalStateException("Migration nur im MySQL-Modus möglich.");
        }
        StoreLock.LOCK.writeLock().lock();
        try {
            ConcurrentHashMap<UUID, List<WarnRecord>> neu = new ConcurrentHashMap<>();
            int anzahl = 0;
            for (java.util.Map.Entry<UUID, List<WarnRecord>> eintrag : alle.entrySet()) {
                if (eintrag.getKey() == null || eintrag.getValue() == null) {
                    continue;
                }
                List<WarnRecord> kopie = List.copyOf(eintrag.getValue());
                if (!kopie.isEmpty()) {
                    neu.put(eintrag.getKey(), kopie);
                    anzahl += kopie.size();
                }
            }
            warns = neu;
            for (java.util.Map.Entry<UUID, List<WarnRecord>> eintrag : neu.entrySet()) {
                final UUID uuid = eintrag.getKey();
                final List<WarnRecord> snapshot = eintrag.getValue();
                ioExecutor.ausfuehren(() -> speichereSpielerNachMysql(uuid, snapshot));
            }
            return anzahl;
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    private void ladeAusMysql() {
        StoreLock.LOCK.writeLock().lock();
        try {
            ConcurrentHashMap<UUID, List<WarnRecord>> tmp = new ConcurrentHashMap<>();
            try (Connection verbindung = mysql.verbindung();
                 Statement statement = verbindung.createStatement();
                 ResultSet ergebnis = statement.executeQuery(
                         "SELECT uuid, nummer, spieler_name, grund, ausfuehrer, erstellt_am, eskalation"
                                 + " FROM " + MysqlSchema.T_WARNS + " ORDER BY uuid, nummer")) {
                while (ergebnis.next()) {
                    try {
                        UUID uuid = UUID.fromString(ergebnis.getString("uuid"));
                        WarnRecord warn = new WarnRecord(ergebnis.getInt("nummer"),
                                ergebnis.getString("spieler_name"),
                                ergebnis.getString("grund"),
                                ergebnis.getString("ausfuehrer"),
                                ergebnis.getLong("erstellt_am"), dekodiere(ergebnis.getString("eskalation")));
                        tmp.computeIfAbsent(uuid, k -> new ArrayList<>()).add(warn);
                    } catch (Exception e) {
                        throw new IllegalStateException("Ungültige Warn-Zeile in MySQL.", e);
                    }
                }
            } catch (Exception e) {
                throw new IllegalStateException("Warns konnten nicht aus MySQL geladen werden – Start/Reload verweigert (Fail-Closed, kein leerer Bestand).", e);
            }
            ConcurrentHashMap<UUID, List<WarnRecord>> fertig = new ConcurrentHashMap<>();
            int gesamt = 0;
            for (java.util.Map.Entry<UUID, List<WarnRecord>> eintrag : tmp.entrySet()) {
                if (!eintrag.getValue().isEmpty()) {
                    fertig.put(eintrag.getKey(), List.copyOf(eintrag.getValue()));
                    gesamt += eintrag.getValue().size();
                }
            }
            warns = fertig;
            ladeFristen();
            LOG.info("Es wurden {} Warns für {} Spieler aus MySQL geladen.", gesamt, bestand().size());
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    void upsertZeileNachMysql(UUID spielerUuid, WarnRecord warn) {
        java.util.Objects.requireNonNull(spielerUuid, "Die Spieler-UUID darf nicht null sein.");
        java.util.Objects.requireNonNull(warn, "Der Warn darf nicht null sein.");
        java.sql.Connection verbindung = null;
        boolean autoCommit = true;
        try {
            verbindung = mysql.verbindung();
            autoCommit = verbindung.getAutoCommit();
            verbindung.setAutoCommit(false);
            try (java.sql.PreparedStatement upsert = verbindung.prepareStatement(
                    "INSERT INTO " + MysqlSchema.T_WARNS
                            + " (uuid, nummer, spieler_name, grund, ausfuehrer, erstellt_am, eskalation)"
                            + " VALUES (?, ?, ?, ?, ?, ?, ?)"
                            + " ON DUPLICATE KEY UPDATE spieler_name = VALUES(spieler_name),"
                            + " grund = VALUES(grund), ausfuehrer = VALUES(ausfuehrer),"
                            + " erstellt_am = VALUES(erstellt_am), eskalation = VALUES(eskalation)")) {
                upsert.setString(1, spielerUuid.toString());
                upsert.setInt(2, warn.nummer());
                upsert.setString(3, warn.spielerName());
                upsert.setString(4, warn.grund());
                upsert.setString(5, warn.ausfuehrer());
                upsert.setLong(6, warn.erstelltAm());
                upsert.setString(7, kodiere(warn));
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
            LOG.error("Warn-Zeile für {} konnte nicht nach MySQL geschrieben werden.", spielerUuid, e);
            throw new IllegalStateException("Warn-Zeile konnte nicht nach MySQL geschrieben werden.", e);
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

    void loescheZeileNachMysql(UUID spielerUuid, int nummer) {
        java.util.Objects.requireNonNull(spielerUuid, "Die Spieler-UUID darf nicht null sein.");
        try (java.sql.Connection verbindung = mysql.verbindung();
                java.sql.PreparedStatement loeschen = verbindung.prepareStatement(
                        "DELETE FROM " + MysqlSchema.T_WARNS + " WHERE uuid = ? AND nummer = ?")) {
            loeschen.setString(1, spielerUuid.toString());
            loeschen.setInt(2, nummer);
            loeschen.executeUpdate();
        } catch (Exception e) {
            LOG.error("Warn-Zeile für {} konnte nicht aus MySQL gelöscht werden.", spielerUuid, e);
            throw new IllegalStateException("Warn-Zeile konnte nicht aus MySQL gelöscht werden.", e);
        }
    }

    private void speichereSpielerNachMysql(UUID spielerUuid, List<WarnRecord> snapshot) {
        Connection verbindung = null;
        boolean autoCommit = true;
        try {
            verbindung = mysql.verbindung();
            autoCommit = verbindung.getAutoCommit();
            verbindung.setAutoCommit(false);
            try (PreparedStatement loeschen = verbindung.prepareStatement(
                    "DELETE FROM " + MysqlSchema.T_WARNS + " WHERE uuid = ?")) {
                loeschen.setString(1, spielerUuid.toString());
                loeschen.executeUpdate();
            }
            if (snapshot != null && !snapshot.isEmpty()) {
                try (PreparedStatement einfuegen = verbindung.prepareStatement(
                        "INSERT INTO " + MysqlSchema.T_WARNS
                                + " (uuid, nummer, spieler_name, grund, ausfuehrer, erstellt_am, eskalation)"
                                + " VALUES (?, ?, ?, ?, ?, ?, ?)")) {
                    for (WarnRecord warn : snapshot) {
                        if (warn == null) {
                            continue;
                        }
                        einfuegen.setString(1, spielerUuid.toString());
                        einfuegen.setInt(2, warn.nummer());
                        einfuegen.setString(3, warn.spielerName());
                        einfuegen.setString(4, warn.grund());
                        einfuegen.setString(5, warn.ausfuehrer());
                        einfuegen.setLong(6, warn.erstelltAm());
                        einfuegen.setString(7, kodiere(warn));
                        einfuegen.addBatch();
                    }
                    einfuegen.executeBatch();
                }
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
            LOG.error("Warns für {} konnten nicht nach MySQL geschrieben werden.", spielerUuid, e);
            throw new IllegalStateException("Warns konnten nicht nach MySQL geschrieben werden.", e);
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

    private void persistiere(UUID spielerUuid) {
        List<WarnRecord> momentan = bestand().get(spielerUuid);
        final List<WarnRecord> snapshot = (momentan == null) ? null : List.copyOf(momentan);
        if (mysql != null) {
            final List<WarnRecord> effektiv = (snapshot == null) ? List.of() : snapshot;
            ioExecutor.ausfuehren(() -> speichereSpielerNachMysql(spielerUuid, effektiv));
            return;
        }
        java.util.List<Object> roh = rohQuarantaene.get(spielerUuid);
        final java.util.List<Object> rohSnapshot = (roh == null) ? java.util.List.of() : List.copyOf(roh);
        final File datei = dateiFuer(spielerUuid);
        if ((snapshot == null || snapshot.isEmpty()) && rohSnapshot.isEmpty()) {
            ioExecutor.ausfuehrenMitSchluessel(datei.getPath(), () -> sichereLoeschung(datei));
        } else {
            final java.util.List<WarnRecord> effektiv =
                    (snapshot == null) ? java.util.List.of() : snapshot;
            final Map<String, Object> daten = konfigurationErstellen(effektiv, rohSnapshot);
            ioExecutor.ausfuehrenMitSchluessel(datei.getPath(), () -> yamlSpeicher.speichern(daten, datei));
        }
    }

    private void sichereLoeschung(File datei) {
        if (!datei.exists()) {
            return;
        }
        java.nio.file.Path quelle = datei.toPath();
        java.nio.file.Path backup = quelle.resolveSibling(
                datei.getName() + ".deleted-" + UUID.randomUUID() + ".bak");
        try {
            DateiSicherung.entferneMitSicherung(quelle, backup);
            DateiSicherung.begrenzeLoeschsicherungen(datei);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Warn-Datei konnte nicht mit Sicherung entfernt werden: " + datei, e);
        }
    }

    private File dateiFuer(UUID spielerUuid) {
        return shardPfade.dateiFuer(warnsOrdner, spielerUuid);
    }

    private List<WarnRecord> ladenDatei(File datei, java.util.List<Object> quarantaene) {
        YamlSpeicher.LadeStatus ladeStatus = YamlSpeicher.status(yamlSpeicher, datei);
        if (ladeStatus.fehler()) {
            return null;
        }
        Map<String, Object> daten = ladeStatus.daten();
        if (daten.containsKey(SCHLUESSEL_LISTE) && !(daten.get(SCHLUESSEL_LISTE) instanceof java.util.List)) {
            LOG.error("Die Warn-Datei {} hat einen unbrauchbaren '{}'-Abschnitt.",
                    datei.getName(), SCHLUESSEL_LISTE);
            return null;
        }
        java.util.List<Object> rohEintraege = Karten.liste(daten, SCHLUESSEL_LISTE);
        List<WarnRecord> ergebnis = new ArrayList<>();
        for (Object rohObj : rohEintraege) {
            Map<String, Object> eintrag = Karten.abschnitt(rohObj);
            if (eintrag == null) {
                LOG.error("Ein Warn-Eintrag in {} ist korrupt (kein Map) und wird QUARANTIERT (nicht gelöscht).",
                        datei.getName());
                if (rohObj != null) {
                    quarantaene.add(rohObj);
                }
                continue;
            }
            try {
                int nummer = Math.toIntExact(Karten.zahl(eintrag, SCHLUESSEL_NUMMER, 0L));
                String spielerName = Karten.text(eintrag, SCHLUESSEL_SPIELER_NAME, "Unbekannt");
                Object grundRoh = eintrag.get(SCHLUESSEL_GRUND);
                if (grundRoh == null) {
                    grundRoh = eintrag.get("text");
                }
                String grund = grundRoh instanceof String wert ? wert : "";
                String ausfuehrer = Karten.text(eintrag, SCHLUESSEL_AUSFUEHRER, "Konsole");
                long erstelltAm = Karten.zahl(eintrag, SCHLUESSEL_ERSTELLT_AM, 0L);
                ergebnis.add(new WarnRecord(nummer, spielerName, grund, ausfuehrer, erstelltAm,
                        dekodiere(eintrag.get("eskalation"))));
            } catch (Exception e) {
                LOG.error("Ein Warn-Eintrag in {} ist korrupt und wird QUARANTIERT (nicht gelöscht). "
                                + "Bitte YAML prüfen/fixen – Eintrag wird bei jedem Save unverändert "
                                + "zurückgeschrieben.",
                        datei.getName(), e);
                quarantaene.add(rohObj);
            }
        }
        return ergebnis;
    }

    private Map<String, Object> konfigurationErstellen(List<WarnRecord> liste, java.util.List<?> rohQuarantaeneListe) {
        Map<String, Object> daten = new LinkedHashMap<>();
        List<Object> eintraege = new ArrayList<>();
        for (WarnRecord warn : liste) {
            Map<String, Object> eintrag = new LinkedHashMap<>();
            eintrag.put(SCHLUESSEL_NUMMER, warn.nummer());
            eintrag.put(SCHLUESSEL_SPIELER_NAME, warn.spielerName());
            eintrag.put(SCHLUESSEL_GRUND, warn.grund());
            eintrag.put(SCHLUESSEL_AUSFUEHRER, warn.ausfuehrer());
            eintrag.put(SCHLUESSEL_ERSTELLT_AM, warn.erstelltAm());
            if (warn.vormerkung() != null) {
                eintrag.put("eskalation", kodiere(warn));
            }
            eintraege.add(eintrag);
        }
        if (rohQuarantaeneListe != null) {
            for (Object roh : rohQuarantaeneListe) {
                if (roh == null) {
                    continue;
                }
                try {
                    eintraege.add(roh);
                } catch (Exception e) {
                    LOG.warn("Quarantäne-Eintrag in {} konnte nicht zurückgeschrieben werden.", SCHLUESSEL_LISTE, e);
                }
            }
        }
        daten.put(SCHLUESSEL_LISTE, eintraege);
        return daten;
    }
}
