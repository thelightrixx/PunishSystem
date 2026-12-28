package de.lightrixx.punish.command;

import de.lightrixx.punish.core.BefehlsSender;
import de.lightrixx.punish.core.Konfiguration;
import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.core.Permissions;
import de.lightrixx.punish.core.SpielerVerzeichnis;
import de.lightrixx.punish.model.CachedPlayer;
import de.lightrixx.punish.model.IpBanRecord;
import de.lightrixx.punish.service.MessageService;
import de.lightrixx.punish.service.ProtectionService;
import de.lightrixx.punish.storage.IpBanRepository;
import de.lightrixx.punish.storage.IpMuteRepository;
import de.lightrixx.punish.storage.IpTimeoutRepository;
import de.lightrixx.punish.storage.PlayerCache;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class DeleteIpCommand extends PunishCommand {

    private final IpBanRepository ipBanRepository;
    private final IpMuteRepository ipMuteRepository;
    private final IpTimeoutRepository ipTimeoutRepository;
    private volatile Runnable nachLoeschung;
    private volatile de.lightrixx.punish.storage.HistoryRepository historyRepository;

    public void mitHistoryRepository(de.lightrixx.punish.storage.HistoryRepository historyRepository) {
        this.historyRepository = historyRepository;
    }

    public void setNachLoeschung(Runnable nachLoeschung) {
        this.nachLoeschung = nachLoeschung;
    }

    public DeleteIpCommand(MessageService messageService,
                           Konfiguration configManager,
                           ProtectionService protectionService,
                           PlayerCache playerCache,
                           IpBanRepository ipBanRepository,
                           IpMuteRepository ipMuteRepository,
                           IpTimeoutRepository ipTimeoutRepository,
                           SpielerVerzeichnis verzeichnis) {
        super(messageService, configManager, protectionService, playerCache, null,
                Objects.requireNonNull(verzeichnis, "Das Spielerverzeichnis darf nicht null sein."));
        this.ipBanRepository = Objects.requireNonNull(ipBanRepository, "Das IpBanRepository darf nicht null sein.");
        this.ipMuteRepository = Objects.requireNonNull(ipMuteRepository, "Das IpMuteRepository darf nicht null sein.");
        this.ipTimeoutRepository = Objects.requireNonNull(ipTimeoutRepository, "Das IpTimeoutRepository darf nicht null sein.");
    }

    @Override
    protected String recht() {
        return Permissions.PUNISH_DELETEIP.node();
    }

    @Override
    public boolean unterstuetztScope() {
        return false;
    }

    @Override
    public void ausfuehren(BefehlsSender sender, String[] args) {
        // -s wird nur ausgewertet (Rechte-Prüfung + Entfernen aus den Argumenten):
        // Delete-IP sendet keine Rundmeldung an andere Moderatoren, es gibt also
        // nichts zu unterdrücken – die Rückmeldung an den Ausführenden bleibt.
        ScopeParser.SilentErgebnis silentErgebnis = silentAusArgsOhneScope(sender, args);
        args = silentErgebnis.bereinigteArgs();
        if (args.length < 1 || args[0] == null || args[0].isBlank()) {
            messageService.senden(sender, MessageKeys.DELETE_IP_SYNTAX);
            return;
        }
        String eingabe = args[0].trim();
        if (eingabe.contains("/")) {
            messageService.senden(sender, MessageKeys.IP_UNGUELTIG, Map.of("ip", eingabe));
            return;
        }
        UUID zielUuid = null;
        String kanonisch;
        try {
            kanonisch = IpBanRecord.kanonisieren(eingabe);
        } catch (IllegalArgumentException direktFehler) {
            Optional<CachedPlayer> ziel = ipSpieler(eingabe);
            if (ziel.isEmpty()) {
                messageService.senden(sender, MessageKeys.SPIELER_NICHT_GEFUNDEN, Map.of("spieler", eingabe));
                return;
            }
            if (istAbfrageZielGeschuetzt(sender, ziel.get().uuid())) {
                return;
            }
            zielUuid = ziel.get().uuid();
            String letzteIp = ziel.get().letzteIp();
            if (letzteIp == null || letzteIp.isBlank() || letzteIp.equalsIgnoreCase("unbekannt")) {
                messageService.senden(sender, MessageKeys.IP_NICHT_GEFUNDEN,
                        Map.of("spieler", ziel.get().name()));
                return;
            }
            try {
                kanonisch = IpBanRecord.kanonisieren(letzteIp);
            } catch (IllegalArgumentException e) {
                messageService.senden(sender, MessageKeys.IP_NICHT_GEFUNDEN,
                        Map.of("spieler", ziel.get().name()));
                return;
            }
        }
        if (istIpGeschuetzt(sender, kanonisch)) {
            return;
        }
        if (args.length > 2 || (args.length == 2 && !istBestaetigt(args))) {
            messageService.senden(sender, MessageKeys.DELETE_IP_SYNTAX);
            return;
        }
        String adresse = kanonisch;
        Ergebnis ergebnis;
        try {
            var umfang = loeschUmfang(adresse);
            if (!ipFreigegeben(sender, args, adresse, zielUuid, umfang, istBestaetigt(args), true)) {
                if (istBestaetigt(args)) {
                    vorschauErneuern(sender, "punish-delete-ip", args);
                } else {
                    sendeLoeschBestaetigung(sender, eingabe, adresse);
                }
                return;
            }
            ergebnis = playerCache.dauerhaftIp(() -> {
                if (!umfang.equals(loeschUmfang(adresse))) {
                    throw new IllegalStateException("Ziel der IP-Löschung hat sich geändert.");
                }
                return loesche(adresse);
            });
        } catch (RuntimeException e) {
            LOG.warn("IP-Löschung konnte nicht vollständig bestätigt werden.", e);
            messageService.senden(sender, MessageKeys.AKTION_FEHLGESCHLAGEN);
            return;
        }
        LOG.info("IP-Löschung bestätigt (Banns={}, Mutes={}, Timeouts={}, Cache={}, Verlauf={}).",
                ergebnis.banns(), ergebnis.mutes(), ergebnis.timeouts(), ergebnis.anonymisiert(), ergebnis.history());
        if (ergebnis.banns() + ergebnis.mutes() + ergebnis.timeouts() > 0) {
            Runnable push = nachLoeschung;
            if (push != null) {
                try {
                    push.run();
                } catch (Exception e) {
                    LOG.warn("Bridge-Sync nach IP-Löschung fehlgeschlagen (Caches evtl. veraltet).", e);
                }
            }
        }
        messageService.senden(sender, MessageKeys.DELETE_IP_ERFOLG, Map.of(
                "ip", PunishStatusCommand.maskeIp(sender, kanonisch),
                "banns", String.valueOf(ergebnis.banns()),
                "mutes", String.valueOf(ergebnis.mutes()),
                "timeouts", String.valueOf(ergebnis.timeouts()),
                "anzahl", String.valueOf(ergebnis.anonymisiert())));
    }

    private List<?> loeschUmfang(String ip) {
        var verlauf = Objects.requireNonNull(historyRepository, "History für IP-Löschung fehlt.");
        return List.of(java.util.Set.copyOf(ipBanRepository.alleFuer(ip)),
                java.util.Set.copyOf(ipMuteRepository.alleFuer(ip)),
                java.util.Set.copyOf(ipTimeoutRepository.alleFuer(ip)),
                java.util.Set.copyOf(playerCache.findeNachIpMitHistorie(ip)),
                verlauf.ipEintragsNummern(ip));
    }
    private record Ergebnis(int banns, int mutes, int timeouts, int anonymisiert, int history) { }

    private Ergebnis loesche(String ip) {
        var verlauf = Objects.requireNonNull(historyRepository, "History für IP-Löschung fehlt.");
        int banns = 0;
        int mutes = 0;
        int timeouts = 0;
        for (var eintrag : ipBanRepository.alleFuer(ip)) {
            if (ipBanRepository.entbannen(ip, eintrag.scope()).isPresent()) { banns++; }
        }
        for (var eintrag : ipMuteRepository.alleFuer(ip)) {
            if (ipMuteRepository.entmuten(ip, eintrag.scope()).isPresent()) { mutes++; }
        }
        for (var eintrag : ipTimeoutRepository.alleFuer(ip)) {
            if (ipTimeoutRepository.timeoutAufheben(ip, eintrag.scope()).isPresent()) { timeouts++; }
        }
        return new Ergebnis(banns, mutes, timeouts, playerCache.anonymisiereIpUndHistorie(ip),
                verlauf.loescheIpEintraege(ip));
    }

    private void sendeLoeschBestaetigung(BefehlsSender sender, String eingabe, String kanonisch) {
        String befehl = "/punish-delete-ip " + eingabe + " " + BESTAETIGUNGS_ARGUMENT;
        try {
            Component hinweis = messageService.komponente(MessageKeys.BESTAETIGUNG_NOETIG, Map.of());
            Component umfang = Component.text("Entfernt IP-Strafen, Cache-Zuordnungen und geladene History für "
                    + PunishStatusCommand.maskeIp(sender, kanonisch)
                    + ". Archive, Backups, Exporte und Logs bleiben erhalten.", NamedTextColor.YELLOW);
            Component klickbar = Component.text(befehl, NamedTextColor.WHITE)
                    .clickEvent(ClickEvent.suggestCommand(befehl));
            messageService.sendeKomponente(sender, hinweis.append(Component.newline()).append(umfang)
                    .append(Component.newline()).append(klickbar));
        } catch (Exception e) {
            LOG.debug("IP-Lösch-Bestätigung konnte nicht gesendet werden.", e);
        }
    }

    private boolean istIpGeschuetzt(BefehlsSender sender, String kanonisch) {
        try {
            for (CachedPlayer kandidat : playerCache.findeNachIpMitHistorie(kanonisch)) {
                if (kandidat != null && istAbfrageZielGeschuetzt(sender, kandidat.uuid())) {
                    return true;
                }
            }
        } catch (Exception e) {
            LOG.warn("Delete-IP: Schutzprüfung fehlgeschlagen.", e);
            if (protectionService.istFailClosed()) {
                messageService.senden(sender, MessageKeys.GESCHUETZT);
                return true;
            }
        }
        return false;
    }

    private boolean istAbfrageZielGeschuetzt(BefehlsSender sender, UUID zielUuid) {
        try {
            if (istGeschuetztAusgeblendet(zielUuid)) {
                messageService.senden(sender, MessageKeys.GESCHUETZT);
                return true;
            }
        } catch (Exception e) {
            if (protectionService.istFailClosed()) {
                messageService.senden(sender, MessageKeys.GESCHUETZT);
                return true;
            }
        }
        return false;
    }

    private boolean istGeschuetztAusgeblendet(UUID zielUuid) {
        if (zielUuid == null) {
            return false;
        }
        try {
            return protectionService.istGeschuetzt(zielUuid, ProtectionService.IgnoreTyp.ALTS);
        } catch (Exception e) {
            return protectionService.istFailClosed();
        }
    }

    @Override
    public String tooltipFuer(String vorschlag, String[] args) {
        String kategorie = kategorieTooltip(vorschlag);
        return kategorie != null && !kategorie.isBlank() ? kategorie : "Spieler oder IP";
    }

    @Override
    public List<String> vervollstaendigen(BefehlsSender sender, String[] args) {
        if (args.length <= 1) {
            String prefix = args.length == 0 ? "" : args[0];
            List<String> vorschlaege = new ArrayList<>(bestrafbareSpielerNamen());
            vorschlaege.addAll(spielerNamenMitPrefix(prefix, 25));
            vorschlaege.addAll(bekannteIps(prefix, 25));
            return filtere(vorschlaege.stream().distinct().toList(), prefix);
        }
        return List.of();
    }

    private List<String> bekannteIps(String prefix, int limit) {
        String vergleich = prefix == null ? "" : prefix.trim().toLowerCase(java.util.Locale.ROOT);
        List<String> treffer = new ArrayList<>();
        try {
            long jetzt = System.currentTimeMillis();
            for (IpBanRecord record : ipBanRepository.alle()) {
                if (record == null || record.ip() == null || record.ip().isBlank()) {
                    continue;
                }
                if (!record.istAktiv(jetzt)) {
                    continue;
                }
                String ip = record.ip().trim();
                if (!vergleich.isEmpty() && !ip.toLowerCase(java.util.Locale.ROOT).startsWith(vergleich)) {
                    continue;
                }
                if (!treffer.contains(ip)) {
                    treffer.add(ip);
                }
                if (treffer.size() >= Math.max(1, limit)) {
                    break;
                }
            }
        } catch (Exception e) {
            LOG.debug("IP-Vorschläge für Delete-IP fehlgeschlagen.", e);
        }
        return treffer;
    }
}
