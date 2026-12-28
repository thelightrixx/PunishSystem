package de.lightrixx.punish.service;

import de.lightrixx.punish.storage.SpeicherTransaktion;

import de.lightrixx.punish.core.AuftragsPlaner;
import de.lightrixx.punish.core.Konfiguration;
import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.core.OnlineSpieler;
import de.lightrixx.punish.core.SpielerVerzeichnis;
import de.lightrixx.punish.model.HistoryType;
import de.lightrixx.punish.model.IpBanRecord;
import de.lightrixx.punish.model.ReportRecord;
import de.lightrixx.punish.model.ReportStatus;
import de.lightrixx.punish.storage.LogWriter;
import de.lightrixx.punish.storage.ReportRepository;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class ReportService {
    private final java.util.List<java.util.function.Consumer<ReportRecord>> beobachter =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    private final java.util.List<java.util.function.BiConsumer<ReportRecord, Boolean>> ereignisBeobachter =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    private final java.util.concurrent.ConcurrentNavigableMap<Long, Long> offeneFaelle =
            new java.util.concurrent.ConcurrentSkipListMap<>();
    private volatile long zuletztVersucht;
    private volatile java.util.function.Consumer<ReportRecord> fallDienst;

    public void verbindeFaelle(java.util.function.Consumer<ReportRecord> dienst, Map<Long, Long> bestaetigt) {
        fallDienst = Objects.requireNonNull(dienst);
        // Revision 0 bezeichnet Altbestände ohne verbindlichen Projektionsauftrag.
        for (var report : alle()) {
            if (report.revision() > bestaetigt.getOrDefault(report.id(), 0L)) {
                offeneFaelle.merge(report.id(), report.revision(), Math::max);
            }
        }
        nachholen();
    }

    public boolean fallAusstehend(long id) {
        return fallDienst == null || offeneFaelle.containsKey(id);
    }

    private void nachholen() {
        // Eine dauerhaft volle Akte darf spätere Reports nicht von der Wartung ausschließen.
        long start = zuletztVersucht;
        var ids = java.util.stream.Stream.concat(offeneFaelle.tailMap(start, false).keySet().stream(),
                offeneFaelle.headMap(start, true).keySet().stream()).limit(100).toList();
        for (long id : ids) {
            reportRepository.findenNachId(id).ifPresentOrElse(this::fallAktualisieren, () -> offeneFaelle.remove(id));
            zuletztVersucht = id;
        }
    }

    private void fallAktualisieren(ReportRecord report) {
        var dienst = fallDienst;
        if (dienst == null) {
            return;
        }
        offeneFaelle.merge(report.id(), report.revision(), Math::max);
        try {
            dienst.accept(report);
            offeneFaelle.computeIfPresent(report.id(), (id, revision) ->
                    revision <= report.revision() ? null : revision);
        } catch (RuntimeException e) {
            LOG.error("Fall zu Report #{} (Revision {}) ausstehend. Erneuter Versuch bei der Wartung.",
                    report.id(), report.revision(), e);
        }
    }

    public void ereignisBeobachterHinzufuegen(java.util.function.BiConsumer<ReportRecord, Boolean> beobachter) {
        ereignisBeobachter.add(java.util.Objects.requireNonNull(beobachter));
    }

    public void beobachterHinzufuegen(java.util.function.Consumer<ReportRecord> beobachter) {
        this.beobachter.add(java.util.Objects.requireNonNull(beobachter));
    }

    private void meldeAenderung(ReportRecord record, boolean silent) {
        if (SpeicherTransaktion.verzoegere(() -> meldeAenderung(record, silent))) {
            return;
        }
        fallAktualisieren(record);
        for (var beobachter : beobachter) {
            try {
                beobachter.accept(record);
            } catch (RuntimeException e) {
                LOG.error("Report-Beobachter für Report {} fehlgeschlagen.", record.id(), e);
            }
        }
        for (var beobachter : ereignisBeobachter) {
            try {
                beobachter.accept(record, silent);
            } catch (RuntimeException e) {
                LOG.error("Report-Ereignisbeobachter für Report {} fehlgeschlagen.", record.id(), e);
            }
        }
    }

    public record Ergebnis(boolean erfolg, ReportRecord report, long cooldownRestSekunden,
                           String fehler) {
    }

    public static final class ClaimKonflikt extends RuntimeException {
        private final String aktuellerBearbeiter;

        public ClaimKonflikt(String aktuellerBearbeiter) {
            super("Report bereits übernommen von " + aktuellerBearbeiter);
            this.aktuellerBearbeiter = aktuellerBearbeiter == null ? "" : aktuellerBearbeiter;
        }

        public String aktuellerBearbeiter() {
            return aktuellerBearbeiter;
        }
    }

    public static final class BereitsGeschlossen extends RuntimeException {
        private final ReportStatus status;

        public BereitsGeschlossen(ReportStatus status) {
            super("Report bereits geschlossen (" + status + ")");
            this.status = status;
        }

        public ReportStatus status() {
            return status;
        }
    }

    private static boolean istAbgeschlossen(ReportStatus status) {
        return status == ReportStatus.ABGELEHNT || status == ReportStatus.ERLEDIGT;
    }

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(ReportService.class);

    private final ReportRepository reportRepository;
    private final Konfiguration config;
    private final HistoryService historyService;
    private final BroadcastService broadcastService;
    private final LogWriter logWriter;
    private final MessageService messageService;
    private final AuftragsPlaner taskScheduler;
    private final SpielerVerzeichnis verzeichnis;

    private final ConcurrentHashMap<UUID, Long> cooldowns = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> ipCooldowns = new ConcurrentHashMap<>();
    private long letzteErinnerung = System.currentTimeMillis();

    public ReportService(ReportRepository reportRepository, Konfiguration config) {
        this(reportRepository, config, null, null, null, null, null, null);
    }

    public ReportService(ReportRepository reportRepository,
                         Konfiguration config,
                         HistoryService historyService,
                         BroadcastService broadcastService,
                         LogWriter logWriter,
                         MessageService messageService,
                         AuftragsPlaner taskScheduler,
                         SpielerVerzeichnis verzeichnis) {
        this.reportRepository = Objects.requireNonNull(reportRepository,
                "Das ReportRepository darf nicht null sein.");
        this.config = Objects.requireNonNull(config, "Die Konfiguration darf nicht null sein.");
        this.historyService = historyService;
        this.broadcastService = broadcastService;
        this.logWriter = logWriter;
        this.messageService = messageService;
        this.taskScheduler = taskScheduler;
        this.verzeichnis = verzeichnis;
    }

    public long cooldownSekunden() {
        try {
            return Math.max(0L, config.reportCooldownSekunden());
        } catch (Exception e) {
            return 60L;
        }
    }

    public long cooldownRest(UUID reporterUuid) {
        if (reporterUuid == null) {
            return 0L;
        }
        Long letzter = cooldowns.get(reporterUuid);
        if (letzter == null) {
            return 0L;
        }
        long jetzt = System.currentTimeMillis();
        long vergangen = (jetzt - letzter) / 1000L;
        long cooldown = cooldownSekunden();
        if (vergangen > cooldown + 3600L) {
            cooldowns.remove(reporterUuid, letzter);
            return 0L;
        }
        return Math.max(0L, cooldown - vergangen);
    }

    private void evictAbgelaufeneCooldowns() {
        try {
            long jetzt = System.currentTimeMillis();
            long cooldown = cooldownSekunden();
            cooldowns.entrySet().removeIf(eintrag -> {
                if (eintrag == null || eintrag.getValue() == null) {
                    return true;
                }
                return (jetzt - eintrag.getValue()) / 1000L > cooldown + 3600L;
            });
            if (cooldowns.size() > 5000) {
                int ueberhang = cooldowns.size() - 4000;
                var nachAlter = new java.util.ArrayList<>(cooldowns.entrySet());
                nachAlter.sort(java.util.Map.Entry.comparingByValue(
                        java.util.Comparator.nullsFirst(Long::compareTo)));
                for (int i = 0; i < ueberhang && i < nachAlter.size(); i++) {
                    var eintrag = nachAlter.get(i);
                    if (eintrag != null && eintrag.getKey() != null) {
                        cooldowns.remove(eintrag.getKey(), eintrag.getValue());
                    }
                }
                LOG.warn("Report-Cooldowns teilgeräumt (Größen-Cap, {} älteste entfernt).", ueberhang);
            }
        } catch (Exception e) {
            LOG.trace("Cooldown-Eviction übersprungen.", e);
        }
    }

    public Ergebnis melden(UUID zielUuid, String zielName, UUID reporterUuid,
                           String reporterName, String grund, String server) {
        if (!SpeicherTransaktion.istAktiv()) {
            return SpeicherTransaktion.ausfuehren(reportRepository.ioExecutor(), () -> melden(zielUuid, zielName, reporterUuid, reporterName, grund, server));
        }
        SpeicherTransaktion.sichereKarte(cooldowns, cooldowns, (vorher, geaendert) -> { });
        SpeicherTransaktion.sichereKarte(ipCooldowns, ipCooldowns, (vorher, geaendert) -> { });
        Objects.requireNonNull(zielUuid, "Die Ziel-UUID darf nicht null sein.");
        Objects.requireNonNull(zielName, "Der Zielname darf nicht null sein.");
        Objects.requireNonNull(reporterName, "Der Reportername darf nicht null sein.");
        Objects.requireNonNull(grund, "Der Grund darf nicht null sein.");
        String sauber = grund.trim().replaceAll("\\s+", " ");
        if (sauber.isBlank() || sauber.codePoints().anyMatch(Character::isISOControl)) {
            return new Ergebnis(false, null, 0L, MessageKeys.KEIN_GRUND);
        }
        boolean gekuerzt = sauber.codePointCount(0, sauber.length()) > 256;
        if (gekuerzt) {
            sauber = sauber.substring(0, sauber.offsetByCodePoints(0, 256));
        }
        if (reporterUuid != null && reporterUuid.equals(zielUuid)) {
            return new Ergebnis(false, null, 0L, MessageKeys.REPORT_SELBST);
        }
        long ipCooldown = config.reportCooldownIpSekunden();
        Optional<String> reporterIp = ipCooldown > 0 ? reporterIp(reporterUuid) : Optional.empty();
        ReportRecord record;
        de.lightrixx.punish.storage.StoreLock.LOCK.writeLock().lock();
        try {
            if (reporterUuid != null) {
                long rest = cooldownRest(reporterUuid);
                if (rest > 0) {
                    return new Ergebnis(false, null, rest, MessageKeys.REPORT_COOLDOWN);
                }
            }
            Long letzterReport = reporterIp.map(ipCooldowns::get).orElse(null);
            if (letzterReport != null) {
                long rest = ipCooldown - (System.currentTimeMillis() - letzterReport) / 1000L;
                if (rest > 0L) {
                    return new Ergebnis(false, null, rest, MessageKeys.REPORT_COOLDOWN);
                }
            }
            int maxOffen;
            try {
                maxOffen = Math.max(1, config.reportMaxOffenProReporter());
            } catch (Exception e) {
                maxOffen = 3;
            }
            if (reporterUuid != null && reportRepository.zaehleOffeneVonReporter(reporterUuid) >= maxOffen) {
                return new Ergebnis(false, null, 0L, MessageKeys.REPORT_LIMIT);
            }
            long duplikatMinuten;
            try {
                duplikatMinuten = Math.max(0L, config.reportDuplikatSperreMinuten());
            } catch (Exception e) {
                duplikatMinuten = 10L;
            }
            if (reporterUuid != null && duplikatMinuten > 0) {
                long seit = System.currentTimeMillis() - duplikatMinuten * 60_000L;
                Optional<ReportRecord> duplikat = reportRepository.findeDuplikat(reporterUuid, zielUuid, seit);
                if (duplikat.isPresent()) {
                    return new Ergebnis(false, duplikat.get(), 0L, MessageKeys.REPORT_DUPLIKAT);
                }
            }
            try {
                record = reportRepository.hinzufuegen(zielUuid, zielName, reporterUuid,
                        reporterName, sauber, server);
            } catch (IllegalArgumentException e) {
                LOG.warn("Report für {} abgewiesen: {}", zielUuid, e.getMessage());
                return new Ergebnis(false, null, 0L, MessageKeys.KEIN_GRUND);
            } catch (IllegalStateException e) {
                LOG.warn("Report für {} abgewiesen (Limit): {}", zielUuid, e.getMessage());
                return new Ergebnis(false, null, 0L, MessageKeys.REPORT_LIMIT);
            }
            if (reporterUuid != null) {
                cooldowns.put(reporterUuid, System.currentTimeMillis());
                if (cooldowns.size() % 100 == 0) {
                    evictAbgelaufeneCooldowns();
                }
            }
            reporterIp.ifPresent(ip -> ipCooldowns.put(ip, System.currentTimeMillis()));
        } finally {
            de.lightrixx.punish.storage.StoreLock.LOCK.writeLock().unlock();
        }
        if (gekuerzt) {
            sendeKuerzungsHinweis(reporterUuid);
        }
        Map<String, String> platzhalter = new HashMap<>();
        platzhalter.put("spieler", zielName);
        platzhalter.put("reporter", reporterName);
        platzhalter.put("ausfuehrer", reporterName);
        platzhalter.put("grund", sauber);
        platzhalter.put("id", String.valueOf(record.id()));
        platzhalter.put("server", record.server());
        if (historyService != null) {
            try {
                historyService.hinzufuegen(HistoryType.REPORT_ADD, reporterName,
                        zielUuid, zielName, sauber, null, false);
            } catch (Exception e) {
                LOG.warn("Report-History für {} konnte nicht geschrieben werden.",
                        zielUuid, e);
            }
        }
        broadcasten(MessageKeys.BROADCAST_REPORT_NEU, platzhalter);
        if (logWriter != null) {
            logWriter.schreiben(HistoryType.REPORT_ADD, reporterName, zielName,
                    "Grund: " + sauber + ", ID: " + record.id());
        }
        meldeAenderung(record, false);
        return new Ergebnis(true, record, 0L, null);
    }

    private Optional<String> reporterIp(UUID reporterUuid) {
        if (reporterUuid == null || verzeichnis == null) {
            return Optional.empty();
        }
        return verzeichnis.onlineSpieler(reporterUuid).map(OnlineSpieler::ip).flatMap(ip -> {
            if ("unbekannt".equals(ip)) {
                return Optional.empty();
            }
            try {
                return Optional.of(IpBanRecord.kanonisieren(ip));
            } catch (IllegalArgumentException e) {
                LOG.debug("Report-IP für {} konnte nicht kanonisiert werden.", reporterUuid);
                return Optional.empty();
            }
        });
    }

    public void wartung(long jetzt) {
        if (!SpeicherTransaktion.istAktiv()) {
            SpeicherTransaktion.ausfuehren(reportRepository.ioExecutor(), () -> { wartung(jetzt); return null; });
            return;
        }
        long ipCooldown = config.reportCooldownIpSekunden();
        ipCooldowns.entrySet().removeIf(eintrag ->
                ipCooldown <= 0 || (jetzt - eintrag.getValue()) / 1000L >= ipCooldown);
        long timeout = config.reportUebernahmeTimeoutMinuten();
        if (timeout > 0) {
            for (var offen : reportRepository.freigegebeneUebernahmen(jetzt - timeout * 60_000L)) {
                meldeAenderung(offen, true);
            }
        }
        if (!offeneFaelle.isEmpty()) {
            SpeicherTransaktion.verzoegere(this::nachholen);
        }
        long intervall = config.reportErinnerungMinuten();
        if (intervall <= 0) {
            letzteErinnerung = jetzt;
        } else if (jetzt - letzteErinnerung >= intervall * 60_000L) {
            letzteErinnerung = jetzt;
            int offen = anzahlOffen();
            if (offen > 0) {
                broadcasten(MessageKeys.BROADCAST_REPORT_ERINNERUNG, Map.of("anzahl", String.valueOf(offen)));
            }
        }
    }

    public Optional<ReportRecord> schliessen(long id, ReportStatus status,
                                             String bearbeiter, String grund) {
        return schliessen(id, status, bearbeiter, grund, false);
    }

    public Optional<ReportRecord> schliessen(long id, ReportStatus status,
                                             String bearbeiter, String grund, boolean silent) {
        if (!SpeicherTransaktion.istAktiv()) {
            return SpeicherTransaktion.ausfuehren(reportRepository.ioExecutor(), () -> schliessen(id, status, bearbeiter, grund, silent));
        }
        Objects.requireNonNull(status, "Der Status darf nicht null sein.");
        Objects.requireNonNull(bearbeiter, "Der Bearbeiter darf nicht null sein.");
        String saubererGrund = grund == null ? "" : grund.trim();
        if (status == ReportStatus.ANGENOMMEN) {
            Optional<ReportRecord> geschlossen = reportRepository.statusSetzenWenn(id, status,
                    bearbeiter, saubererGrund,
                    alt -> !istAbgeschlossen(alt.status()) && istClaimFrei(alt, bearbeiter));
            if (geschlossen.isPresent()) {
                nachSchliessen(geschlossen.get(), id, bearbeiter, grund, silent);
                return geschlossen;
            }
            Optional<ReportRecord> aktuell = reportRepository.findenNachId(id);
            if (aktuell.isPresent() && istAbgeschlossen(aktuell.get().status())) {
                throw new BereitsGeschlossen(aktuell.get().status());
            }
            if (aktuell.isPresent() && aktuell.get().status() == ReportStatus.ANGENOMMEN) {
                String halter = aktuell.get().bearbeiter();
                if (halter != null && !halter.isBlank() && !halter.equals(bearbeiter)) {
                    throw new ClaimKonflikt(halter);
                }
            }
            return Optional.empty();
        }
        Optional<ReportRecord> geschlossen = reportRepository.statusSetzenWenn(id, status, bearbeiter,
                saubererGrund, alt -> !istAbgeschlossen(alt.status()));
        if (geschlossen.isEmpty()) {
            Optional<ReportRecord> inzwischen = reportRepository.findenNachId(id);
            if (inzwischen.isPresent() && istAbgeschlossen(inzwischen.get().status())) {
                throw new BereitsGeschlossen(inzwischen.get().status());
            }
        }
        geschlossen.ifPresent(record -> nachSchliessen(record, id, bearbeiter, grund, silent));
        return geschlossen;
    }

    private static boolean istClaimFrei(ReportRecord alt, String bearbeiter) {
        if (alt == null || alt.status() != ReportStatus.ANGENOMMEN) {
            return true;
        }
        String halter = alt.bearbeiter();
        return halter == null || halter.isBlank() || halter.equals(bearbeiter);
    }

    private void nachSchliessen(ReportRecord record, long id, String bearbeiter, String grund,
                                boolean silent) {
            meldeAenderung(record, silent);
            Map<String, String> platzhalter = new HashMap<>();
            platzhalter.put("spieler", record.zielName());
            platzhalter.put("reporter", record.reporterName());
            platzhalter.put("ausfuehrer", bearbeiter);
            platzhalter.put("bearbeiter", bearbeiter);
            platzhalter.put("grund", grund == null ? "" : grund.trim());
            platzhalter.put("id", String.valueOf(record.id()));
            platzhalter.put("status", record.status().name());
            platzhalter.put("server", record.server());
            if (historyService != null) {
                try {
                    historyService.hinzufuegen(HistoryType.REPORT_CLOSE, bearbeiter,
                            record.zielUuid(), record.zielName(),
                            record.status().name() + (grund == null || grund.isBlank()
                                    ? "" : ": " + grund.trim()), null, silent);
                } catch (Exception e) {
                    LOG.warn("Report-Close-History für {} konnte nicht geschrieben werden.", id, e);
                }
            }
            broadcasten(MessageKeys.BROADCAST_REPORT_CLOSE, platzhalter, silent);
            if (logWriter != null) {
                logWriter.schreiben(HistoryType.REPORT_CLOSE, bearbeiter, record.zielName(),
                        "ID: " + id + ", Status: " + record.status().name());
            }
            reporterInformieren(record, bearbeiter, grund);
    }

    public Optional<ReportRecord> entfernen(long id, String bearbeiter) {
        if (!SpeicherTransaktion.istAktiv()) {
            return SpeicherTransaktion.ausfuehren(reportRepository.ioExecutor(), () -> entfernen(id, bearbeiter));
        }
        Optional<ReportRecord> entfernt = reportRepository.entfernen(id);
        entfernt.ifPresent(record -> {
            if (historyService != null) {
                try {
                    historyService.hinzufuegen(HistoryType.REPORT_CLOSE,
                            bearbeiter == null ? "Konsole" : bearbeiter,
                            record.zielUuid(), record.zielName(),
                            "Report gelöscht, ID: " + id, null, false);
                } catch (Exception e) {
                    LOG.warn("Report-Delete-History für {} konnte nicht geschrieben werden.", id, e);
                }
            }
            if (logWriter != null) {
                logWriter.schreiben(HistoryType.REPORT_CLOSE,
                        bearbeiter == null ? "Konsole" : bearbeiter,
                        record.zielName(), "Report gelöscht, ID: " + id);
            }
        });
        return entfernt;
    }

    public Optional<ReportRecord> findenNachId(long id) {
        return reportRepository.findenNachId(id);
    }

    public List<ReportRecord> offene() {
        return reportRepository.offene();
    }

    public List<ReportRecord> alle() {
        return reportRepository.alle();
    }

    public int anzahlOffen() {
        return reportRepository.anzahlOffen();
    }

    private void sendeKuerzungsHinweis(UUID reporterUuid) {
        if (reporterUuid == null || messageService == null || verzeichnis == null) {
            return;
        }
        try {
            Map<String, String> platzhalter = Map.of("max", "256");
            Runnable senden = () -> {
                try {
                    messageService.anSpieler(reporterUuid, MessageKeys.GRUND_GEKUERZT,
                            platzhalter, verzeichnis);
                } catch (Exception e) {
                    LOG.debug("Kürzungs-Hinweis an Reporter {} konnte nicht gesendet werden.",
                            reporterUuid, e);
                }
            };
            if (!verzeichnis.darfDirektAusfuehren()) {
                if (taskScheduler == null) {
                    return;
                }
                taskScheduler.aufgabe(senden);
                return;
            }
            senden.run();
        } catch (Exception e) {
            LOG.debug("Kürzungs-Hinweis konnte nicht gesendet werden.", e);
        }
    }

    private void broadcasten(String typ, Map<String, String> platzhalter) {
        broadcasten(typ, platzhalter, false);
    }
    private void broadcasten(String typ, Map<String, String> platzhalter, boolean silent) {
        if (broadcastService == null) {
            return;
        }
        try {
            broadcastService.senden(typ, platzhalter, silent);
        } catch (Exception e) {
            LOG.warn("Report-Broadcast '{}' fehlgeschlagen (Report bleibt wirksam).", typ, e);
        }
    }

    private void reporterInformieren(ReportRecord record, String bearbeiter, String grund) {
        if (messageService == null || verzeichnis == null || record.reporterUuid() == null) {
            return;
        }
        Map<String, String> platzhalter = Map.of(
                "id", String.valueOf(record.id()),
                "spieler", record.zielName(),
                "ausfuehrer", bearbeiter == null ? "Konsole" : bearbeiter,
                "bearbeiter", bearbeiter == null ? "Konsole" : bearbeiter,
                "grund", grund == null ? "" : grund.trim(),
                "status", record.status().name());
        Runnable senden = () -> {
            try {
                messageService.anSpieler(record.reporterUuid(), MessageKeys.REPORT_BEARBEITET,
                        platzhalter, verzeichnis);
            } catch (Exception e) {
                LOG.debug("Reporter-Info für {} konnte nicht gesendet werden.", record.reporterUuid(), e);
            }
        };
        try {
            if (!verzeichnis.darfDirektAusfuehren()) {
                if (taskScheduler == null) {
                    return;
                }
                taskScheduler.aufgabe(senden);
                return;
            }
            senden.run();
        } catch (IllegalStateException e) {
            LOG.debug("Reporter-Info nach Shutdown verworfen für {}", record.reporterUuid());
        }
    }
}
