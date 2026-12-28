package de.lightrixx.punish.service;

import de.lightrixx.punish.storage.SpeicherTransaktion;

import de.lightrixx.punish.core.AuftragsPlaner;
import de.lightrixx.punish.core.Konfiguration;
import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.core.SpielerVerzeichnis;
import de.lightrixx.punish.model.HistoryType;
import de.lightrixx.punish.model.VerstossRecord;
import de.lightrixx.punish.model.VerstossStufe;
import de.lightrixx.punish.model.WarnRecord;
import de.lightrixx.punish.storage.LogWriter;
import de.lightrixx.punish.storage.WarnRepository;
import de.lightrixx.punish.storage.StoreLock;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class WarnService {

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(WarnService.class);

    private final WarnRepository warnRepository;
    private final HistoryService historyService;
    private final BroadcastService broadcastService;
    private final LogWriter logWriter;
    private final MessageService messageService;
    private final AuftragsPlaner taskScheduler;
    private final SpielerVerzeichnis verzeichnis;

    private volatile Konfiguration configManager;
    private volatile VerstossService verstossService;
    private volatile ProtectionService protectionService;

    public WarnService(WarnRepository warnRepository) {
        this(warnRepository, null, null, null, null, null, null);
    }

    public WarnService(WarnRepository warnRepository, BroadcastService broadcastService) {
        this(warnRepository, null, broadcastService, null, null, null, null);
    }

    public WarnService(WarnRepository warnRepository,
                       HistoryService historyService,
                       BroadcastService broadcastService,
                       LogWriter logWriter,
                       MessageService messageService,
                       AuftragsPlaner taskScheduler,
                       SpielerVerzeichnis verzeichnis) {
        this.warnRepository = Objects.requireNonNull(warnRepository,
                "Das WarnRepository darf nicht null sein.");
        this.historyService = historyService;
        this.broadcastService = broadcastService;
        this.logWriter = logWriter;
        this.messageService = messageService;
        this.taskScheduler = taskScheduler;
        this.verzeichnis = verzeichnis;
    }

    public WarnRecord hinzufuegen(UUID zielUuid, String zielName, String grund, String ausfuehrer) {
        return hinzufuegen(zielUuid, zielName, grund, ausfuehrer, false);
    }

    public WarnRecord hinzufuegen(UUID zielUuid, String zielName, String grund, String ausfuehrer,
                                   boolean silent) {
        return hinzufuegen(zielUuid, zielName, grund, ausfuehrer, silent, null);
    }

    public WarnRecord hinzufuegen(UUID zielUuid, String zielName, String grund, String ausfuehrer,
                                   boolean silent, de.lightrixx.punish.core.BefehlsSender sender) {
        if (!SpeicherTransaktion.istAktiv()) {
            return SpeicherTransaktion.ausfuehren(warnRepository.ioExecutor(), () -> hinzufuegen(zielUuid, zielName, grund, ausfuehrer, silent, sender));
        }
        Objects.requireNonNull(zielUuid, "Die Ziel-UUID darf nicht null sein.");
        Objects.requireNonNull(zielName, "Der Zielname darf nicht null sein.");
        Objects.requireNonNull(grund, "Der Grund darf nicht null sein.");
        Objects.requireNonNull(ausfuehrer, "Der Ausführende darf nicht null sein.");
        ProtectionService schutz = this.protectionService;
        if (schutz != null) {
            try {
                if (!schutz.istErlaubteSelbstbestrafung(sender, zielUuid)
                        && schutz.istGeschuetzt(zielUuid, ProtectionService.IgnoreTyp.WARN)) {
                    LOG.warn("warn-hinzufuegen für {} abgewiesen: Ziel ist geschützt.", zielUuid);
                    throw new IllegalStateException("Warn für geschütztes Ziel ist nicht erlaubt.");
                }
            } catch (IllegalStateException e) {
                throw e;
            } catch (Exception e) {
                LOG.warn("Schutzcheck für Warn-Add {} fehlgeschlagen, breche sicherheitshalber ab.", zielUuid, e);
                throw new IllegalStateException("Warn bei unsicherem Schutzstatus ist nicht erlaubt.");
            }
        }
        WarnRecord record;
        int neueAnzahl;
        StoreLock.LOCK.writeLock().lock();
        try {
            record = warnRepository.hinzufuegenMitAnzahl(zielUuid, zielName, grund, ausfuehrer).record();
            neueAnzahl = aktiveAnzahl(zielUuid);
        } finally {
            StoreLock.LOCK.writeLock().unlock();
        }

        Map<String, String> platzhalter = new HashMap<>();
        platzhalter.put("spieler", zielName);
        platzhalter.put("ausfuehrer", ausfuehrer);
        platzhalter.put("grund", grund);
        platzhalter.put("id", String.valueOf(record.nummer()));
        platzhalter.put("anzahl", String.valueOf(neueAnzahl));

        zielInformieren(zielUuid, MessageKeys.ZIEL_WARN, platzhalter);

        if (historyService != null) {
            try {
                historyService.hinzufuegen(HistoryType.WARN_ADD, ausfuehrer, zielUuid, zielName, grund, null, silent);
            } catch (Exception e) {
                LOG.warn("Warn-Add-History für {} konnte nicht geschrieben werden.",
                        zielUuid, e);
            }
        }
        broadcasten(MessageKeys.BROADCAST_WARN_ADD, platzhalter, silent);
        if (logWriter != null) {
            logWriter.schreiben(HistoryType.WARN_ADD, ausfuehrer, zielName,
                    "Grund: " + grund + ", Nummer: " + record.nummer());
        }
        loeseWarnEskalationAus(zielUuid, record, silent, neueAnzahl);
        return record;
    }

    public void mitEskalation(Konfiguration configManager, VerstossService verstossService) {
        this.configManager = configManager;
        this.verstossService = verstossService;
    }

    public void mitSchutz(ProtectionService protectionService) {
        this.protectionService = protectionService;
    }

    private final java.util.concurrent.atomic.AtomicLong verworfeneEskalationen = new java.util.concurrent.atomic.AtomicLong();

    public long anzahlVerworfenerEskalationen() {
        return verworfeneEskalationen.get();
    }

    private void loeseWarnEskalationAus(UUID uuid, WarnRecord neu, boolean silent, int anzahl) {
        Konfiguration config = configManager;
        VerstossService verstoesse = verstossService;
        if (config == null || verstoesse == null) {
            return;
        }
        long jetzt = System.currentTimeMillis();
        long dauer = warnAblaufMillis();
        boolean aktiv = config.warnEskalationAktiv();
        // Zuerst frühere Schwellen in ihrer ursprünglichen Reihenfolge nachholen.
        for (WarnRecord warn : warnRepository.finden(uuid)) {
            var offen = warn.vormerkung();
            if (offen == null) {
                continue;
            }
            if (!aktiv || !warnRepository.fristAktiv(warn, jetzt) || !warn.istAktiv(jetzt, dauer)
                    || anzahl <= offen.schwelle()
                    || config.warnEskalationsStufeFuer(offen.schwelle()).filter(offen.stufe()::equals).isEmpty()) {
                warnRepository.erledigen(uuid, warn);
                continue;
            }
            if (eskaliere(config, verstoesse, uuid, warn, offen)) {
                warnRepository.erledigen(uuid, warn);
            }
        }
        if (!aktiv) {
            return;
        }
        config.warnEskalationsStufeFuer(anzahl).ifPresent(stufe -> {
            var einstufung = new WarnRecord.Vormerkung(anzahl, stufe, silent, neu.grund());
            if (!eskaliere(config, verstoesse, uuid, neu, einstufung)
                    && !warnRepository.vormerken(uuid, neu, einstufung)) {
                SpeicherTransaktion.verzoegere(() -> LOG.warn(
                        "Kein freier Platz für Warn-Eskalation von {} (gesamt verworfen: {}).",
                        uuid, verworfeneEskalationen.incrementAndGet()));
            }
        });
    }

    private boolean eskaliere(Konfiguration config, VerstossService verstoesse, UUID uuid,
                              WarnRecord warn, WarnRecord.Vormerkung offen) {
        try {
            feuereEskalation(config, verstoesse, uuid, warn.spielerName(), offen.ausloeser(),
                    warn.ausfuehrer(), offen.silent(), offen.schwelle(), offen.stufe());
            return true;
        } catch (VerstossService.AutoBannAktivException | VerstossService.ZielGeschuetztException e) {
            LOG.debug("Eskalation für {} bei {} Warnungen blockiert: {}", uuid, offen.schwelle(), e.getMessage());
            return false;
        }
    }

    private void feuereEskalation(Konfiguration config, VerstossService verstoesse, UUID zielUuid,
                                 String zielName, String warnGrund, String ausfuehrer,
                                 boolean silent, int anzahl, VerstossStufe effektiveStufe) {
        String grund = eskalationsGrund(config, warnGrund, anzahl, effektiveStufe);
        var ergebnis = verstoesse.ausWarn(zielUuid, zielName, grund, ausfuehrer, effektiveStufe, silent);
        VerstossRecord verstoss = ergebnis.record();
        Map<String, String> eskalationsPlatzhalter = new HashMap<>();
        eskalationsPlatzhalter.put("spieler", zielName);
        eskalationsPlatzhalter.put("ausfuehrer", ausfuehrer);
        eskalationsPlatzhalter.put("grund", grund);
        eskalationsPlatzhalter.put("warn-grund", warnGrund == null ? "" : warnGrund);
        eskalationsPlatzhalter.put("anzahl", String.valueOf(anzahl));
        eskalationsPlatzhalter.put("stufe", effektiveStufe.schluessel());
        eskalationsPlatzhalter.put("id", String.valueOf(verstoss.nummer()));
        eskalationsPlatzhalter.put("punkte", ergebnis.punkte() < 0 ? "?" : String.valueOf(ergebnis.punkte()));
        eskalationsPlatzhalter.put("max", String.valueOf(ergebnis.maximum()));
        if (istEskalationsBroadcastAktiv(config)) {
            broadcasten(MessageKeys.BROADCAST_WARN_ESKALATION, eskalationsPlatzhalter, silent);
        } else {
            broadcasten(MessageKeys.BROADCAST_VERSTOSS_ADD, eskalationsPlatzhalter, silent);
        }
        SpeicherTransaktion.protokolliereErfolg(LOG, "Warn-Eskalation: {} ({} Warns) erhielt automatisch einen {}-Verstoß.",
                zielName, anzahl, effektiveStufe.schluessel());
    }

    private boolean istEskalationsBroadcastAktiv(Konfiguration config) {
        try {
            if (!config.broadcastAktiv(MessageKeys.BROADCAST_WARN_ESKALATION)) {
                return false;
            }
            String text = config.broadcastNachricht(MessageKeys.BROADCAST_WARN_ESKALATION);
            return text != null && !text.isBlank();
        } catch (Exception e) {
            LOG.debug("Eskalations-Broadcast-Check fehlgeschlagen, nutze Standard-Verstoß-Broadcast.", e);
            return false;
        }
    }

    private String eskalationsGrund(Konfiguration config, String warnGrund, int anzahl,
                                    VerstossStufe stufe) {
        String template = null;
        try {
            template = config.standardGrund(MessageKeys.DEFAULT_WARN_ESKALATION_GRUND);
        } catch (Exception e) {
            LOG.debug("Eskalations-Grund-Template nicht lesbar, nutze Fallback.", e);
        }
        if (template == null || template.isBlank()) {
            template = "Automatische Eskalation bei %anzahl% Verwarnungen (Auslöser: %grund%)";
        }
        return template.replace("%anzahl%", String.valueOf(anzahl))
                .replace("%stufe%", stufe.schluessel())
                .replace("%grund%", warnGrund == null ? "" : warnGrund);
    }

    public Optional<WarnRecord> entfernen(UUID zielUuid, String zielName, int nummer, String ausfuehrer) {
        return entfernen(zielUuid, zielName, nummer, ausfuehrer, false);
    }

    public Optional<WarnRecord> entfernen(UUID zielUuid, String zielName, int nummer, String ausfuehrer,
                                          boolean silent) {
        if (!SpeicherTransaktion.istAktiv()) {
            return SpeicherTransaktion.ausfuehren(warnRepository.ioExecutor(), () -> entfernen(zielUuid, zielName, nummer, ausfuehrer, silent));
        }
        Objects.requireNonNull(zielUuid, "Die Ziel-UUID darf nicht null sein.");
        Objects.requireNonNull(zielName, "Der Zielname darf nicht null sein.");
        Objects.requireNonNull(ausfuehrer, "Der Ausführende darf nicht null sein.");
        Optional<WarnRecord> entfernt = warnRepository.entfernen(zielUuid, nummer);
        entfernt.ifPresent(warn -> {
            Map<String, String> platzhalter = new HashMap<>();
            platzhalter.put("spieler", zielName);
            platzhalter.put("ausfuehrer", ausfuehrer);
            platzhalter.put("id", String.valueOf(nummer));
            platzhalter.put("anzahl", String.valueOf(aktiveAnzahl(zielUuid)));
            zielInformieren(zielUuid, MessageKeys.ZIEL_WARN_ENTFERNT, platzhalter);
            if (historyService != null) {
                try {
                    historyService.hinzufuegen(HistoryType.WARN_REMOVE, ausfuehrer, zielUuid, zielName,
                            "Entfernt (Grund war: " + warn.grund() + ")", null, silent);
                } catch (Exception e) {
                    LOG.warn("Warn-Remove-History für {} konnte nicht geschrieben werden.", zielUuid, e);
                }
            }
            broadcasten(MessageKeys.BROADCAST_WARN_DELETE, platzhalter, silent);
            if (logWriter != null) {
                logWriter.schreiben(HistoryType.WARN_REMOVE, ausfuehrer, zielName, "Nummer: " + nummer);
            }
        });
        return entfernt;
    }

    public Optional<WarnRecord> bearbeiten(UUID zielUuid, String zielName, int nummer,
                                           String neuerGrund, String ausfuehrer) {
        return bearbeiten(zielUuid, zielName, nummer, neuerGrund, ausfuehrer, false);
    }

    public Optional<WarnRecord> bearbeiten(UUID zielUuid, String zielName, int nummer,
                                           String neuerGrund, String ausfuehrer, boolean silent) {
        if (!SpeicherTransaktion.istAktiv()) {
            return SpeicherTransaktion.ausfuehren(warnRepository.ioExecutor(), () -> bearbeiten(zielUuid, zielName, nummer, neuerGrund, ausfuehrer, silent));
        }
        Objects.requireNonNull(zielUuid, "Die Ziel-UUID darf nicht null sein.");
        Objects.requireNonNull(zielName, "Der Zielname darf nicht null sein.");
        Objects.requireNonNull(neuerGrund, "Der neue Grund darf nicht null sein.");
        Objects.requireNonNull(ausfuehrer, "Der Ausführende darf nicht null sein.");
        Optional<WarnRecord> bearbeitet = warnRepository.bearbeiten(zielUuid, nummer, neuerGrund);
        bearbeitet.ifPresent(warn -> {
            Map<String, String> platzhalter = new HashMap<>();
            platzhalter.put("spieler", zielName);
            platzhalter.put("ausfuehrer", ausfuehrer);
            platzhalter.put("grund", neuerGrund);
            platzhalter.put("id", String.valueOf(nummer));
            zielInformieren(zielUuid, MessageKeys.ZIEL_WARN_BEARBEITET, platzhalter);
            if (historyService != null) {
                try {
                    historyService.hinzufuegen(HistoryType.WARN_EDIT, ausfuehrer, zielUuid, zielName, neuerGrund, null, silent);
                } catch (Exception e) {
                    LOG.warn("Warn-Edit-History für {} konnte nicht geschrieben werden.",
                            zielUuid, e);
                }
            }
            broadcasten(MessageKeys.BROADCAST_WARN_EDIT, platzhalter, silent);
            if (logWriter != null) {
                logWriter.schreiben(HistoryType.WARN_EDIT, ausfuehrer, zielName,
                        "Nummer: " + nummer + ", Neuer Grund: " + neuerGrund);
            }
        });
        return bearbeitet;
    }

    public List<WarnRecord> findeWarns(UUID zielUuid) {
        Objects.requireNonNull(zielUuid, "Die Ziel-UUID darf nicht null sein.");
        return warnRepository.finden(zielUuid);
    }

    /**
     * Liefert nur noch gültige Verwarnungen. Abgelaufene Einträge bleiben in der
     * Persistenz erhalten, zählen aber nicht mehr für Eskalation und Status.
     */
    public List<WarnRecord> aktiveWarns(UUID zielUuid) {
        Objects.requireNonNull(zielUuid, "Die Ziel-UUID darf nicht null sein.");
        List<WarnRecord> alle = warnRepository.finden(zielUuid);
        if (alle == null || alle.isEmpty()) {
            return List.of();
        }
        long ablauf = warnAblaufMillis();
        if (ablauf <= 0) {
            return alle;
        }
        long jetzt = System.currentTimeMillis();
        return alle.stream()
                .filter(warn -> warn != null && warn.istAktiv(jetzt, ablauf))
                .toList();
    }

    public int anzahl(UUID zielUuid) {
        Objects.requireNonNull(zielUuid, "Die Ziel-UUID darf nicht null sein.");
        return aktiveAnzahl(zielUuid);
    }

    private int aktiveAnzahl(UUID zielUuid) {
        long ablauf = warnAblaufMillis();
        if (ablauf <= 0) {
            return warnRepository.anzahl(zielUuid);
        }
        return aktiveWarns(zielUuid).size();
    }

    private long warnAblaufMillis() {
        Konfiguration config = this.configManager;
        if (config == null) {
            return 0L;
        }
        try {
            return Math.max(0L, config.warnAblaufMillis());
        } catch (Exception e) {
            LOG.debug("Warn-Ablauf konnte nicht gelesen werden, nutze unbegrenzt.", e);
            return 0L;
        }
    }

    private void broadcasten(String typ, Map<String, String> platzhalter, boolean silent) {
        if (broadcastService == null) {
            return;
        }
        try {
            broadcastService.senden(typ, platzhalter, silent);
        } catch (Exception e) {
            LOG.warn("Warn-Broadcast '{}' fehlgeschlagen (Warn bleibt wirksam).", typ, e);
        }
    }

    private void zielInformieren(UUID zielUuid, String schluessel, Map<String, String> platzhalter) {
        var rueckmeldung2 = platzhalter == null ? null : new java.util.HashMap<>(platzhalter);
        if (SpeicherTransaktion.verzoegere(() -> zielInformieren(zielUuid, schluessel, rueckmeldung2))) {
            return;
        }
        if (messageService == null || verzeichnis == null) {
            return;
        }
        if (!verzeichnis.darfDirektAusfuehren()) {
            if (taskScheduler == null) {
                return;
            }
            try {
                taskScheduler.aufgabe(() -> zielInformieren(zielUuid, schluessel, platzhalter));
            } catch (IllegalStateException e) {
                LOG.debug("Ziel-Info nach Shutdown verworfen für {}", zielUuid);
            }
            return;
        }
        try {
            messageService.anSpieler(zielUuid, schluessel, platzhalter, verzeichnis);
        } catch (Exception e) {
            LOG.debug("Ziel-Info für {} konnte nicht gesendet werden.", zielUuid, e);
        }
    }
}
