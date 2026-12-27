package de.lightrixx.punish.storage;

import de.lightrixx.punish.core.OfflineVerzeichnis;
import de.lightrixx.punish.model.CachedPlayer;
import de.lightrixx.punish.model.IpBanRecord;
import de.lightrixx.punish.storage.mysql.MysqlVerbindung;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

public final class PlayerCache {

    private static final Logger LOG = LoggerFactory.getLogger(PlayerCache.class);
    private static final String DATEI_NAME = "player_cache.yml";

    private volatile Map<UUID, CachedPlayer> cache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Namensstand> namenCache = new ConcurrentHashMap<>();

    private record Namensstand(UUID uuid, long gesehen, boolean vorab, boolean mehrdeutig) {
        static Namensstand von(CachedPlayer spieler) {
            return new Namensstand(spieler.uuid(), spieler.zuletztGesehen(),
                    istVorabPlatzhalter(spieler.uuid(), spieler.name()), false);
        }

        Namensstand mit(Namensstand neu) {
            if (vorab != neu.vorab) { return vorab ? neu : this; }
            if (gesehen != neu.gesehen) { return gesehen > neu.gesehen ? this : neu; }
            if (!uuid.equals(neu.uuid) || mehrdeutig || neu.mehrdeutig) {
                return new Namensstand(uuid, gesehen, vorab, true);
            }
            return this;
        }
    }

    private void entferneNamensstand(String name, UUID uuid) {
        namenCache.computeIfPresent(name, (key, stand) -> stand.uuid().equals(uuid) && !stand.mehrdeutig() ? null : stand);
    }

    private final ConcurrentHashMap<String, Set<UUID>> ipIndex = new ConcurrentHashMap<>();
    private volatile Map<String, ConcurrentHashMap<UUID, IpHistorienEintrag>> ipHistorie =
            new ConcurrentHashMap<>();

    public record IpHistorienEintrag(String ip, UUID uuid, String name, long zuletztGesehen) {
        public IpHistorienEintrag {
            Objects.requireNonNull(ip, "Die IP darf nicht null sein.");
            Objects.requireNonNull(uuid, "Die UUID darf nicht null sein.");
            if (name == null || name.isBlank()) {
                name = "Unbekannt";
            }
        }

        CachedPlayer alsSpieler() {
            return new CachedPlayer(uuid, name, ip, zuletztGesehen);
        }
    }

    private final ConcurrentHashMap<UUID, Long> letztePersistierung = new ConcurrentHashMap<>();
    private static final long PERSISTENZ_THROTTLE_MILLIS = 10L * 60L * 1000L;

    private final ConcurrentHashMap<String, Long> negativCache = new ConcurrentHashMap<>();
    private static final long NEGATIV_TTL_MILLIS = 60L * 1000L;
    private static final int MAX_CACHE_GROESSE = 25000;
    private static final long NAMENS_TTL_MILLIS = 37L * 24L * 60L * 60L * 1000L;

    private static boolean istNamensZuordnungVeraltet(CachedPlayer spieler) {
        return spieler != null && System.currentTimeMillis() - spieler.zuletztGesehen() > NAMENS_TTL_MILLIS;
    }

    private volatile boolean allowNeverSeen = false;

    public void setAllowNeverSeen(boolean allowNeverSeen) {
        this.allowNeverSeen = allowNeverSeen;
    }

    public boolean istAllowNeverSeen() {
        return allowNeverSeen;
    }

    private volatile ConcurrentHashMap<String, Object> rohQuarantaene = new ConcurrentHashMap<>();
    private final AtomicLong revalidierungenAngestossen =
            new AtomicLong();
    private volatile Consumer<String> revalidierungsBeobachter;

    public long anzahlRevalidierungenAngestossen() {
        return revalidierungenAngestossen.get();
    }

    public void setRevalidierungsBeobachter(Consumer<String> beobachter) {
        this.revalidierungsBeobachter = beobachter;
    }

    public static final long IP_RETENTION_MILLIS_DEFAULT = 90L * 24L * 60L * 60L * 1000L;
    private volatile long ipRetentionMillis = IP_RETENTION_MILLIS_DEFAULT;

    public void setIpRetentionTage(int tage) {
        if (tage < 1 || tage > 3650) {
            this.ipRetentionMillis = IP_RETENTION_MILLIS_DEFAULT;
            return;
        }
        this.ipRetentionMillis = (long) tage * 24L * 60L * 60L * 1000L;
    }

    public int sweepAbgelaufeneIps() {
        return sweepAbgelaufeneIps(System.currentTimeMillis(), ipRetentionMillis);
    }

    public int sweepAbgelaufeneIps(long jetztMillis, long fristMillis) {
        if (fristMillis <= 0) { return 0; }
        return dauerhaftIp(() -> sweepAbgelaufeneIpsIntern(jetztMillis, fristMillis));
    }

    private int sweepAbgelaufeneIpsIntern(long jetztMillis, long fristMillis) {
        if (fristMillis <= 0) {
            return 0;
        }
        List<CachedPlayer> persistieren = new ArrayList<>();
        int anonymisiert = 0;
        for (CachedPlayer alt : List.copyOf(cacheBestand().values())) {
            if (alt == null || alt.letzteIp() == null
                    || alt.letzteIp().isBlank()
                    || "unbekannt".equalsIgnoreCase(alt.letzteIp().trim())) {
                continue;
            }
            try {
                if (jetztMillis - alt.zuletztGesehen() <= fristMillis) {
                    continue;
                }
                CachedPlayer neu = new CachedPlayer(alt.uuid(), alt.name(), "unbekannt",
                        alt.zuletztGesehen());
                if (!cacheBestand().replace(alt.uuid(), alt, neu)) {
                    continue;
                }
                negativCache.remove(alt.name().toLowerCase(Locale.ROOT));
                anonymisiert++;
                if (mysql != null) {
                    persistieren.add(neu);
                }
            } catch (RuntimeException e) {
                LOG.debug("IP-Retention für {} fehlgeschlagen.", alt.uuid(), e);
            }
        }
        if (!persistieren.isEmpty()) {
            for (CachedPlayer snapshot : persistieren) {
                ioExecutor.ausfuehren(() -> mysql.speichereSpieler(snapshot, List.of()));
            }
        } else if (anonymisiert > 0) {
            speichern();
        }
        if (anonymisiert > 0) {
            LOG.info("IP-Retention: {} abgelaufene IPs (> {} Tage) anonymisiert.",
                    anonymisiert, fristMillis / (24L * 60L * 60L * 1000L));
        }
        sweepIpHistorie(jetztMillis, fristMillis);
        return anonymisiert;
    }

    private void sweepIpHistorie(long jetztMillis, long fristMillis) {
        long grenze = jetztMillis - fristMillis;
        // Die Arbeitskarte ist flach kopiert. Pro IP eine neue Zuordnung bilden,
        // damit ein fehlgeschlagenes DELETE auch den Lesestand unverändert lässt.
        for (var eintrag : historienBestand().entrySet()) {
            var uuids = eintrag.getValue();
            if (uuids.values().stream().noneMatch(wert -> wert.zuletztGesehen() < grenze)) { continue; }
            var behalten = new ConcurrentHashMap<>(uuids);
            behalten.values().removeIf(wert -> wert.zuletztGesehen() < grenze);
            if (behalten.isEmpty()) { historienBestand().remove(eintrag.getKey()); }
            else { historienBestand().put(eintrag.getKey(), behalten); }
        }
        // Die DB-Frist gilt auch für Zeilen, die im lokalen Cache fehlen.
        if (mysql != null) {
            ioExecutor.ausfuehren(() -> mysql.loescheAbgelaufeneKontakte(grenze));
        }
    }
    private final File datei;
    private final YamlSpeicher yamlSpeicher;
    private final IoExecutor ioExecutor;
    private final OfflineVerzeichnis offlineVerzeichnis;
    private final SpielerMysql mysql;

    public PlayerCache(File pluginDatenOrdner, YamlSpeicher yamlSpeicher, IoExecutor ioExecutor,
                       OfflineVerzeichnis offlineVerzeichnis) {
        Objects.requireNonNull(pluginDatenOrdner, "Der Datenordner darf nicht null sein.");
        this.yamlSpeicher = Objects.requireNonNull(yamlSpeicher, "Der YAML-Speicher darf nicht null sein.");
        this.ioExecutor = Objects.requireNonNull(ioExecutor, "Der I/O-Executor darf nicht null sein.");
        this.offlineVerzeichnis = Objects.requireNonNull(offlineVerzeichnis,
                "Das Offline-Verzeichnis darf nicht null sein.");
        this.datei = new File(pluginDatenOrdner, DATEI_NAME);
        this.mysql = null;
    }

    public PlayerCache(MysqlVerbindung mysql, IoExecutor ioExecutor,
                       OfflineVerzeichnis offlineVerzeichnis) {
        this.mysql = new SpielerMysql(Objects.requireNonNull(mysql, "Die MySQL-Verbindung darf nicht null sein."));
        this.ioExecutor = Objects.requireNonNull(ioExecutor, "Der I/O-Executor darf nicht null sein.");
        this.offlineVerzeichnis = Objects.requireNonNull(offlineVerzeichnis,
                "Das Offline-Verzeichnis darf nicht null sein.");
        this.datei = null;
        this.yamlSpeicher = null;
    }

    public boolean istMysql() {
        return mysql != null;
    }

    /** Beim Vergleich weder die YAML-Quelle noch den SQL-Zielbestand bereinigen. */
    public Collection<CachedPlayer> ladeFuerMigration() {
        laden(false);
        if (mysql != null) { return alle(); }
        long grenze = System.currentTimeMillis() - ipRetentionMillis;
        return alle().stream().map(spieler -> spieler.zuletztGesehen() < grenze
                ? new CachedPlayer(spieler.uuid(), spieler.name(), "unbekannt", spieler.zuletztGesehen())
                : spieler).toList();
    }

    public Collection<IpHistorienEintrag> migrationsHistorie(Collection<CachedPlayer> spieler) {
        if (mysql != null) {
            return historienBestand().values().stream().flatMap(werte -> werte.values().stream()).toList();
        }
        List<IpHistorienEintrag> ergebnis = new ArrayList<>();
        for (CachedPlayer wert : spieler) {
            String ip = kanonischeIpAus(wert.letzteIp());
            if (ip != null) {
                ergebnis.add(new IpHistorienEintrag(ip, wert.uuid(), wert.name(), wert.zuletztGesehen()));
            }
        }
        return ergebnis;
    }

    public void laden() {
        laden(true);
    }

    private void laden(boolean bereinigen) {
        try {
            boolean idle = ioExecutor.warteAufIdle(5, TimeUnit.SECONDS);
            if (!idle) {
                LOG.warn("Cache-Reload ohne Idle-Barriere (Queue={}) – stale-Save-Race möglich.",
                        ioExecutor.anzahlAusstehend());
            }
        } catch (RuntimeException e) {
            LOG.debug("Idle-Wait vor Cache-Reload übersprungen.", e);
        }
        if (mysql != null) {
            ladeAusMysql();
            if (bereinigen) { sweepAbgelaufeneIps(); }
            return;
        }
        StoreLock.LOCK.writeLock().lock();
        try {
            var ladeStatus = YamlSpeicher.status(yamlSpeicher, datei);
            if (ladeStatus.fehler()) {
                LOG.error("Spielerdatei {} konnte nicht gelesen werden. Der bisherige Bestand bleibt erhalten.",
                        datei.getAbsolutePath());
                return;
            }
            var daten = SpielerYaml.lesen(ladeStatus.daten(), bereinigen);
            ersetzeSpieler(daten.spieler());
            rohQuarantaene = daten.quarantaene();
            LOG.info("Es wurden {} Spieler aus dem Player-Cache geladen.", cacheBestand().size());
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
        if (bereinigen) { sweepAbgelaufeneIps(); }
    }

    public void registriereMigration(UUID uuid, String name, long jetzt) {
        dauerhaftIp(() -> {
            CachedPlayer alt = cacheBestand().get(uuid);
            if (alt != null && alt.zuletztGesehen() > jetzt) {
                throw new IllegalStateException("Neuere Identität während Vorab-Migration für " + uuid);
            }
            // Keine IP eines abgewiesenen Logins übernehmen und alte IP-Fristen nicht verlängern.
            CachedPlayer neu = alt == null ? new CachedPlayer(uuid, name, "unbekannt", jetzt) : alt.mitName(name);
            cacheBestand().put(uuid, neu);
            if (mysql == null) {
                speichern();
            } else {
                ioExecutor.ausfuehren(() -> mysql.speichereSpieler(neu, List.of()));
            }
            return null;
        });
    }

    public void aktualisieren(CachedPlayer spieler) {
        StoreLock.LOCK.writeLock().lock();
        try { aktualisierenIntern(spieler); }
        finally { StoreLock.LOCK.writeLock().unlock(); }
    }

    /** Sämtliche Schreibpfade halten StoreLock, auch die Hintergrundprüfung einer Namensänderung. */
    private void aktualisierenIntern(CachedPlayer spieler) {
        Objects.requireNonNull(spieler, "Der Spieler darf nicht null sein.");
        boolean geaendert;
        UUID uuid = spieler.uuid();
        String neuerName = spieler.name().toLowerCase(Locale.ROOT);

        CachedPlayer alt = cacheBestand().get(uuid);
        if (alt != null && (alt.zuletztGesehen() > spieler.zuletztGesehen()
                || alt.zuletztGesehen() == spieler.zuletztGesehen() && !alt.name().equalsIgnoreCase(spieler.name()))) {
            return;
        }
        if (alt != null) {
            String alterName = alt.name().toLowerCase(Locale.ROOT);
            if (!alterName.equals(neuerName)) {
                entferneNamensstand(alterName, alt.uuid());
            }
        }

        // Ein Zeitstempel entscheidet bei Namenskonflikten über die Zuordnung.
        // Diese Änderung darf nicht der normalen Schreibdrosselung unterliegen.
        Namensstand bisher = namenCache.get(neuerName);
        geaendert = alt == null || bisher == null || bisher.mehrdeutig() || !bisher.uuid().equals(uuid)
                || !alt.name().equals(spieler.name())
                || !Objects.equals(alt.letzteIp(), spieler.letzteIp());
        cacheBestand().put(uuid, spieler);
        namenCache.merge(neuerName, Namensstand.von(spieler), Namensstand::mit);
        if (alt != null) {
            ipIndexEntfernen(alt);
        }
        ipIndexEintragen(spieler);
        ipHistorieEintragen(new IpHistorienEintrag(spieler.letzteIp(), uuid,
                spieler.name(), spieler.zuletztGesehen()));

        negativCache.remove(neuerName);
        if (negativCache.size() > 5000) {
            negativCache.clear();
        }
        List<UUID> entfernt = verdraengeAlteSpieler();
        long jetzt = System.currentTimeMillis();
        Long zuletzt = letztePersistierung.get(uuid);
        if (!geaendert && entfernt.isEmpty() && zuletzt != null && jetzt - zuletzt < PERSISTENZ_THROTTLE_MILLIS) {
            return;
        }
        letztePersistierung.put(uuid, jetzt);
        if (mysql != null) {
            ioExecutor.ausfuehren(() -> mysql.speichereSpieler(spieler, entfernt));
        } else {
            speichern();
        }
    }

    private List<UUID> verdraengeAlteSpieler() {
        int ueberhang = cacheBestand().size() - MAX_CACHE_GROESSE;
        if (ueberhang <= 0) { return List.of(); }
        long schonfrist = System.currentTimeMillis() - 60_000L;
        var kandidaten = new ArrayList<>(cacheBestand().values());
        kandidaten.sort(Comparator.comparingLong(CachedPlayer::zuletztGesehen));
        var entfernt = new ArrayList<UUID>();
        for (CachedPlayer alt : kandidaten) {
            if (entfernt.size() >= ueberhang + 100 || alt.zuletztGesehen() >= schonfrist) { break; }
            UUID uuid = alt.uuid();
            if (cacheBestand().remove(uuid, alt)) {
                entferneNamensstand(alt.name().toLowerCase(Locale.ROOT), uuid);
                ipIndexEntfernen(alt);
                letztePersistierung.remove(uuid);
                entfernt.add(uuid);
            }
        }
        if (!entfernt.isEmpty()) {
            LOG.warn("PlayerCache hat {} alte Einträge verdrängt (Limit {}).", entfernt.size(), MAX_CACHE_GROESSE);
        }
        return List.copyOf(entfernt);
    }

    public Optional<CachedPlayer> finden(UUID uuid) {
        Objects.requireNonNull(uuid, "Die Spieler-UUID darf nicht null sein.");
        return Optional.ofNullable(cacheBestand().get(uuid));
    }

    public Optional<CachedPlayer> findenNachName(String name) {
        Objects.requireNonNull(name, "Der Spielername darf nicht null sein.");
        String gesuchterName = name.trim().toLowerCase(Locale.ROOT);
        if (gesuchterName.isEmpty()) {
            return Optional.empty();
        }
        Namensstand stand = namenCache.get(gesuchterName);
        if (stand == null || stand.mehrdeutig()) { return Optional.empty(); }
        return Optional.ofNullable(cacheBestand().get(stand.uuid()))
                .filter(spieler -> spieler.name().equalsIgnoreCase(gesuchterName));
    }

    public boolean istFrischeNamensZuordnung(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        Optional<CachedPlayer> gecacht = findenNachName(name);
        return gecacht.isPresent() && !istNamensZuordnungVeraltet(gecacht.get());
    }

    public List<CachedPlayer> findeNachIp(String ip) {
        if (ip == null || ip.isBlank() || "unbekannt".equalsIgnoreCase(ip.trim())) {
            return List.of();
        }
        String gesucht = ip.trim();
        String kanonisch = kanonischeIpAus(gesucht);
        if (kanonisch != null) {
            return mitKanonischerIp(kanonisch);
        }
        List<CachedPlayer> treffer = new ArrayList<>();
        for (CachedPlayer spieler : cacheBestand().values()) {
            if (spieler == null || spieler.letzteIp() == null) {
                continue;
            }
            String gespeichert = spieler.letzteIp().trim();
            if (gespeichert.equalsIgnoreCase("unbekannt") || gespeichert.isBlank()) {
                continue;
            }
            if (gespeichert.equalsIgnoreCase(gesucht)) {
                treffer.add(spieler);
            }
        }
        return treffer;
    }

    public List<CachedPlayer> mitKanonischerIp(String kanonischeIp) {
        if (kanonischeIp == null || kanonischeIp.isBlank() || "unbekannt".equalsIgnoreCase(kanonischeIp)) {
            return List.of();
        }
        Set<UUID> uuids = ipIndex.get(kanonischeIp);
        if (uuids == null || uuids.isEmpty()) {
            return List.of();
        }
        List<CachedPlayer> treffer = new ArrayList<>(uuids.size());
        for (UUID uuid : uuids) {
            CachedPlayer spieler = cacheBestand().get(uuid);
            if (spieler != null) {
                treffer.add(spieler);
            }
        }
        return treffer;
    }

    public List<CachedPlayer> findeNachIpMitHistorie(String ip) {
        if (mysql == null) {
            return findeNachIp(ip);
        }
        String kanonisch = kanonischeIpAus(ip);
        if (kanonisch == null) {
            return List.of();
        }
        Map<UUID, CachedPlayer> treffer = new LinkedHashMap<>();
        for (CachedPlayer spieler : mitKanonischerIp(kanonisch)) {
            treffer.put(spieler.uuid(), spieler);
        }
        ConcurrentHashMap<UUID, IpHistorienEintrag> eintraege = historienBestand().get(kanonisch);
        if (eintraege != null) {
            for (IpHistorienEintrag eintrag : eintraege.values()) {
                CachedPlayer aktuell = cacheBestand().get(eintrag.uuid());
                treffer.putIfAbsent(eintrag.uuid(), aktuell != null ? aktuell : eintrag.alsSpieler());
            }
        }
        List<CachedPlayer> ergebnis = new ArrayList<>(treffer.values());
        ergebnis.sort(Comparator.comparingLong(CachedPlayer::zuletztGesehen).reversed());
        return ergebnis;
    }

    public List<String> historischeIpsFuer(UUID uuid) {
        Objects.requireNonNull(uuid, "Die Spieler-UUID darf nicht null sein.");
        Set<String> ips = new LinkedHashSet<>();
        CachedPlayer aktuell = cacheBestand().get(uuid);
        if (aktuell != null) {
            String kanonisch = kanonischeIpAus(aktuell.letzteIp());
            if (kanonisch != null) {
                ips.add(kanonisch);
            }
        }
        for (Map.Entry<String, ConcurrentHashMap<UUID, IpHistorienEintrag>> eintrag : historienBestand().entrySet()) {
            if (eintrag.getValue().containsKey(uuid)) {
                ips.add(eintrag.getKey());
            }
        }
        return List.copyOf(ips);
    }

    private final Object historieTeilnehmer = new Object();

    private Map<UUID, CachedPlayer> cacheBestand() {
        return SpeicherTransaktion.karte(this, cache);
    }

    private Map<String, ConcurrentHashMap<UUID, IpHistorienEintrag>> historienBestand() {
        return SpeicherTransaktion.karte(historieTeilnehmer, ipHistorie);
    }

    public <T> T dauerhaftIp(Supplier<T> arbeit) {
        return SpeicherTransaktion.ausfuehren(ioExecutor, () -> {
            SpeicherTransaktion.sichereArbeitskarte(this, cache, (vorher, geaendert) -> {
                if (mysql == null) { speichern(); }
                else {
                    for (UUID uuid : geaendert) {
                        CachedPlayer alt = vorher.get(uuid);
                        if (alt != null) { mysql.speichereSpieler(alt, List.of()); }
                    }
                }
            }, neu -> {
                cache = neu;
                ipIndexNeuBauen();
                var namen = new HashMap<String, Namensstand>();
                neu.values().forEach(spieler -> namen.merge(spieler.name().toLowerCase(Locale.ROOT),
                        Namensstand.von(spieler), Namensstand::mit));
                namenCache.putAll(namen);
                namenCache.keySet().retainAll(namen.keySet());
                negativCache.keySet().removeAll(namen.keySet());
            });
            SpeicherTransaktion.sichereArbeitskarte(historieTeilnehmer, ipHistorie, (vorher, geaendert) -> {
                if (mysql != null) {
                    for (String ip : geaendert) { mysql.stelleIpHistorieWiederHer(ip, vorher.get(ip)); }
                }
            }, neu -> ipHistorie = neu);
            return arbeit.get();
        });
    }

    /** Bestätigt die Anonymisierung und die Entfernung der IP-Historie gemeinsam. */
    public int anonymisiereIpUndHistorie(String ip) {
        return dauerhaftIp(() -> {
            String kanonisch = kanonischeIpAus(ip);
            if (kanonisch == null) { return 0; }
            if (mysql != null) {
                var erwartet = historienBestand().get(kanonisch);
                Map<UUID, IpHistorienEintrag> kontakte = erwartet == null ? Map.of() : Map.copyOf(erwartet);
                ioExecutor.ausfuehren(() -> mysql.pruefeIpKontakte(kanonisch, kontakte));
            }
            int anzahl = 0;
            for (CachedPlayer alt : List.copyOf(cacheBestand().values())) {
                if (!kanonisch.equals(kanonischeIpAus(alt.letzteIp()))) { continue; }
                // Eine Datenbereinigung ist kein neuer Spielerbesuch.
                CachedPlayer neu = new CachedPlayer(alt.uuid(), alt.name(), "unbekannt", alt.zuletztGesehen());
                cacheBestand().put(alt.uuid(), neu);
                if (mysql != null) { ioExecutor.ausfuehren(() -> mysql.anonymisiereKontakt(alt)); }
                anzahl++;
            }
            if (mysql == null && anzahl > 0) { speichern(); }
            loescheIpHistorie(kanonisch);
            return anzahl;
        });
    }

    public void loescheIpHistorie(String ip) {
        if (!SpeicherTransaktion.istGesichert(this)) {
            dauerhaftIp(() -> { loescheIpHistorie(ip); return null; });
            return;
        }
        String kanonisch = kanonischeIpAus(ip);
        if (kanonisch == null) {
            return;
        }
        historienBestand().remove(kanonisch);
        if (mysql != null) {
            ioExecutor.ausfuehren(() -> mysql.loescheHistorie(kanonisch));
        }
    }

    private void ipHistorieEintragen(IpHistorienEintrag eintrag) {
        if (eintrag == null) {
            return;
        }
        String kanonisch = kanonischeIpAus(eintrag.ip());
        if (kanonisch == null) {
            return;
        }
        historienBestand().computeIfAbsent(kanonisch, k -> new ConcurrentHashMap<>())
                .merge(eintrag.uuid(), eintrag, (alt, neu) ->
                        alt.zuletztGesehen() >= neu.zuletztGesehen() ? alt : neu);
    }

    private void ipIndexNeuBauen() {
        ipIndex.clear();
        for (CachedPlayer spieler : cacheBestand().values()) {
            ipIndexEintragen(spieler);
        }
    }

    private void ipIndexEintragen(CachedPlayer spieler) {
        if (spieler == null) {
            return;
        }
        String kanonisch = kanonischeIpAus(spieler.letzteIp());
        if (kanonisch == null) {
            return;
        }
        ipIndex.computeIfAbsent(kanonisch, k -> ConcurrentHashMap.newKeySet()).add(spieler.uuid());
    }

    private void ipIndexEntfernen(CachedPlayer spieler) {
        if (spieler == null) {
            return;
        }
        String kanonisch = kanonischeIpAus(spieler.letzteIp());
        if (kanonisch == null) {
            return;
        }
        ipIndex.computeIfPresent(kanonisch, (ip, uuids) -> {
            uuids.remove(spieler.uuid());
            return uuids.isEmpty() ? null : uuids;
        });
    }

    static String kanonischeIpAus(String roh) {
        if (roh == null || roh.isBlank() || "unbekannt".equalsIgnoreCase(roh.trim())) {
            return null;
        }
        try {
            return IpBanRecord.kanonisieren(roh);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public Optional<CachedPlayer> findeExternOffline(String name) {
        if (name == null || !istValiderName(name.trim())) {
            return Optional.empty();
        }
        String gesuchterName = name.trim();

        Namensstand stand = namenCache.get(gesuchterName.toLowerCase(Locale.ROOT));
        if (stand != null && stand.mehrdeutig()) { return Optional.empty(); }
        Optional<CachedPlayer> gecacht = findenNachName(gesuchterName);
        if (gecacht.isPresent()) {
            if (!istNamensZuordnungVeraltet(gecacht.get())) {
                return gecacht;
            }
            if (istHauptthread()) {
                revalidierungAnstossen(gesuchterName, gecacht.get().uuid());
                return gecacht;
            }
            Optional<UUID> mojangUuid = mojangUuidFuer(gesuchterName);
            if (mojangUuid.isPresent() && !mojangUuid.get().equals(gecacht.get().uuid())) {
                LOG.info("Veraltete Namens-Zuordnung: '{}' gehörte {}, gehört laut Mojang jetzt {}.",
                        gesuchterName, gecacht.get().uuid(), mojangUuid.get());
                return merkeExtern(mojangUuid.get(), gesuchterName, System.currentTimeMillis());
            }
            return gecacht;
        }

        String negativKey = gesuchterName.toLowerCase(Locale.ROOT);
        Long negativSeit = negativCache.get(negativKey);
        if (negativSeit != null) {
            if (System.currentTimeMillis() - negativSeit < NEGATIV_TTL_MILLIS) {
                return Optional.empty();
            }
            negativCache.remove(negativKey, negativSeit);
        }
        Optional<OfflineVerzeichnis.ExternSpieler> treffer;
        try {
            treffer = Objects.requireNonNull(offlineVerzeichnis.findeNachName(gesuchterName));
        } catch (RuntimeException e) {
            LOG.debug("Externe Spielersuche für '{}' fehlgeschlagen.", gesuchterName, e);
            treffer = Optional.empty();
        }
        var offline = treffer.orElse(null);
        boolean bekannt = offline != null && (offline.hatGespielt() || offline.online()
                || istMojangProfil(offline.uuid(), offline.onlineModus(), offline.name()));
        if (!bekannt) {
            if (!istHauptthread()) {
                var profil = mojangUuidFuer(gesuchterName);
                if (profil.isPresent()) {
                    return merkeExtern(profil.get(), gesuchterName, System.currentTimeMillis());
                }
            }
            if (!allowNeverSeen) {
                negativCache.put(negativKey, System.currentTimeMillis());
                return Optional.empty();
            }
            LOG.info("Vorab-Eintrag für nie gesehenen Spieler '{}' angelegt "
                    + "(allow-never-seen; Migration beim ersten Join).", gesuchterName);
        }
        if (offline == null) {
            return merkeExtern(offlineUuidFuer(gesuchterName), gesuchterName, System.currentTimeMillis());
        }
        long zeit = offline.zuletztGesehen() > 0 ? offline.zuletztGesehen() : System.currentTimeMillis();
        return merkeExtern(offline.uuid(), offline.name(), zeit);
    }

    private boolean istHauptthread() {
        try {
            return offlineVerzeichnis.istMainThread();
        } catch (RuntimeException e) {
            LOG.debug("Thread-Kontext unbekannt. Die synchrone Mojang-Abfrage entfällt.", e);
            return true;
        }
    }

    private Optional<CachedPlayer> merkeExtern(UUID uuid, String name, long zuletztGesehen) {
        var spieler = new CachedPlayer(uuid, name, "unbekannt", zuletztGesehen);
        try {
            aktualisieren(spieler);
        } catch (RuntimeException e) {
            LOG.debug("Externer Spieler '{}' konnte nicht im Cache gespeichert werden.", name, e);
        }
        return Optional.of(spieler);
    }

    private void revalidierungAnstossen(String name, UUID alteUuid) {
        if (name == null || name.isBlank()) {
            return;
        }
        revalidierungenAngestossen.incrementAndGet();
        LOG.debug("Stale Namens-Zuordnung für '{}' (>37d), stoße async Revalidierung an (Rückgabe bleibt gecacht).",
                name);
        Consumer<String> beobachter = this.revalidierungsBeobachter;
        if (beobachter != null) {
            try {
                beobachter.accept(name);
            } catch (RuntimeException e) {
                LOG.trace("Revalidierungs-Beobachter fehlgeschlagen.", e);
            }
        }
        Namensstand vorAbfrage = namenCache.get(name.toLowerCase(Locale.ROOT));
        if (vorAbfrage == null || !vorAbfrage.uuid().equals(alteUuid)) { return; }
        ioExecutor.ausfuehren(() -> {
            try {
                mojangUuidFuer(name).filter(uuid -> !uuid.equals(alteUuid))
                        .ifPresent(uuid -> aktualisiereNachPruefung(name, uuid, vorAbfrage));
            } catch (RuntimeException e) {
                LOG.debug("Namensprüfung für '{}' fehlgeschlagen, bisherige Zuordnung bleibt.", name, e);
            }
        });
    }

    private void aktualisiereNachPruefung(String name, UUID uuid, Namensstand vorAbfrage) {
        StoreLock.LOCK.writeLock().lock();
        try {
            // Zwischen Abfrage und Antwort kann ein neuer Login den Namen bereits bestätigt haben.
            if (vorAbfrage != namenCache.get(name.toLowerCase(Locale.ROOT))) { return; }
            aktualisierenIntern(new CachedPlayer(uuid, name, "unbekannt", System.currentTimeMillis()));
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    static int anonymisiereAbgelaufeneIn(ConcurrentHashMap<UUID, CachedPlayer> karte,
                                          long jetztMillis, long fristMillis) {
        if (karte == null || karte.isEmpty() || fristMillis <= 0) {
            return 0;
        }
        int anonymisiert = 0;
        for (Map.Entry<UUID, CachedPlayer> eintrag : karte.entrySet()) {
            CachedPlayer alt = eintrag.getValue();
            if (alt == null || alt.letzteIp() == null || alt.letzteIp().isBlank()
                    || "unbekannt".equalsIgnoreCase(alt.letzteIp().trim())) {
                continue;
            }
            try {
                if (jetztMillis - alt.zuletztGesehen() > fristMillis) {
                    karte.put(alt.uuid(), new CachedPlayer(alt.uuid(), alt.name(), "unbekannt",
                            alt.zuletztGesehen()));
                    anonymisiert++;
                }
            } catch (RuntimeException e) {
                LOG.warn("Veraltete Spieler-IP für {} konnte nicht anonymisiert werden.", eintrag.getKey(), e);
                continue;
            }
        }
        return anonymisiert;
    }

    static UUID offlineUuidFuer(String name) {
        String getrimmt = name == null ? "unbekannt" : name.trim();
        return UUID.nameUUIDFromBytes(
                ("OfflinePlayer:" + getrimmt).getBytes(StandardCharsets.UTF_8));
    }

    public static boolean istVorabPlatzhalter(UUID uuid, String name) {
        if (uuid == null || name == null || name.isBlank()) {
            return false;
        }
        return offlineUuidFuer(name).equals(uuid) || offlineUuidFuer(name.trim().toLowerCase(Locale.ROOT)).equals(uuid);
    }

    static boolean istMojangProfil(UUID uuid, boolean onlineModus, String name) {
        if (uuid == null) {
            return false;
        }
        if (!onlineModus) {
            return false;
        }
        if (uuid.version() != 4) {
            return false;
        }
        return name != null && !name.isBlank();
    }

    public static boolean istValiderName(String name) {
        if (name == null) {
            return false;
        }
        if (name.matches("[A-Za-z0-9_]{3,16}")) {
            return true;
        }
        return name.matches("\\.[A-Za-z0-9_]{2,15}");
    }

    public static void setMojangStubForTests(Function<String, Optional<UUID>> stub) {
        MojangProfile.setMojangStubForTests(stub);
    }

    public static void resetMojangCircuitForTests() {
        MojangProfile.resetMojangCircuitForTests();
    }

    public static long mojangHttpVersuche() {
        return MojangProfile.mojangHttpVersuche();
    }

    public static long mojangGeblockteAufrufe() {
        return MojangProfile.mojangGeblockteAufrufe();
    }

    public static int mojangFehlerZaehler() {
        return MojangProfile.mojangFehlerZaehler();
    }

    public static String mojangCircuitStatus() {
        return MojangProfile.mojangCircuitStatus();
    }

    public static boolean mojangCircuitOffen() {
        return MojangProfile.mojangCircuitOffen();
    }

    static String leseBegrenzt(InputStream in, int maxBytes) throws IOException {
        return MojangProfile.leseBegrenzt(in, maxBytes);
    }

    public static Optional<UUID> mojangUuidFuer(String name) {
        return MojangProfile.mojangUuidFuer(name);
    }

    public Collection<CachedPlayer> alle() {
        return List.copyOf(cacheBestand().values());
    }

    public List<String> alleNamen() {

        List<String> namen = new ArrayList<>(cacheBestand().size());
        for (CachedPlayer spieler : cacheBestand().values()) {
            namen.add(spieler.name());
        }
        return namen.stream().distinct().toList();
    }

    /** Liefert nur die noch benötigten TAB-Treffer, ohne den gesamten Cache zu kopieren. */
    public List<String> namensvorschlaege(String anfang, Set<String> ausgeschlossen, int limit) {
        Objects.requireNonNull(anfang);
        Objects.requireNonNull(ausgeschlossen);
        if (limit <= 0) { return List.of(); }
        var bekannt = new HashSet<String>();
        for (String name : ausgeschlossen) {
            bekannt.add(name.toLowerCase(Locale.ROOT));
        }
        var treffer = new ArrayList<String>();
        for (CachedPlayer spieler : cacheBestand().values()) {
            String name = spieler.name().trim();
            if (!name.isEmpty() && name.regionMatches(true, 0, anfang, 0, anfang.length())
                    && bekannt.add(name.toLowerCase(Locale.ROOT))) {
                treffer.add(name);
                if (treffer.size() >= limit) { break; }
            }
        }
        return List.copyOf(treffer);
    }

    public int migrationImport(Collection<CachedPlayer> alle) {
        Objects.requireNonNull(alle, "Die Spieler-Liste darf nicht null sein.");
        if (mysql == null) {
            throw new IllegalStateException("Migration nur im MySQL-Modus möglich.");
        }
        StoreLock.LOCK.writeLock().lock();
        try {
            List<CachedPlayer> snapshot = new ArrayList<>();
            for (CachedPlayer spieler : alle) {
                if (spieler == null) {
                    continue;
                }
                cacheBestand().put(spieler.uuid(), spieler);
                namenCache.merge(spieler.name().toLowerCase(Locale.ROOT), Namensstand.von(spieler), Namensstand::mit);
                ipIndexEintragen(spieler);
                ipHistorieEintragen(new IpHistorienEintrag(spieler.letzteIp(), spieler.uuid(),
                        spieler.name(), spieler.zuletztGesehen()));
                snapshot.add(spieler);
            }
            final List<CachedPlayer> kopie = List.copyOf(snapshot);
            ioExecutor.ausfuehren(() -> mysql.speichereAlle(kopie));
            return kopie.size();
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    private void ladeAusMysql() {
        StoreLock.LOCK.writeLock().lock();
        try {
            var tmpCache = mysql.ladeSpieler();
            var tmpHistorie = mysql.ladeHistorie();
            ersetzeSpieler(tmpCache);
            historienBestand().clear();
            historienBestand().putAll(tmpHistorie);
            LOG.info("Es wurden {} Spieler aus MySQL geladen.", cacheBestand().size());
            LOG.info("Es wurden {} IP-Historien-Einträge aus MySQL geladen.", tmpHistorie.size());
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }
    }

    private void speichern() {
        ioExecutor.ausfuehrenMitSchluessel(datei.getName(), () -> {
            List<CachedPlayer> snapshot = List.copyOf(cacheBestand().values());
            Map<String, Object> rohSnapshot = new HashMap<>(rohQuarantaene);
            Map<String, Object> daten = SpielerYaml.schreiben(snapshot, rohSnapshot);
            yamlSpeicher.speichern(daten, datei);
        });
    }

    private void ersetzeSpieler(Map<UUID, CachedPlayer> neu) {
        var namen = new HashMap<String, Namensstand>();
        neu.values().forEach(spieler -> namen.merge(spieler.name().toLowerCase(Locale.ROOT),
                Namensstand.von(spieler), Namensstand::mit));
        cacheBestand().putAll(neu);
        cacheBestand().keySet().retainAll(neu.keySet());
        namenCache.putAll(namen);
        namenCache.keySet().retainAll(namen.keySet());
        ipIndexNeuBauen();
    }
}
