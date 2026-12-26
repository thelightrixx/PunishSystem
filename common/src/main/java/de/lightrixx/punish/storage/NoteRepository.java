package de.lightrixx.punish.storage;

import de.lightrixx.punish.model.NoteRecord;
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

public final class NoteRepository {

    private static final Logger LOG = LoggerFactory.getLogger(NoteRepository.class);
    private static final int MAX_NOTIZEN_PRO_SPIELER = 200;
    private static final String UNTERORDNER = "notizen";
    private static final String SCHLUESSEL_LISTE = "notizen";
    private static final String SCHLUESSEL_NUMMER = "nummer";
    private static final String SCHLUESSEL_SPIELER_NAME = "spieler-name";
    private static final String SCHLUESSEL_TEXT = "text";
    private static final String SCHLUESSEL_AUSFUEHRER = "ausfuehrer";
    private static final String SCHLUESSEL_ERSTELLT_AM = "erstellt-am";

    private volatile Map<UUID, List<NoteRecord>> notizen = new ConcurrentHashMap<>();

    private volatile ConcurrentHashMap<UUID, List<Object>> rohQuarantaene = new ConcurrentHashMap<>();
    private DateiSicherung.ShardPfade shardPfade = new DateiSicherung.ShardPfade();
    private final File notizenOrdner;
    private final YamlSpeicher yamlSpeicher;
    private final IoExecutor ioExecutor;
    private final MysqlVerbindung mysql;
    private final Nummernstand nummern;

    public NoteRepository(File datenOrdner, YamlSpeicher yamlSpeicher, IoExecutor ioExecutor) {
        Objects.requireNonNull(datenOrdner, "Der Datenordner darf nicht null sein.");
        this.yamlSpeicher = Objects.requireNonNull(yamlSpeicher, "Das YAML-Werkzeug darf nicht null sein.");
        this.ioExecutor = Objects.requireNonNull(ioExecutor, "Der I/O-Executor darf nicht null sein.");
        this.notizenOrdner = new File(datenOrdner, UNTERORDNER);
        this.mysql = null;
        this.nummern = new Nummernstand(datenOrdner, yamlSpeicher, null, ioExecutor);
    }

    public NoteRepository(MysqlVerbindung mysql, IoExecutor ioExecutor) {
        this.mysql = Objects.requireNonNull(mysql, "Die MySQL-Verbindung darf nicht null sein.");
        this.ioExecutor = Objects.requireNonNull(ioExecutor, "Der I/O-Executor darf nicht null sein.");
        this.notizenOrdner = null;
        this.yamlSpeicher = null;
        this.nummern = new Nummernstand(null, null, mysql, ioExecutor);
    }


    public IoExecutor ioExecutor() {
        return ioExecutor;
    }

    private Map<UUID, List<NoteRecord>> bestand() {
        return SpeicherTransaktion.karte(this, notizen);
    }

    public <T> T dauerhaft(java.util.function.Supplier<T> arbeit) {
        return SpeicherTransaktion.ausfuehren(ioExecutor, () -> {
            SpeicherTransaktion.sichereArbeitskarte(this, notizen, (vorher, geaendert) -> {
            for (var key : geaendert) {
                persistiere(key);
            }
            }, neu -> notizen = neu);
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
                LOG.warn("Notiz-Reload ohne Idle-Barriere (Queue={}) – stale-Save-Race möglich.",
                        ioExecutor.anzahlAusstehend());
            }
        } catch (Exception e) {
            LOG.debug("Idle-Wait vor Notiz-Reload übersprungen.", e);
        }
        if (mysql != null) {
            ladeAusMysql();
            return;
        }
        StoreLock.LOCK.writeLock().lock();
        try {
            var stand = DateiSicherung.ladeSpielerdateien(notizenOrdner, bestand(), rohQuarantaene, this::ladenDatei);
            notizen = stand.eintraege();
            rohQuarantaene = stand.rohdaten();
            shardPfade = stand.pfade();
            LOG.info("Spielerdateien aus {} geladen ({} mit Einträgen, {} schreibgeschützt).",
                    notizenOrdner, notizen.size(), shardPfade.gesperrt().size());
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    public NoteRecord hinzufuegen(UUID spielerUuid, String spielerName, String text, String ausfuehrer) {
        if (!SpeicherTransaktion.istGesichert(this)) {
            return dauerhaft(() -> hinzufuegen(spielerUuid, spielerName, text, ausfuehrer));
        }
        Objects.requireNonNull(spielerUuid, "Die Spieler-UUID darf nicht null sein.");
        Objects.requireNonNull(spielerName, "Der Spielername darf nicht null sein.");
        Objects.requireNonNull(text, "Der Text darf nicht null sein.");
        Objects.requireNonNull(ausfuehrer, "Der Ausführende darf nicht null sein.");
        StoreLock.LOCK.writeLock().lock();
        try {
            shardPfade.pruefeSchreibzugriff(spielerUuid);
            List<NoteRecord> neueListe = bestand().compute(spielerUuid, (uuid, alte) -> {
                List<NoteRecord> basis = (alte == null) ? List.of() : alte;
                int gueltig = basis.stream().filter(Objects::nonNull)
                        .mapToInt(NoteRecord::nummer).max().orElse(0);
                long gesperrt = Nummernstand.groessteRohnummer(
                        rohQuarantaene.getOrDefault(spielerUuid, List.of()), SCHLUESSEL_NUMMER, Integer.MAX_VALUE);
                int neueNummer = nummern.naechste(UNTERORDNER, spielerUuid, Math.max(gueltig, gesperrt));
                NoteRecord neu = new NoteRecord(neueNummer, spielerName, text, ausfuehrer,
                        System.currentTimeMillis());
                List<NoteRecord> erweitert = new ArrayList<>(basis);
                erweitert.add(neu);
                while (erweitert.size() > MAX_NOTIZEN_PRO_SPIELER) {
                    erweitert.remove(0);
                }
                return List.copyOf(erweitert);
            });
            if (neueListe.size() >= MAX_NOTIZEN_PRO_SPIELER) {
                LOG.warn("Notiz-Limit erreicht für {} ({} Einträge, älteste verdrängt).", spielerUuid, neueListe.size());
            }
            persistiere(spielerUuid);
            return Objects.requireNonNull(neueListe.getLast());
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    public Optional<NoteRecord> entfernen(UUID spielerUuid, int nummer) {
        if (!SpeicherTransaktion.istGesichert(this)) {
            return dauerhaft(() -> entfernen(spielerUuid, nummer));
        }
        Objects.requireNonNull(spielerUuid, "Die Spieler-UUID darf nicht null sein.");
        StoreLock.LOCK.writeLock().lock();
        try {
            shardPfade.pruefeSchreibzugriff(spielerUuid);
            nummern.erhalte(UNTERORDNER, spielerUuid, bestand().getOrDefault(spielerUuid, List.of()).stream()
                    .mapToInt(NoteRecord::nummer).max().orElse(0));
            AtomicReference<NoteRecord> entfernt = new AtomicReference<>();
            bestand().computeIfPresent(spielerUuid, (uuid, alte) -> {
                List<NoteRecord> verbleibend = new ArrayList<>();
                for (NoteRecord notiz : alte) {
                    if (notiz == null) {
                        continue;
                    }
                    if (notiz.nummer() == nummer) {
                        entfernt.set(notiz);
                    } else {
                        verbleibend.add(notiz);
                    }
                }
                return verbleibend.isEmpty() ? null : List.copyOf(verbleibend);
            });
            NoteRecord entfernter = entfernt.get();
            if (entfernter != null) {
                persistiere(spielerUuid);
            }
            return Optional.ofNullable(entfernter);
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    public Optional<NoteRecord> bearbeiten(UUID spielerUuid, int nummer, String neuerText) {
        if (!SpeicherTransaktion.istGesichert(this)) {
            return dauerhaft(() -> bearbeiten(spielerUuid, nummer, neuerText));
        }
        Objects.requireNonNull(spielerUuid, "Die Spieler-UUID darf nicht null sein.");
        Objects.requireNonNull(neuerText, "Der neue Text darf nicht null sein.");
        StoreLock.LOCK.writeLock().lock();
        try {
            shardPfade.pruefeSchreibzugriff(spielerUuid);
            AtomicReference<NoteRecord> bearbeitet = new AtomicReference<>();
            bestand().computeIfPresent(spielerUuid, (uuid, alte) -> {
                List<NoteRecord> neuListe = new ArrayList<>();
                for (NoteRecord notiz : alte) {
                    if (notiz == null) {
                        continue;
                    }
                    if (notiz.nummer() == nummer) {
                        NoteRecord aktualisiert = notiz.mitText(neuerText);
                        bearbeitet.set(aktualisiert);
                        neuListe.add(aktualisiert);
                    } else {
                        neuListe.add(notiz);
                    }
                }
                return List.copyOf(neuListe);
            });
            NoteRecord bearbeiteter = bearbeitet.get();
            if (bearbeiteter != null) {
                persistiere(spielerUuid);
            }
            return Optional.ofNullable(bearbeiteter);
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    public List<NoteRecord> finden(UUID spielerUuid) {
        Objects.requireNonNull(spielerUuid, "Die Spieler-UUID darf nicht null sein.");
        List<NoteRecord> liste = bestand().get(spielerUuid);
        return liste == null ? List.of() : List.copyOf(liste);
    }

    public int anzahl(UUID spielerUuid) {
        Objects.requireNonNull(spielerUuid, "Die Spieler-UUID darf nicht null sein.");
        List<NoteRecord> liste = bestand().get(spielerUuid);
        return liste == null ? 0 : liste.size();
    }

    public java.util.Map<UUID, List<NoteRecord>> alle() {
        java.util.Map<UUID, List<NoteRecord>> kopie = new java.util.HashMap<>();
        bestand().forEach((uuid, liste) -> {
            if (uuid != null && liste != null && !liste.isEmpty()) {
                kopie.put(uuid, List.copyOf(liste));
            }
        });
        return java.util.Map.copyOf(kopie);
    }

    public int migrationImport(java.util.Map<UUID, List<NoteRecord>> alle) {
        Objects.requireNonNull(alle, "Die Notiz-Liste darf nicht null sein.");
        if (mysql == null) {
            throw new IllegalStateException("Migration nur im MySQL-Modus möglich.");
        }
        StoreLock.LOCK.writeLock().lock();
        try {
            ConcurrentHashMap<UUID, List<NoteRecord>> neu = new ConcurrentHashMap<>();
            int anzahl = 0;
            for (java.util.Map.Entry<UUID, List<NoteRecord>> eintrag : alle.entrySet()) {
                if (eintrag.getKey() == null || eintrag.getValue() == null) {
                    continue;
                }
                List<NoteRecord> kopie = List.copyOf(eintrag.getValue());
                if (!kopie.isEmpty()) {
                    neu.put(eintrag.getKey(), kopie);
                    anzahl += kopie.size();
                }
            }
            notizen = neu;
            for (java.util.Map.Entry<UUID, List<NoteRecord>> eintrag : neu.entrySet()) {
                final UUID uuid = eintrag.getKey();
                final List<NoteRecord> snapshot = eintrag.getValue();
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
            ConcurrentHashMap<UUID, List<NoteRecord>> tmp = new ConcurrentHashMap<>();
            try (Connection verbindung = mysql.verbindung();
                 Statement statement = verbindung.createStatement();
                 ResultSet ergebnis = statement.executeQuery(
                         "SELECT uuid, nummer, spieler_name, text, ausfuehrer, erstellt_am"
                                 + " FROM " + MysqlSchema.T_NOTIZEN + " ORDER BY uuid, nummer")) {
                while (ergebnis.next()) {
                    try {
                        UUID uuid = UUID.fromString(ergebnis.getString("uuid"));
                        NoteRecord notiz = new NoteRecord(ergebnis.getInt("nummer"),
                                ergebnis.getString("spieler_name"),
                                ergebnis.getString("text"),
                                ergebnis.getString("ausfuehrer"),
                                ergebnis.getLong("erstellt_am"));
                        tmp.computeIfAbsent(uuid, k -> new ArrayList<>()).add(notiz);
                    } catch (Exception e) {
                        LOG.error("Eine Notiz-Zeile ist ungültig und wird übersprungen.", e);
                    }
                }
            } catch (Exception e) {
                throw new IllegalStateException("Notizen konnten nicht aus MySQL geladen werden – Start/Reload verweigert (Fail-Closed, kein leerer Bestand).", e);
            }
            ConcurrentHashMap<UUID, List<NoteRecord>> fertig = new ConcurrentHashMap<>();
            int gesamt = 0;
            for (java.util.Map.Entry<UUID, List<NoteRecord>> eintrag : tmp.entrySet()) {
                if (!eintrag.getValue().isEmpty()) {
                    fertig.put(eintrag.getKey(), List.copyOf(eintrag.getValue()));
                    gesamt += eintrag.getValue().size();
                }
            }
            notizen = fertig;
            LOG.info("Es wurden {} Notizen für {} Spieler aus MySQL geladen.", gesamt, bestand().size());
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    private void speichereSpielerNachMysql(UUID spielerUuid, List<NoteRecord> snapshot) {
        Connection verbindung = null;
        boolean autoCommit = true;
        try {
            verbindung = mysql.verbindung();
            autoCommit = verbindung.getAutoCommit();
            verbindung.setAutoCommit(false);
            try (PreparedStatement loeschen = verbindung.prepareStatement(
                    "DELETE FROM " + MysqlSchema.T_NOTIZEN + " WHERE uuid = ?")) {
                loeschen.setString(1, spielerUuid.toString());
                loeschen.executeUpdate();
            }
            if (snapshot != null && !snapshot.isEmpty()) {
                try (PreparedStatement einfuegen = verbindung.prepareStatement(
                        "INSERT INTO " + MysqlSchema.T_NOTIZEN
                                + " (uuid, nummer, spieler_name, text, ausfuehrer, erstellt_am)"
                                + " VALUES (?, ?, ?, ?, ?, ?)")) {
                    for (NoteRecord notiz : snapshot) {
                        if (notiz == null) {
                            continue;
                        }
                        einfuegen.setString(1, spielerUuid.toString());
                        einfuegen.setInt(2, notiz.nummer());
                        einfuegen.setString(3, notiz.spielerName());
                        einfuegen.setString(4, notiz.text());
                        einfuegen.setString(5, notiz.ausfuehrer());
                        einfuegen.setLong(6, notiz.erstelltAm());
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
            LOG.error("Notizen für {} konnten nicht nach MySQL geschrieben werden.", spielerUuid, e);
            throw new IllegalStateException("Notizen konnten nicht nach MySQL geschrieben werden.", e);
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
        List<NoteRecord> momentan = bestand().get(spielerUuid);
        final List<NoteRecord> snapshot = (momentan == null) ? null : List.copyOf(momentan);
        if (mysql != null) {
            final List<NoteRecord> effektiv = (snapshot == null) ? List.of() : snapshot;
            ioExecutor.ausfuehren(() -> speichereSpielerNachMysql(spielerUuid, effektiv));
            return;
        }
        java.util.List<Object> roh = rohQuarantaene.get(spielerUuid);
        final java.util.List<Object> rohSnapshot = (roh == null) ? java.util.List.of() : List.copyOf(roh);
        final File datei = dateiFuer(spielerUuid);
        if ((snapshot == null || snapshot.isEmpty()) && rohSnapshot.isEmpty()) {
            ioExecutor.ausfuehrenMitSchluessel(datei.getPath(), () -> sichereLoeschung(datei));
        } else {
            final java.util.List<NoteRecord> effektiv =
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
            throw new IllegalStateException("Notiz-Datei konnte nicht mit Sicherung entfernt werden: " + datei, e);
        }
    }

    private File dateiFuer(UUID spielerUuid) {
        return shardPfade.dateiFuer(notizenOrdner, spielerUuid);
    }

    private List<NoteRecord> ladenDatei(File datei, java.util.List<Object> quarantaene) {
        YamlSpeicher.LadeStatus ladeStatus = YamlSpeicher.status(yamlSpeicher, datei);
        if (ladeStatus.fehler()) {
            return null;
        }
        Map<String, Object> daten = ladeStatus.daten();
        if (daten.containsKey(SCHLUESSEL_LISTE) && !(daten.get(SCHLUESSEL_LISTE) instanceof java.util.List)) {
            LOG.error("Die Notiz-Datei {} hat einen unbrauchbaren '{}'-Abschnitt.",
                    datei.getName(), SCHLUESSEL_LISTE);
            return null;
        }
        java.util.List<Object> rohEintraege = Karten.liste(daten, SCHLUESSEL_LISTE);
        List<NoteRecord> ergebnis = new ArrayList<>();
        for (Object rohObj : rohEintraege) {
            Map<String, Object> eintrag = Karten.abschnitt(rohObj);
            if (eintrag == null) {
                LOG.error("Ein Notiz-Eintrag in {} ist korrupt (kein Map) und wird QUARANTIERT (nicht gelöscht).",
                        datei.getName());
                if (rohObj != null) {
                    quarantaene.add(rohObj);
                }
                continue;
            }
            try {
                int nummer = Math.toIntExact(Karten.zahl(eintrag, SCHLUESSEL_NUMMER, 0L));
                String spielerName = eintrag.get(SCHLUESSEL_SPIELER_NAME) instanceof String wert ? wert : "Unbekannt";

                Object textRoh = eintrag.get(SCHLUESSEL_TEXT);
                if (textRoh == null) {
                    textRoh = eintrag.get("grund");
                }
                String text = textRoh instanceof String wert ? wert : "";
                String ausfuehrer = eintrag.get(SCHLUESSEL_AUSFUEHRER) instanceof String wert ? wert : "Konsole";
                long erstelltAm = eintrag.get(SCHLUESSEL_ERSTELLT_AM) instanceof Number zahl ? zahl.longValue() : 0L;
                ergebnis.add(new NoteRecord(nummer, spielerName, text, ausfuehrer, erstelltAm));
            } catch (Exception e) {
                LOG.error("Ein Notiz-Eintrag in {} ist korrupt und wird QUARANTIERT (nicht gelöscht). "
                                + "Bitte YAML prüfen/fixen – Eintrag wird bei jedem Save unverändert "
                                + "zurückgeschrieben.",
                        datei.getName(), e);
                quarantaene.add(rohObj);
            }
        }
        return ergebnis;
    }

    private Map<String, Object> konfigurationErstellen(List<NoteRecord> liste, java.util.List<?> rohQuarantaeneListe) {
        Map<String, Object> daten = new LinkedHashMap<>();
        List<Object> eintraege = new ArrayList<>();
        for (NoteRecord notiz : liste) {
            Map<String, Object> eintrag = new LinkedHashMap<>();
            eintrag.put(SCHLUESSEL_NUMMER, notiz.nummer());
            eintrag.put(SCHLUESSEL_SPIELER_NAME, notiz.spielerName());
            eintrag.put(SCHLUESSEL_TEXT, notiz.text());
            eintrag.put(SCHLUESSEL_AUSFUEHRER, notiz.ausfuehrer());
            eintrag.put(SCHLUESSEL_ERSTELLT_AM, notiz.erstelltAm());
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
