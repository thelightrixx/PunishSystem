package de.lightrixx.punish.storage;

import de.lightrixx.punish.model.HistoryEntry;
import de.lightrixx.punish.model.HistoryEreignis;
import de.lightrixx.punish.model.HistoryType;
import de.lightrixx.punish.model.IpBanRecord;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.storage.mysql.MysqlVerbindung;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

public final class HistoryRepository {

    private static final Logger LOG = LoggerFactory.getLogger(HistoryRepository.class);

    private static final int MAX_EINTRAEGE_PRO_ZIEL = 1000;

    private volatile Map<UUID, List<HistoryEntry>> eintraege = new ConcurrentHashMap<>();

    private volatile ConcurrentHashMap<UUID, List<Object>> rohQuarantaene = new ConcurrentHashMap<>();
    private final AtomicLong zaehler = new AtomicLong(0);
    private final List<Consumer<HistoryEreignis>> beobachter =
            new CopyOnWriteArrayList<>();
    private final List<BiConsumer<UUID, HistoryEntry>> aktionsSammler =
            new CopyOnWriteArrayList<>();

    /** Nur interne Sammlung für dieselbe Speicheraktion; externe Rückmeldungen bleiben verzögert. */
    public void aktionsSammlerHinzufuegen(BiConsumer<UUID, HistoryEntry> sammler) {
        aktionsSammler.add(Objects.requireNonNull(sammler));
    }

    public void beobachterHinzufuegen(BiConsumer<UUID, HistoryEntry> beobachter) {
        Objects.requireNonNull(beobachter);
        this.beobachter.add(e -> beobachter.accept(e.uuid(), e.eintrag()));
    }

    public void ereignisBeobachterHinzufuegen(Consumer<HistoryEreignis> beobachter) {
        this.beobachter.add(Objects.requireNonNull(beobachter));
    }

    private void meldeNeu(UUID uuid, HistoryEntry eintrag, boolean silent) {
        for (var sammler : aktionsSammler) {
            sammler.accept(uuid, eintrag);
        }
        var ereignis = new HistoryEreignis(uuid, eintrag, silent);
        if (!SpeicherTransaktion.verzoegere(() -> meldeBestaetigt(ereignis))) {
            meldeBestaetigt(ereignis);
        }
    }

    private void meldeBestaetigt(HistoryEreignis ereignis) {
        for (var beobachter : beobachter) {
            try {
                beobachter.accept(ereignis);
            } catch (RuntimeException e) {
                LOG.error("History-Beobachter für Eintrag {} fehlgeschlagen.", ereignis.eintrag().id(), e);
            }
        }
    }

    private DateiSicherung.ShardPfade shardPfade = new DateiSicherung.ShardPfade();
    private final File historyOrdner;
    private final VerlaufYaml yaml;
    private final IoExecutor ioExecutor;
    private final VerlaufMysql mysql;
    private final Nummernstand nummern;

    public HistoryRepository(File datenOrdner, YamlSpeicher yamlSpeicher, IoExecutor ioExecutor) {
        Objects.requireNonNull(datenOrdner, "Der Datenordner darf nicht null sein.");
        Objects.requireNonNull(yamlSpeicher, "Das YAML-Werkzeug darf nicht null sein.");
        this.ioExecutor = Objects.requireNonNull(ioExecutor, "Der I/O-Executor darf nicht null sein.");
        this.historyOrdner = new File(datenOrdner, "history");
        this.mysql = null;
        this.yaml = new VerlaufYaml(historyOrdner, yamlSpeicher, zaehler);
        this.nummern = new Nummernstand(datenOrdner, yamlSpeicher, null, ioExecutor);
    }

    public HistoryRepository(MysqlVerbindung mysql, IoExecutor ioExecutor) {
        this.mysql = new VerlaufMysql(Objects.requireNonNull(mysql, "Die MySQL-Verbindung darf nicht null sein."));
        this.ioExecutor = Objects.requireNonNull(ioExecutor, "Der I/O-Executor darf nicht null sein.");
        this.historyOrdner = null;
        this.yaml = null;
        this.nummern = new Nummernstand(null, null, mysql, ioExecutor);
    }


    public IoExecutor ioExecutor() {
        return ioExecutor;
    }

    private Map<UUID, List<HistoryEntry>> bestand() {
        return SpeicherTransaktion.karte(this, eintraege);
    }

    public <T> T dauerhaft(Supplier<T> arbeit) {
        return SpeicherTransaktion.ausfuehren(ioExecutor, () -> {
            SpeicherTransaktion.sichereArbeitskarte(this, eintraege, (vorher, geaendert) -> {
            for (var key : geaendert) {
                persistiere(key);
            }
            }, neu -> eintraege = neu);
            return arbeit.get();
        });
    }

    public boolean istMysql() {
        return mysql != null;
    }

    public void laden() {
        boolean idle = false;
        try {
            idle = ioExecutor.warteAufIdle(5, TimeUnit.SECONDS);
        } catch (RuntimeException e) {
            LOG.debug("Idle-Wait vor History-Reload übersprungen.", e);
        }
        if (!idle) {
            LOG.warn("History-Reload ohne Idle-Barriere (Queue={}) – stale-Save-Race möglich, lade trotzdem.",
                    ioExecutor.anzahlAusstehend());
        }
        if (mysql != null) {
            ladeAusMysql();
            return;
        }
        StoreLock.LOCK.writeLock().lock();
        try {
            var stand = DateiSicherung.ladeSpielerdateien(historyOrdner, bestand(), rohQuarantaene, yaml::ladenDatei);
            eintraege = stand.eintraege();
            rohQuarantaene = stand.rohdaten();
            shardPfade = stand.pfade();
            long maximaleId = eintraege.values().stream().flatMap(List::stream)
                    .mapToLong(HistoryEntry::id).max().orElse(0);
            long archivMax = archivEintraege().values().stream().flatMap(List::stream)
                    .mapToLong(HistoryEntry::id).max().orElse(0);
            zaehler.updateAndGet(aktuell -> Math.max(aktuell, Math.max(maximaleId, archivMax)));
            LOG.info("Spielerdateien aus {} geladen ({} mit Einträgen, {} schreibgeschützt).",
                    historyOrdner, eintraege.size(), shardPfade.gesperrt().size());
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    public void hinzufuegen(HistoryEntry eintrag, UUID schluessel) {
        Objects.requireNonNull(eintrag, "Der History-Eintrag darf nicht null sein.");
        Objects.requireNonNull(schluessel, "Der Schlüssel darf nicht null sein.");
        hinzufuegenIntern(eintrag, schluessel);
    }

    public void hinzufuegen(HistoryEntry eintrag) {
        Objects.requireNonNull(eintrag, "Der History-Eintrag darf nicht null sein.");
        UUID schluessel = schluesselFuer(eintrag.ziel());
        hinzufuegenIntern(eintrag, schluessel);
    }

    public boolean warteAufPersistenz(long timeout, TimeUnit einheit) {
        return ioExecutor.warteAufIdle(timeout, einheit);
    }

    private void hinzufuegenIntern(HistoryEntry eintrag, UUID schluessel) {
        if (!SpeicherTransaktion.istGesichert(this)) {
            dauerhaft(() -> { hinzufuegenIntern(eintrag, schluessel); return null; });
            return;
        }

        boolean istAufhebung = eintrag.typ().istAufhebung();

        StoreLock.LOCK.writeLock().lock();
        try {
            shardPfade.pruefeSchreibzugriff(schluessel);
            if (eintrag.id() > zaehler.get()) {
                zaehler.set(nummern.historie(eintrag.id(), false));
            }
            final List<HistoryEntry> altSnapshot = List.copyOf(
                    bestand().getOrDefault(schluessel, List.of()).stream()
                            .filter(Objects::nonNull).toList());
            bestand().compute(schluessel, (schluesselWert, alte) -> {
                List<HistoryEntry> basis = (alte == null) ? List.of() : alte;
                List<HistoryEntry> aktualisiert = new ArrayList<>(basis.size() + 1);

                for (HistoryEntry bestehend : basis) {
                    if (bestehend == null) {
                        continue;
                    }
                    if (istAufhebung && wirdAufgehobenVon(bestehend, eintrag.typ(), eintrag.scope())) {
                        aktualisiert.add(bestehend.mitAktiv(false));
                    } else {
                        aktualisiert.add(bestehend);
                    }
                }

                aktualisiert.add(eintrag);

                return List.copyOf(aktualisiert);
            });
            if (mysql != null) {
                final List<HistoryEntry> neuListe = bestand().getOrDefault(schluessel, List.of());
                final Set<Long> deaktiviert = deaktivierteIds(altSnapshot, neuListe);
                final HistoryEntry neuEintrag = eintrag;
                ioExecutor.ausfuehren(() -> mysql.fuegeHinzu(schluessel, neuEintrag, deaktiviert));
            }
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }

        behandleUeberschuss(schluessel);
        if (mysql == null) {
            persistiere(schluessel);
        }
    }

    public void hinzufuegenNeu(HistoryType typ, String ausfuehrer, UUID zielUuid,
                               String zielName, String grund, Long ablauf) {
        hinzufuegenNeu(typ, ausfuehrer, zielUuid, zielName, grund, ablauf,
                ServerScope.UNBEKANNT_WERT, ServerScope.UNBEKANNT_WERT);
    }

    public void hinzufuegenNeu(HistoryType typ, String ausfuehrer, UUID zielUuid,
                               String zielName, String grund, Long ablauf,
                               String scope, String herkunft) {
        hinzufuegenNeu(typ, ausfuehrer, zielUuid, zielName, grund, ablauf, scope, herkunft, false);
    }

    public void hinzufuegenNeu(HistoryType typ, String ausfuehrer, UUID zielUuid,
                               String zielName, String grund, Long ablauf,
                               String scope, String herkunft, boolean silent) {
        if (!SpeicherTransaktion.istGesichert(this)) {
            dauerhaft(() -> { hinzufuegenNeu(typ, ausfuehrer, zielUuid, zielName, grund, ablauf, scope, herkunft, silent); return null; });
            return;
        }
        Objects.requireNonNull(typ, "Der History-Typ darf nicht null sein.");
        Objects.requireNonNull(ausfuehrer, "Der Ausführende darf nicht null sein.");
        Objects.requireNonNull(zielUuid, "Die Ziel-UUID darf nicht null sein.");
        Objects.requireNonNull(zielName, "Der Zielname darf nicht null sein.");
        StoreLock.LOCK.writeLock().lock();
        HistoryEntry eintrag;
        try {
            long id = nummern.historie(zaehler.get(), true);
            zaehler.set(id);
            long zeitstempel = System.currentTimeMillis();
            Long sichererAblauf = ablauf;
            if (sichererAblauf != null && sichererAblauf <= zeitstempel) {
                sichererAblauf = zeitstempel + 1L;
            }
            eintrag = new HistoryEntry(id, typ, ausfuehrer, zielName,
                    grund == null ? "" : grund, zeitstempel, sichererAblauf, true,
                    scope, herkunft);
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
        hinzufuegenIntern(eintrag, zielUuid);
        meldeNeu(zielUuid, eintrag, silent);
    }

    public void hinzufuegenNeu(HistoryType typ, String ausfuehrer, String ziel,
                               String grund, Long ablauf) {
        hinzufuegenNeu(typ, ausfuehrer, ziel, grund, ablauf,
                ServerScope.UNBEKANNT_WERT, ServerScope.UNBEKANNT_WERT);
    }

    public void hinzufuegenNeu(HistoryType typ, String ausfuehrer, String ziel,
                               String grund, Long ablauf, String scope, String herkunft) {
        hinzufuegenNeu(typ, ausfuehrer, ziel, grund, ablauf, scope, herkunft, false);
    }

    public void hinzufuegenNeu(HistoryType typ, String ausfuehrer, String ziel,
                               String grund, Long ablauf, String scope, String herkunft, boolean silent) {
        if (!SpeicherTransaktion.istGesichert(this)) {
            dauerhaft(() -> { hinzufuegenNeu(typ, ausfuehrer, ziel, grund, ablauf, scope, herkunft, silent); return null; });
            return;
        }
        Objects.requireNonNull(typ, "Der History-Typ darf nicht null sein.");
        Objects.requireNonNull(ausfuehrer, "Der Ausführende darf nicht null sein.");
        Objects.requireNonNull(ziel, "Das Ziel darf nicht null sein.");
        UUID schluessel = schluesselFuer(ziel);
        StoreLock.LOCK.writeLock().lock();
        HistoryEntry eintrag;
        try {
            long id = nummern.historie(zaehler.get(), true);
            zaehler.set(id);
            long zeitstempel = System.currentTimeMillis();
            Long sichererAblauf = ablauf;
            if (sichererAblauf != null && sichererAblauf <= zeitstempel) {
                sichererAblauf = zeitstempel + 1L;
            }
            eintrag = new HistoryEntry(id, typ, ausfuehrer, ziel,
                    grund == null ? "" : grund, zeitstempel, sichererAblauf, true,
                    scope, herkunft);
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
        hinzufuegenIntern(eintrag, schluessel);
        meldeNeu(schluessel, eintrag, silent);
    }

    public List<HistoryEntry> finden(UUID schluessel, int limit) {
        Objects.requireNonNull(schluessel, "Der Schlüssel darf nicht null sein.");
        if (limit <= 0) return List.of();
        List<HistoryEntry> liste = bestand().get(schluessel);
        if (liste == null || liste.isEmpty()) return List.of();
        return VerlaufsAuswahl.neueste(liste, limit);
    }

    public List<HistoryEntry> findeAlle(int limit) {
        if (limit <= 0) return List.of();
        int cap = Math.min(limit, 5000);
        return VerlaufsAuswahl.global(bestand().values(), cap, cap).eintraege();
    }

    public record Seite(List<HistoryEntry> eintraege, int anzahl, int seite, int seiten) {
    }

    public Seite findeSeite(int seite, int groesse, int limit) {
        int cap = Math.clamp(limit, 1, 5000);
        int seitenGroesse = Math.clamp(groesse, 1, cap);
        int auswahlLimit = (int) Math.min(cap, (long) Math.max(1, seite) * seitenGroesse);
        var treffer = VerlaufsAuswahl.global(bestand().values(), auswahlLimit, cap);
        int anzahl = treffer.anzahl();
        int seiten = Math.max(1, (anzahl + seitenGroesse - 1) / seitenGroesse);
        int aktuelleSeite = Math.clamp(seite, 1, seiten);
        int von = (aktuelleSeite - 1) * seitenGroesse;
        var auswahl = treffer.eintraege();
        return new Seite(List.copyOf(auswahl.subList(von, Math.min(von + seitenGroesse, anzahl))),
                anzahl, aktuelleSeite, seiten);
    }

    public int anzahlFuer(UUID schluessel) {
        Objects.requireNonNull(schluessel, "Der Schlüssel darf nicht null sein.");
        var liste = bestand().get(schluessel);
        return liste == null ? 0 : liste.size();
    }

    public void fuerJedenSeit(long seit, Consumer<HistoryEntry> auswertung) {
        Objects.requireNonNull(auswertung, "Die Auswertung darf nicht null sein.");
        for (var liste : bestand().values()) {
            for (var eintrag : liste) {
                if (eintrag != null && eintrag.zeitstempel() >= seit) {
                    auswertung.accept(eintrag);
                }
            }
        }
    }

    private UUID schluesselFuer(String ziel) {
        try {
            return UUID.fromString(ziel);
        } catch (IllegalArgumentException e) {
            return UUID.nameUUIDFromBytes(ziel.getBytes(StandardCharsets.UTF_8));
        }
    }

    private boolean wirdAufgehobenVon(HistoryEntry bestehend, HistoryType aufhebung,
                                      String aufhebungScope) {
        if (!bestehend.aktiv()) return false;
        ServerScope bestehenderScope = bestehend.scopeAlsObjekt();
        ServerScope endScope = ServerScope.ausSpeicherwert(aufhebungScope);
        // Auto-Banns wurden schon vor der expliziten Kennzeichnung netzweit vollzogen.
        boolean gleicherAutoScope = bestehend.typ() == HistoryType.AUTO_BANN
                && bestehenderScope.typ() != ServerScope.Typ.SERVER
                && endScope.typ() != ServerScope.Typ.SERVER;
        if (aufhebung != HistoryType.RESET
                && !bestehenderScope.equals(endScope) && !gleicherAutoScope) {
            return false;
        }
        return switch (aufhebung) {
            case PARDON, PARDON_ALL -> bestehend.typ() == HistoryType.BAN
                    || bestehend.typ() == HistoryType.BAN_EDIT
                    || bestehend.typ() == HistoryType.PERMABANN
                    || bestehend.typ() == HistoryType.AUTO_BANN
                    || bestehend.typ() == HistoryType.BAN_ALL;
            case BAN_EDIT -> bestehend.typ() == HistoryType.BAN
                    || bestehend.typ() == HistoryType.BAN_EDIT
                    || bestehend.typ() == HistoryType.PERMABANN
                    || bestehend.typ() == HistoryType.BAN_ALL;
            case MUTE_EDIT -> bestehend.typ() == HistoryType.MUTE
                    || bestehend.typ() == HistoryType.MUTE_EDIT
                    || bestehend.typ() == HistoryType.MUTE_ALL;
            case TIMEOUT_EDIT -> bestehend.typ() == HistoryType.TIMEOUT
                    || bestehend.typ() == HistoryType.TIMEOUT_EDIT
                    || bestehend.typ() == HistoryType.TIMEOUT_ALL;
            case IP_BAN_EDIT -> bestehend.typ() == HistoryType.BAN_IP
                    || bestehend.typ() == HistoryType.IP_BAN_EDIT;
            case UNMUTE, UNMUTE_ALL -> bestehend.typ() == HistoryType.MUTE
                    || bestehend.typ() == HistoryType.MUTE_EDIT
                    || bestehend.typ() == HistoryType.MUTE_ALL;
            case UNTIMEOUT, UNTIMEOUT_ALL -> bestehend.typ() == HistoryType.TIMEOUT
                    || bestehend.typ() == HistoryType.TIMEOUT_EDIT
                    || bestehend.typ() == HistoryType.TIMEOUT_ALL;
            case UNFREEZE -> bestehend.typ() == HistoryType.FREEZE;
            case UNBAN_IP -> bestehend.typ() == HistoryType.BAN_IP
                    || bestehend.typ() == HistoryType.IP_BAN_EDIT;
            case IP_UNMUTE -> bestehend.typ() == HistoryType.IP_MUTE
                    || bestehend.typ() == HistoryType.IP_MUTE_EDIT;
            case IP_MUTE_EDIT -> bestehend.typ() == HistoryType.IP_MUTE
                    || bestehend.typ() == HistoryType.IP_MUTE_EDIT;
            case IP_UNTIMEOUT -> bestehend.typ() == HistoryType.IP_TIMEOUT
                    || bestehend.typ() == HistoryType.IP_TIMEOUT_EDIT;
            case IP_TIMEOUT_EDIT -> bestehend.typ() == HistoryType.IP_TIMEOUT
                    || bestehend.typ() == HistoryType.IP_TIMEOUT_EDIT;
            case AUTO_PARDON, AUTO_BANN_EXPIRED -> bestehend.typ() == HistoryType.AUTO_BANN;
            case RESET -> bestehend.typ() == HistoryType.AUTO_BANN
                    || bestehend.typ() == HistoryType.VERSTOSS_ADD
                    || bestehend.typ() == HistoryType.VERSTOSS_EDIT
                    || bestehend.typ() == HistoryType.VERSTOSS_REMOVE;
            default -> false;
        };
    }

    public Map<UUID, List<HistoryEntry>> alleSchluessel() {
        Map<UUID, List<HistoryEntry>> kopie = new HashMap<>();
        bestand().forEach((schluessel, liste) -> {
            if (schluessel != null && liste != null && !liste.isEmpty()) {
                kopie.put(schluessel, List.copyOf(liste));
            }
        });
        return Map.copyOf(kopie);
    }

    public Optional<UUID> schluesselFuer(HistoryEntry eintrag) {
        Objects.requireNonNull(eintrag);
        return bestand().entrySet().stream().filter(paar -> paar.getValue().contains(eintrag))
                .map(Map.Entry::getKey).findFirst();
    }

    public Map<UUID, List<HistoryEntry>> archivEintraege() {
        if (mysql != null) {
            return mysql.archivEintraege();
        }
        return yaml.archivEintraege();
    }

    public int migrationImport(Map<UUID, List<HistoryEntry>> alle) {
        Objects.requireNonNull(alle, "Die History-Liste darf nicht null sein.");
        if (mysql == null) {
            throw new IllegalStateException("Migration nur im MySQL-Modus möglich.");
        }
        StoreLock.LOCK.writeLock().lock();
        try {
            ConcurrentHashMap<UUID, List<HistoryEntry>> neu = new ConcurrentHashMap<>();
            long maxId = 0L;
            int anzahl = 0;
            for (Map.Entry<UUID, List<HistoryEntry>> eintrag : alle.entrySet()) {
                if (eintrag.getKey() == null || eintrag.getValue() == null
                        || eintrag.getValue().isEmpty()) {
                    continue;
                }
                List<HistoryEntry> kopie = List.copyOf(eintrag.getValue());
                neu.put(eintrag.getKey(), kopie);
                anzahl += kopie.size();
                for (HistoryEntry history : kopie) {
                    if (history != null && history.id() > maxId) {
                        maxId = history.id();
                    }
                }
            }
            eintraege = neu;
            zaehler.set(Math.max(zaehler.get(), maxId));
            for (Map.Entry<UUID, List<HistoryEntry>> eintrag : neu.entrySet()) {
                final UUID schluessel = eintrag.getKey();
                final List<HistoryEntry> snapshot = eintrag.getValue();
                ioExecutor.ausfuehren(() -> mysql.speichereAkte(schluessel, snapshot));
            }
            return anzahl;
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    public int migrationImportArchiv(Map<UUID, List<HistoryEntry>> alle) {
        Objects.requireNonNull(alle, "Das History-Archiv darf nicht null sein.");
        if (mysql == null) {
            throw new IllegalStateException("Migration nur im MySQL-Modus möglich.");
        }
        return mysql.importiereArchiv(alle);
    }

    private void ladeAusMysql() {
        StoreLock.LOCK.writeLock().lock();
        try {
            var geladen = mysql.laden();
            zaehler.accumulateAndGet(geladen.maximaleId(), Math::max);
            eintraege = geladen.eintraege();
            LOG.info("Es wurden {} History-Einträge aus MySQL geladen. Die nächste ID ist {}.",
                    geladen.anzahl(), zaehler.get() + 1);
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    public static final long IP_RETENTION_MILLIS_DEFAULT = 90L * 24L * 60L * 60L * 1000L;

    public int anonymisiereAbgelaufeneIps(long jetztMillis, long fristMillis) {
        if (!SpeicherTransaktion.istGesichert(this)) {
            return dauerhaft(() -> anonymisiereAbgelaufeneIps(jetztMillis, fristMillis));
        }
        if (fristMillis <= 0) {
            return 0;
        }
        StoreLock.LOCK.writeLock().lock();
        try {
            int geaendert = 0;
            List<HistoryEntry> alteIps = new ArrayList<>();
            Map<UUID, List<HistoryEntry>> betroffen = new HashMap<>();
            for (Map.Entry<UUID, List<HistoryEntry>> eintrag : bestand().entrySet()) {
                if (eintrag.getKey() == null || eintrag.getValue() == null) {
                    continue;
                }
                List<HistoryEntry> neuListe = new ArrayList<>(eintrag.getValue().size());
                boolean shardGeaendert = false;
                for (HistoryEntry history : eintrag.getValue()) {
                    if (history == null) {
                        continue;
                    }
                    if (istIpEintrag(history) && jetztMillis - history.zeitstempel() > fristMillis
                            && !history.ziel().equals("anonymisiert (DSGVO)")) {
                        alteIps.add(history);
                        neuListe.add(new HistoryEntry(history.id(), history.typ(), history.ausfuehrer(),
                                "anonymisiert (DSGVO)", history.grund(), history.zeitstempel(),
                                history.ablauf(), history.aktiv(), history.scope(), history.herkunft()));
                        shardGeaendert = true;
                        geaendert++;
                    } else {
                        neuListe.add(history);
                    }
                }
                if (shardGeaendert) {
                    betroffen.put(eintrag.getKey(), List.copyOf(neuListe));
                }
            }
            for (Map.Entry<UUID, List<HistoryEntry>> eintrag : betroffen.entrySet()) {
                shardPfade.pruefeSchreibzugriff(eintrag.getKey());
                bestand().put(eintrag.getKey(), eintrag.getValue());
                if (mysql == null) { persistiere(eintrag.getKey()); }
            }
            if (mysql != null && !alteIps.isEmpty()) {
                ioExecutor.ausfuehren(() -> mysql.bereinigeIpZeilen(alteIps, false));
            }
            if (geaendert > 0) {
                SpeicherTransaktion.protokolliereErfolg(LOG, "History-IP-Retention: {} Einträge (> {} Tage) anonymisiert.",
                        geaendert, fristMillis / (24L * 60L * 60L * 1000L));
            }
            return geaendert;
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    static boolean istIpEintrag(HistoryEntry eintrag) {
        if (eintrag == null || eintrag.ziel() == null || eintrag.ziel().isBlank()) {
            return false;
        }
        String ziel = eintrag.ziel().trim();
        if (ziel.equals("anonymisiert (DSGVO)")) {
            return false;
        }
        try {
            IpBanRecord.kanonisieren(ziel);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public Set<Long> ipEintragsNummern(String ip) {
        String kanonisch = kanonischeIpOderNull(ip);
        if (kanonisch == null) {
            return Set.of();
        }
        StoreLock.LOCK.readLock().lock();
        try {
            Set<Long> nummern = new HashSet<>();
            for (List<HistoryEntry> liste : bestand().values()) {
                for (HistoryEntry eintrag : liste) {
                    if (eintrag != null && passtIp(eintrag, kanonisch)) {
                        nummern.add(eintrag.id());
                    }
                }
            }
            return Set.copyOf(nummern);
        } finally {
            StoreLock.LOCK.readLock().unlock();
        }
    }

    private static String kanonischeIpOderNull(String ip) {
        if (ip == null || ip.isBlank()) {
            return null;
        }
        try {
            return IpBanRecord.kanonisieren(ip.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static boolean passtIp(HistoryEntry eintrag, String kanonisch) {
        String ziel = eintrag.ziel().trim();
        return ziel.equalsIgnoreCase(kanonisch) || kanonisch.equals(kanonischeIpOderNull(ziel));
    }

    public int loescheIpEintraege(String ip) {
        if (!SpeicherTransaktion.istGesichert(this)) {
            return dauerhaft(() -> loescheIpEintraege(ip));
        }
        String kanonisch = kanonischeIpOderNull(ip);
        if (kanonisch == null) {
            return 0;
        }
        StoreLock.LOCK.writeLock().lock();
        try {
            int entfernt = 0;
            Map<UUID, List<HistoryEntry>> betroffen = new HashMap<>();
            List<HistoryEntry> alteIps = new ArrayList<>();
            for (Map.Entry<UUID, List<HistoryEntry>> eintrag : bestand().entrySet()) {
                if (eintrag.getKey() == null || eintrag.getValue() == null) {
                    continue;
                }
                List<HistoryEntry> verbleibend = new ArrayList<>();
                for (HistoryEntry history : eintrag.getValue()) {
                    if (history == null) {
                        continue;
                    }
                    if (passtIp(history, kanonisch)) {
                        entfernt++;
                        alteIps.add(history);
                    } else {
                        verbleibend.add(history);
                    }
                }
                if (verbleibend.size() != eintrag.getValue().size()) {
                    betroffen.put(eintrag.getKey(), List.copyOf(verbleibend));
                }
            }
            for (Map.Entry<UUID, List<HistoryEntry>> eintrag : betroffen.entrySet()) {
                shardPfade.pruefeSchreibzugriff(eintrag.getKey());
                if (eintrag.getValue().isEmpty()) {
                    bestand().remove(eintrag.getKey());
                } else {
                    bestand().put(eintrag.getKey(), eintrag.getValue());
                }
                if (mysql == null) { persistiere(eintrag.getKey()); }
            }
            if (entfernt > 0) { nummern.historie(zaehler.get(), false); }
            if (mysql != null && !alteIps.isEmpty()) {
                ioExecutor.ausfuehren(() -> mysql.bereinigeIpZeilen(alteIps, true));
            }
            if (entfernt > 0) {
                SpeicherTransaktion.protokolliereErfolg(LOG, "History-IP-Löschung für {}: {} Einträge entfernt.", kanonisch, entfernt);
            }
            return entfernt;
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    static Set<Long> deaktivierteIds(List<HistoryEntry> alt, List<HistoryEntry> neu) {
        if (alt == null || alt.isEmpty() || neu == null || neu.isEmpty()) {
            return Set.of();
        }
        Map<Long, Boolean> altAktiv = new HashMap<>();
        for (HistoryEntry eintrag : alt) {
            if (eintrag != null) {
                altAktiv.put(eintrag.id(), eintrag.aktiv());
            }
        }
        Set<Long> deaktiviert = new HashSet<>();
        for (HistoryEntry eintrag : neu) {
            if (eintrag == null) {
                continue;
            }
            Boolean vorher = altAktiv.get(eintrag.id());
            if (Boolean.TRUE.equals(vorher) && !eintrag.aktiv()) {
                deaktiviert.add(eintrag.id());
            }
        }
        return Set.copyOf(deaktiviert);
    }

    private void behandleUeberschuss(UUID schluessel) {
        List<HistoryEntry> momentan = bestand().get(schluessel);
        if (momentan == null || momentan.size() <= MAX_EINTRAEGE_PRO_ZIEL) {
            return;
        }
        if (mysql != null) {
            // Erst bestätigte Hauptakten auslagern. Ein Rollback der Moderationsaktion
            // darf keine zusätzlichen oder unbestätigten Archivzeilen hinterlassen.
            Runnable archivierung = () -> dauerhaft(() -> {
                verarbeiteUeberschussNachMysql(schluessel);
                return null;
            });
            if (!SpeicherTransaktion.verzoegere(archivierung)) { archivierung.run(); }
            return;
        }
        final List<HistoryEntry> snapshot = List.copyOf(
                momentan.subList(0, momentan.size() - MAX_EINTRAEGE_PRO_ZIEL));
        if (!yaml.archiviere(schluessel, snapshot)) {
            LOG.error("History-Archivierung für {} fehlgeschlagen – {} Einträge bleiben entgegen dem Limit erhalten.",
                    schluessel, snapshot.size());
            return;
        }
        kuerzeArchivierteEintraege(schluessel, snapshot);
        protokolliereArchivierung("History für {} überschreitet {} Einträge – {} älteste Einträge nach history/archive/ ausgelagert.",
                schluessel, MAX_EINTRAEGE_PRO_ZIEL, snapshot.size());
    }

    private void verarbeiteUeberschussNachMysql(UUID schluessel) {
        List<HistoryEntry> momentan = bestand().get(schluessel);
        if (momentan == null || momentan.size() <= MAX_EINTRAEGE_PRO_ZIEL) {
            return;
        }
        List<HistoryEntry> ueberschuss = List.copyOf(
                momentan.subList(0, momentan.size() - MAX_EINTRAEGE_PRO_ZIEL));
        if (mysql.archiviere(schluessel, ueberschuss)) {
            kuerzeArchivierteEintraege(schluessel, ueberschuss);
            protokolliereArchivierung("History für {} überschreitet {} Einträge – {} älteste Einträge ins MySQL-Archiv ausgelagert.",
                    schluessel, MAX_EINTRAEGE_PRO_ZIEL, ueberschuss.size());
        } else {
            LOG.error("History-Archivierung für {} nach MySQL fehlgeschlagen – {} Einträge bleiben entgegen dem Limit erhalten.",
                    schluessel, ueberschuss.size());
        }
    }

    private void kuerzeArchivierteEintraege(UUID schluessel, List<HistoryEntry> archiviert) {
        StoreLock.LOCK.writeLock().lock();
        try {
            bestand().computeIfPresent(schluessel, (k, liste) -> {
                if (liste == null) {
                    return null;
                }
                int passend = 0;
                while (passend < archiviert.size() && passend < liste.size()) {
                    HistoryEntry element = liste.get(passend);
                    if (element == null || element.id() != archiviert.get(passend).id()) {
                        break;
                    }
                    passend++;
                }
                if (passend != archiviert.size()) {
                    return liste;
                }
                return List.copyOf(liste.subList(passend, liste.size()));
            });
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    private static void protokolliereArchivierung(String text, Object... argumente) {
        Runnable meldung = () -> LOG.warn(text, argumente);
        if (!SpeicherTransaktion.verzoegere(meldung)) { meldung.run(); }
    }

    private void persistiere(UUID schluessel) {
        StoreLock.LOCK.writeLock().lock();
        try {
            List<HistoryEntry> momentan = bestand().get(schluessel);
            final List<HistoryEntry> snapshot = (momentan == null) ? null : List.copyOf(momentan);
            if (mysql != null) {
                final List<HistoryEntry> effektiv = (snapshot == null) ? List.of() : snapshot;
                ioExecutor.ausfuehren(() -> mysql.speichereAkte(schluessel, effektiv));
                return;
            }
            List<Object> roh = rohQuarantaene.get(schluessel);
            final List<Object> rohSnapshot = (roh == null) ? List.of() : List.copyOf(roh);
            final File datei = dateiFuer(schluessel);
            if ((snapshot == null || snapshot.isEmpty()) && rohSnapshot.isEmpty()) {
                ioExecutor.ausfuehrenMitSchluessel(datei.getPath(), () -> VerlaufYaml.sichereLoeschung(datei));
                return;
            }
            final List<HistoryEntry> effektiv =
                    (snapshot == null) ? List.of() : snapshot;
            final Map<String, Object> konfiguration = VerlaufYaml.konfigurationErstellen(effektiv, rohSnapshot);
            ioExecutor.ausfuehrenMitSchluessel(datei.getPath(), () -> yaml.speichern(konfiguration, datei));
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    private File dateiFuer(UUID schluessel) {
        return shardPfade.dateiFuer(historyOrdner, schluessel);
    }
}
