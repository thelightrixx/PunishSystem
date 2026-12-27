package de.lightrixx.punish.velocity;

import com.velocitypowered.api.event.ResultedEvent;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import de.lightrixx.punish.core.AuftragsPlaner;
import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.core.Permissions;
import de.lightrixx.punish.core.SpielerVerzeichnis;
import de.lightrixx.punish.model.BanRecord;
import de.lightrixx.punish.model.CachedPlayer;
import de.lightrixx.punish.model.FreezeRecord;
import de.lightrixx.punish.model.IpBanRecord;
import de.lightrixx.punish.model.IpMuteRecord;
import de.lightrixx.punish.model.IpTimeoutRecord;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.model.TimeoutRecord;
import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.service.AutoBannService;
import de.lightrixx.punish.service.BanService;
import de.lightrixx.punish.service.BroadcastService;
import de.lightrixx.punish.service.FreezeService;
import de.lightrixx.punish.service.IpBanService;
import de.lightrixx.punish.service.IpMuteService;
import de.lightrixx.punish.service.IpTimeoutService;
import de.lightrixx.punish.service.MessageService;
import de.lightrixx.punish.service.MuteService;
import de.lightrixx.punish.service.ProtectionService;
import de.lightrixx.punish.service.ScreenTexte;
import de.lightrixx.punish.service.TimeoutService;
import de.lightrixx.punish.storage.BanRepository;
import de.lightrixx.punish.storage.PlayerCache;
import de.lightrixx.punish.storage.SpeicherTransaktion;
import de.lightrixx.punish.storage.VerpassteBroadcastsRepository;
import de.lightrixx.punish.util.ZeitFormat;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public final class StrafListener {

    private static final Logger LOG = LoggerFactory.getLogger(StrafListener.class);

    private final ProxyServer proxy;
    private final Logger logger;
    private final PlayerCache playerCache;
    private final BanService banService;
    private final IpBanService ipBanService;
    private final TimeoutService timeoutService;
    private final MuteService muteService;
    private final IpMuteService ipMuteService;
    private final IpTimeoutService ipTimeoutService;
    private final AutoBannService autoBannService;
    private final VelocityKonfiguration config;
    private final MessageService messageService;
    private final AuftragsPlaner planer;
    private final BrueckenKanal kanal;
    private final TunnelEmpfang tunnel;
    private final VerpassteBroadcastNachsendung nachsendung;
    private final BanRepository banRepository;
    private volatile BroadcastService altWacheBroadcast;
    private volatile ProtectionService altWacheProtection;
    private final ConcurrentHashMap<UUID, Long> altWacheCooldown =
            new ConcurrentHashMap<>();
    private volatile FreezeService freezeService;
    private volatile VpnBlocklistenDienst vpnBlocklistenDienst;
    private final Map<String, Long> vpnMeldungsCooldown = new HashMap<>();
    private final TunnelRateBegrenzer vpnMeldungsTempo =
            new TunnelRateBegrenzer(1.0d, 10.0d, System::currentTimeMillis);

    static final class TunnelRateBegrenzer {
        private final double proSekunde;
        private final double kapazitaet;
        private double tokens;
        private long letzteMillis;
        private final LongSupplier uhr;

        TunnelRateBegrenzer(double proSekunde, double kapazitaet,
                            LongSupplier uhr) {
            this.proSekunde = proSekunde;
            this.kapazitaet = kapazitaet;
            this.tokens = kapazitaet;
            this.uhr = uhr;
            this.letzteMillis = uhr.getAsLong();
        }

        synchronized boolean versuche() {
            long jetzt = uhr.getAsLong();
            long vergangen = Math.max(0L, jetzt - letzteMillis);
            letzteMillis = jetzt;
            tokens = Math.min(kapazitaet, tokens + vergangen * proSekunde / 1000.0d);
            if (tokens >= 1.0d) {
                tokens -= 1.0d;
                return true;
            }
            return false;
        }
    }

    @SuppressWarnings("checkstyle:parameternumber")
    public StrafListener(ProxyServer proxy, Logger logger, PlayerCache playerCache,
                         BanService banService, IpBanService ipBanService,
                         TimeoutService timeoutService, MuteService muteService,
                         AutoBannService autoBannService, VelocityKonfiguration config,
                         MessageService messageService, AuftragsPlaner planer,
                         BanRepository banRepository, BrueckenKanal kanal) {
        this(proxy, logger, playerCache, banService, ipBanService, timeoutService, muteService,
                null, null, autoBannService, config, messageService, planer, banRepository, kanal);
    }

    @SuppressWarnings("checkstyle:parameternumber")
    public StrafListener(ProxyServer proxy, Logger logger, PlayerCache playerCache,
                         BanService banService, IpBanService ipBanService,
                         TimeoutService timeoutService, MuteService muteService,
                         IpMuteService ipMuteService, IpTimeoutService ipTimeoutService,
                         AutoBannService autoBannService, VelocityKonfiguration config,
                         MessageService messageService, AuftragsPlaner planer,
                         BanRepository banRepository, BrueckenKanal kanal) {
        this(proxy, logger, playerCache, banService, ipBanService, timeoutService, muteService,
                ipMuteService, ipTimeoutService, autoBannService, config, messageService,
                planer, banRepository, kanal, null);
    }

    @SuppressWarnings("checkstyle:parameternumber")
    public StrafListener(ProxyServer proxy, Logger logger, PlayerCache playerCache,
                         BanService banService, IpBanService ipBanService,
                         TimeoutService timeoutService, MuteService muteService,
                         IpMuteService ipMuteService, IpTimeoutService ipTimeoutService,
                         AutoBannService autoBannService, VelocityKonfiguration config,
                         MessageService messageService, AuftragsPlaner planer,
                         BanRepository banRepository, BrueckenKanal kanal,
                         GuiBrueckenDienst guiDienst) {
        this.proxy = Objects.requireNonNull(proxy, "Der Proxy darf nicht null sein.");
        this.logger = Objects.requireNonNull(logger, "Der Logger darf nicht null sein.");
        this.playerCache = Objects.requireNonNull(playerCache, "Der PlayerCache darf nicht null sein.");
        this.banService = Objects.requireNonNull(banService, "Der BanService darf nicht null sein.");
        this.ipBanService = Objects.requireNonNull(ipBanService, "Der IpBanService darf nicht null sein.");
        this.timeoutService = Objects.requireNonNull(timeoutService, "Der TimeoutService darf nicht null sein.");
        this.muteService = Objects.requireNonNull(muteService, "Der MuteService darf nicht null sein.");
        this.ipMuteService = ipMuteService;
        this.ipTimeoutService = ipTimeoutService;
        this.autoBannService = Objects.requireNonNull(autoBannService, "Der AutoBannService darf nicht null sein.");
        this.config = Objects.requireNonNull(config, "Die Konfiguration darf nicht null sein.");
        this.messageService = Objects.requireNonNull(messageService, "Der MessageService darf nicht null sein.");
        this.planer = Objects.requireNonNull(planer, "Der Planer darf nicht null sein.");
        this.kanal = Objects.requireNonNull(kanal, "Der Kanal darf nicht null sein.");
        this.tunnel = new TunnelEmpfang(proxy, logger, playerCache, planer, kanal, guiDienst);
        this.banRepository = banRepository;
        this.nachsendung = new VerpassteBroadcastNachsendung(proxy, logger, config, planer);
    }

    public void setAltWache(BroadcastService broadcastService,
                            ProtectionService protectionService) {
        this.altWacheBroadcast = broadcastService;
        this.altWacheProtection = protectionService;
    }

    public void setPlatzhalterDienst(PlatzhalterDienst platzhalterDienst) {
        tunnel.setPlatzhalterDienst(platzhalterDienst);
    }

    public void setChatfilterStaffel(ChatfilterStaffelService chatfilterStaffel) {
        tunnel.setChatfilterStaffel(chatfilterStaffel);
    }

    public void setFreezeService(FreezeService freezeService) {
        this.freezeService = freezeService;
    }

    void setVpnBlocklistenDienst(VpnBlocklistenDienst vpnBlocklistenDienst) {
        this.vpnBlocklistenDienst = Objects.requireNonNull(vpnBlocklistenDienst);
    }

    public void setModellVerteilung(ModellVerteilung modellVerteilung) {
        tunnel.setModellVerteilung(modellVerteilung);
    }

    public void setTextVerteilung(TextVerteilung textVerteilung) {
        tunnel.setTextVerteilung(textVerteilung);
    }

    public void setUpdateVerteilung(UpdateVerteilung updateVerteilung) {
        tunnel.setUpdateVerteilung(updateVerteilung);
    }

    public void setVerpasstNachsendung(VerpassteBroadcastsRepository ablage,
                                       SpielerVerzeichnis verzeichnis,
                                       BroadcastService broadcastService) {
        nachsendung.setDienste(ablage, verzeichnis);
        broadcastService.mitLiveZustellung(nachsendung::sendeLive);
    }

    @Subscribe(priority = -32767)
    public void onLogin(LoginEvent event) {
        if (!event.getResult().isAllowed()) {
            return;
        }
        Player spieler;
        UUID uuid;
        String name;
        try {
            spieler = event.getPlayer();
            uuid = Objects.requireNonNull(spieler.getUniqueId(), "UUID fehlt");
            name = Objects.requireNonNull(spieler.getUsername(), "Spielername fehlt");
        } catch (RuntimeException e) {
            boolean sperren = beiFehlerSperren();
            logger.warn("Spielerdaten beim Login nicht lesbar. Login {}.", sperren ? "verweigert" : "zugelassen", e);
            if (sperren) {
                event.setResult(ResultedEvent.ComponentResult.denied(fallbackSperre()));
            }
            return;
        }
        long jetzt = System.currentTimeMillis();
        String ip = ipVon(spieler);

        boolean vorabVollstaendig;
        try {
            vorabVollstaendig = migriereVorab(uuid, name, jetzt);
        } catch (RuntimeException e) {
            vorabVollstaendig = false;
            logger.warn("Vorab-Migration (Login) fehlgeschlagen.", e);
        }

        Component sperre;
        boolean failClosed = beiFehlerSperren();
        try {
            sperre = loginSperre(uuid, name, ip, jetzt);
        } catch (RuntimeException e) {
            logger.warn("Sperrprüfung beim Login für '{}' fehlgeschlagen ({}).", name,
                    failClosed ? "fail-closed, Login verweigert" : "fail-open, Login erlaubt", e);
            sperre = failClosed ? fallbackSperre() : null;
        }
        if (!vorabVollstaendig) {
            logger.warn("Vorab-Migration für '{}' unvollständig ({}).", name,
                    failClosed ? "fail-closed, Login verweigert" : "fail-open, übrige Sperrprüfung gilt weiter");
            if (sperre == null && failClosed) { sperre = fallbackSperre(); }
        }
        if (sperre != null) {
            try {
                event.setResult(ResultedEvent.ComponentResult.denied(sperre));
            } catch (RuntimeException e) {
                logger.warn("Login-Deny für '{}' fehlgeschlagen, trenne ersatzweise.", name, e);
                try {
                    spieler.disconnect(sperre);
                } catch (RuntimeException ex) {
                    logger.debug("Ersatz-Disconnect beim Login fehlgeschlagen.", ex);
                }
            }
            return;
        }
        synchronized (nachsendung.sitzungssperre(uuid)) {
            long basis = jetzt;
            try {
                basis = Math.min(jetzt, playerCache.finden(uuid).map(CachedPlayer::zuletztGesehen).orElse(jetzt));
            } catch (RuntimeException e) {
                logger.debug("Login-Basis für '{}' fehlgeschlagen, nutze Login-Zeit.", name, e);
            }
            nachsendung.merkeLogin(uuid, spieler, basis, jetzt);
            try {
                playerCache.aktualisieren(new CachedPlayer(uuid, name, ip, jetzt));
            } catch (RuntimeException e) {
                logger.debug("PlayerCache-Update beim Login für '{}' fehlgeschlagen.", name, e);
            }
        }
        pruefeAltWache(uuid, name, ip);
    }

    private void pruefeAltWache(UUID uuid, String name, String ip) {
        BanRepository banns = this.banRepository;
        BroadcastService broadcast = this.altWacheBroadcast;
        if (banns == null || broadcast == null || ip == null || ip.isBlank()
                || "unbekannt".equalsIgnoreCase(ip.trim())) {
            return;
        }
        try {
            if (!config.altWacheAktiv()) {
                return;
            }
        } catch (RuntimeException e) {
            logger.debug("Alt-Wache-Aktiv-Lookup fehlgeschlagen, überspringe Prüfung.", e);
            return;
        }
        long jetzt = System.currentTimeMillis();
        long cooldownMillis = Math.max(1L, config.altWacheCooldownMinuten()) * 60_000L;
        Long letzter = altWacheCooldown.get(uuid);
        if (letzter != null && jetzt - letzter < cooldownMillis) {
            return;
        }
        planer.aufgabeAsync(() -> {
            try {
                List<CachedPlayer> kandidaten = playerCache.findeNachIpMitHistorie(ip);
                if (kandidaten == null || kandidaten.isEmpty()) {
                    return;
                }
                long zeit = System.currentTimeMillis();
                List<String> aktiveAlts = new ArrayList<>();
                for (CachedPlayer kandidat : kandidaten) {
                    if (kandidat == null || uuid.equals(kandidat.uuid())) {
                        continue;
                    }
                    if (istAltGeschuetzt(kandidat.uuid())) {
                        continue;
                    }
                    List<BanRecord> liste = banns.alleFuer(kandidat.uuid());
                    if (liste == null || liste.isEmpty()) {
                        continue;
                    }
                    boolean aktiv = false;
                    for (BanRecord bann : liste) {
                        if (bann != null && bann.istAktiv(zeit)) {
                            aktiv = true;
                            break;
                        }
                    }
                    if (aktiv) {
                        aktiveAlts.add(kandidat.name());
                    }
                }
                if (aktiveAlts.isEmpty()) {
                    return;
                }
                Long vorher = altWacheCooldown.get(uuid);
                if (vorher == null ? altWacheCooldown.putIfAbsent(uuid, zeit) != null
                        : zeit - vorher < cooldownMillis || !altWacheCooldown.replace(uuid, vorher, zeit)) {
                    return;
                }
                Map<String, String> platzhalter = new HashMap<>();
                platzhalter.put("spieler", name);
                platzhalter.put("alt", String.join(", ", aktiveAlts));
                platzhalter.put("anzahl", String.valueOf(aktiveAlts.size()));
                platzhalter.put("ip", maskiereIp(ip));
                broadcast.senden(MessageKeys.BROADCAST_ALT_WACHE, platzhalter);
            } catch (RuntimeException e) {
                logger.debug("Alt-Wache-Prüfung für '{}' fehlgeschlagen.", name, e);
            }
        });
    }

    void bereinigeAltWacheCooldowns(long jetzt) {
        long cooldownMillis = Math.max(1L, config.altWacheCooldownMinuten()) * 60_000L;
        altWacheCooldown.values().removeIf(zeit -> jetzt - zeit >= cooldownMillis);
    }

    private boolean istAltGeschuetzt(UUID zielUuid) {
        ProtectionService protection = this.altWacheProtection;
        if (protection == null || zielUuid == null) {
            return false;
        }
        try {
            return protection.istGeschuetzt(zielUuid,
                    ProtectionService.IgnoreTyp.ALTS);
        } catch (RuntimeException e) {
            logger.warn("Alt-Schutzprüfung für {} fehlgeschlagen.", zielUuid, e);
            return false;
        }
    }

    private static String maskiereIp(String ip) {
        String text = ip == null ? "" : ip.trim();
        int doppelpunkt = text.indexOf(':');
        if (doppelpunkt >= 0) {
            int ende = text.lastIndexOf(':');
            if (ende > 0) {
                return text.substring(0, ende) + ":*";
            }
            return text;
        }
        int letzterPunkt = text.lastIndexOf('.');
        if (letzterPunkt <= 0) {
            return text;
        }
        return text.substring(0, letzterPunkt) + ".*";
    }

    private synchronized boolean vpnMeldungFaellig(String ip, long jetzt) {
        long cooldown = Math.max(1L, config.vpnSchutzMeldungsCooldownSekunden()) * 1000L;
        vpnMeldungsCooldown.values().removeIf(zeit -> jetzt - zeit >= cooldown);
        if (vpnMeldungsCooldown.containsKey(ip) || !vpnMeldungsTempo.versuche()) {
            return false;
        }
        vpnMeldungsCooldown.put(ip, jetzt);
        return true;
    }

    private void meldeVpnTreffer(UUID uuid, String name, String ip, VpnBlocklistenDienst.Ergebnis ergebnis, long jetzt) {
        if (ergebnis.aktion() == VpnBlocklistenDienst.Aktion.MELDEN && !vpnMeldungFaellig(ip, jetzt)) {
            return;
        }
        String details = ergebnis.treffer().stream().map(t -> t.quelle().name() + " ["
                + t.quelle().art() + ", " + t.cidr() + "]").collect(Collectors.joining("; "));
        logger.info("VPN-Treffer aktion={} spieler={} uuid={} ip={} treffer={}",
                ergebnis.aktion(), name, uuid, ip, details);
        if (!config.vpnSchutzTeamMeldungen()) {
            return;
        }
        String schluessel = ergebnis.aktion() == VpnBlocklistenDienst.Aktion.SPERREN
                ? MessageKeys.VPN_TEAM_GESPERRT : MessageKeys.VPN_TEAM_HINWEIS;
        for (var spieler : proxy.getAllPlayers()) {
            try {
                var empfaenger = new VelocitySender(spieler);
                if (!empfaenger.hatRecht(Permissions.MESSAGE_VPN.node())) {
                    continue;
                }
                boolean ipSichtbar = empfaenger.hatRecht(Permissions.PUNISH_ALTS.node());
                String quellen = ipSichtbar ? details : ergebnis.treffer().stream().map(t -> t.quelle().name()
                        + " [" + t.quelle().art() + "]").collect(Collectors.joining("; "));
                messageService.senden(empfaenger, schluessel,
                        Map.of("spieler", name, "ip", ipSichtbar ? ip : maskiereIp(ip), "treffer", quellen));
            } catch (RuntimeException e) {
                logger.warn("VPN-Team-Meldung konnte nicht zugestellt werden.", e);
            }
        }
    }

    private boolean migriereVorab(UUID uuid, String name, long jetzt) {
        var bann = banService.findeVorabBannNachName(name, uuid).filter(b -> b.istAktiv(jetzt));
        var mute = muteService.findeVorabMuteNachName(name, uuid).filter(m -> m.istAktiv(jetzt));
        var timeout = timeoutService.findeVorabTimeoutNachName(name, uuid).filter(t -> t.istAktiv(jetzt));
        if (bann.isEmpty() && mute.isEmpty() && timeout.isEmpty()) {
            return true;
        }
        // Auch bei abgewiesenem Erstlogin muss die echte UUID für die Aufhebung erreichbar sein.
        return SpeicherTransaktion.ausfuehren(banRepository.ioExecutor(), () -> {
            boolean migriert = bann.flatMap(b -> banService.migriereVorabBann(b.spielerUuid(), uuid, name)).isPresent();
            migriert |= mute.flatMap(m -> muteService.migriereVorabMute(m.spielerUuid(), uuid, name)).isPresent();
            migriert |= timeout.flatMap(t -> timeoutService.migriereVorabTimeout(t.spielerUuid(), uuid, name)).isPresent();
            if (migriert) {
                playerCache.registriereMigration(uuid, name, jetzt);
            }
            return true;
        });
    }

    private boolean beiFehlerSperren() {
        try {
            return config.schutzFailClosed();
        } catch (RuntimeException e) {
            logger.warn("Schutzmodus nicht lesbar. Bei fehlgeschlagener Sperrprüfung wird der Zugang verweigert.", e);
            return true;
        }
    }

    private Component fallbackSperre() {
        try {
            return MiniMessage.miniMessage()
                    .deserialize("<red>Login derzeit nicht möglich. Bitte erneut versuchen.");
        } catch (RuntimeException e) {
            logger.debug("Fallback-Sperrtext konnte nicht formatiert werden.", e);
            return Component.text("Login derzeit nicht möglich. Bitte erneut versuchen.");
        }
    }

    private Component loginSperre(UUID uuid, String name, String ip, long jetzt) {
        boolean ipUnbekannt = "unbekannt".equalsIgnoreCase(ip);
        if (ipUnbekannt) {
            if (beiFehlerSperren()) {
                logger.warn("IP für '{}' nicht lesbar – Login wird fail-closed verweigert.", name);
                return fallbackSperre();
            }
            logger.warn("IP für '{}' nicht lesbar – IP-Prüfungen werden fail-open übersprungen.", name);
        }
        Optional<BanRecord> bann;
        try {
            bann = banService.findeAbdeckend(uuid, ServerScope.global());
        } catch (RuntimeException e) {
            throw new IllegalStateException("Ban-Lookup (Login) fehlgeschlagen.", e);
        }
        if (bann.isPresent() && bann.get().istAktiv(jetzt)) {
            try {
                return ScreenTexte.baueBannScreen(bann.get(), jetzt, config);
            } catch (RuntimeException e) {
                logger.warn("Bann-Screen für '{}' konnte nicht gebaut werden, nutze Fallback.", name, e);
                return fallbackSperre();
            }
        } else if (bann.isPresent()) {

            boolean auto = bann.get().autoBann();
            planer.aufgabeAsync(() -> {
                try {
                    if (auto) {
                        autoBannService.behandleAutoBannAblaufNachLogin(uuid, name);
                    } else {
                        banService.bereinigeAblauf(uuid, name, "System");
                    }
                } catch (RuntimeException e) {
                    logger.debug("Nachgelagerter Ban-Cleanup fehlgeschlagen.", e);
                }
            });
        }
        if (!ipUnbekannt) {
            Optional<IpBanRecord> ipBann;
            try {
                ipBann = ipBanService.ipFindeAbdeckend(ip, ServerScope.global());
            } catch (RuntimeException e) {
                throw new IllegalStateException("IP-Bann-Lookup (Login) fehlgeschlagen.", e);
            }
            if (ipBann.isPresent() && ipBann.get().istAktiv(jetzt)) {
                try {
                    return ScreenTexte.baueIpBannScreen(ipBann.get(), config);
                } catch (RuntimeException e) {
                    logger.warn("IP-Bann-Screen für '{}' konnte nicht gebaut werden, nutze Fallback.", name, e);
                    return fallbackSperre();
                }
            } else if (ipBann.isPresent()) {
                planer.aufgabeAsync(() -> {
                    try {
                        ipBanService.bereinigeAblauf(ip, "System");
                    } catch (RuntimeException e) {
                        logger.debug("Nachgelagerter IP-Cleanup fehlgeschlagen.", e);
                    }
                });
            }
        } else {
            logger.warn("IP für '{}' nicht lesbar – IP-Bann-Prüfung übersprungen (Fail-Open in der IP-Dimension).", name);
        }
        var vpn = vpnBlocklistenDienst;
        if (!ipUnbekannt && vpn != null) {
            var ergebnis = vpn.pruefe(ip);
            if (ergebnis.aktion() == VpnBlocklistenDienst.Aktion.SPERREN
                    || ergebnis.aktion() == VpnBlocklistenDienst.Aktion.MELDEN) {
                try {
                    meldeVpnTreffer(uuid, name, ip, ergebnis, jetzt);
                } catch (RuntimeException e) {
                    logger.warn("VPN-Treffer konnte nicht gemeldet werden; Login-Entscheidung bleibt erhalten.", e);
                }
            }
            if (ergebnis.aktion() == VpnBlocklistenDienst.Aktion.SPERREN) {
                Component nachricht = messageService.komponenteOhnePraefix(MessageKeys.VPN_GESPERRT, Map.of());
                return config.vpnSchutzFehlmeldungslink()
                        .<Component>map(link -> Component.empty()
                                .append(nachricht)
                                .append(Component.newline())
                                .append(Component.text(link, NamedTextColor.AQUA).clickEvent(ClickEvent.openUrl(link))))
                        .orElse(nachricht);
            }
        }
        Optional<TimeoutRecord> timeout;
        try {
            timeout = timeoutService.findeAbdeckend(uuid, ServerScope.global());
        } catch (RuntimeException e) {
            throw new IllegalStateException("Timeout-Lookup (Login) fehlgeschlagen.", e);
        }
        if (timeout.isPresent() && timeout.get().istAktiv(jetzt)) {
            try {
                return timeoutService.baueTimeoutScreen(timeout.get(), jetzt);
            } catch (RuntimeException e) {
                logger.warn("Timeout-Screen für '{}' konnte nicht gebaut werden, nutze Fallback.", name, e);
                return fallbackSperre();
            }
        } else if (timeoutService.hatEintrag(uuid)) {
            planer.aufgabeAsync(() -> {
                try {
                    timeoutService.bereinigeAbgelaufeneFuerUuid(uuid, "System");
                } catch (RuntimeException e) {
                    logger.debug("Nachgelagerter Timeout-Cleanup fehlgeschlagen.", e);
                }
            });
        }
        if (ipTimeoutService != null && !ipUnbekannt) {
            Optional<IpTimeoutRecord> ipTimeout;
            try {
                ipTimeout = ipTimeoutService.findeAbdeckend(ip, ServerScope.global());
            } catch (RuntimeException e) {
                throw new IllegalStateException("IP-Timeout-Lookup (Login) fehlgeschlagen.", e);
            }
            if (ipTimeout.isPresent() && ipTimeout.get().istAktiv(jetzt)) {
                try {
                    return ipTimeoutService.baueIpTimeoutScreen(ipTimeout.get(), jetzt);
                } catch (RuntimeException e) {
                    logger.warn("IP-Timeout-Screen für '{}' konnte nicht gebaut werden, nutze Fallback.", name, e);
                    return fallbackSperre();
                }
            } else if (ipTimeout.isPresent()) {
                String ipKopie = ip;
                planer.aufgabeAsync(() -> {
                    try {
                        ipTimeoutService.bereinigeAbgelaufeneFuerIp(ipKopie, "System");
                    } catch (RuntimeException e) {
                        logger.debug("Nachgelagerter IP-Timeout-Cleanup fehlgeschlagen.", e);
                    }
                });
            }
        }
        return null;
    }

    @Subscribe(priority = -32767)
    public void onCommand(CommandExecuteEvent event) {
        if (!(event.getCommandSource() instanceof Player spieler)
                || (!event.getResult().isAllowed() && !event.getResult().isForwardToServer())) {
            return;
        }
        UUID uuid = spieler.getUniqueId();
        String server = spieler.getCurrentServer()
                .map(v -> v.getServerInfo().getName()).orElse(ServerScope.UNBEKANNT_WERT);
        long jetzt = System.currentTimeMillis();
        String schluessel;
        Map<String, String> platzhalter;
        FreezeService freezes = freezeService;
        var freeze = freezes == null ? Optional.<FreezeRecord>empty()
                : freezes.findeAktivenFreezeFuer(uuid, jetzt, server);
        if (freeze.isPresent()) {
            var record = freeze.get();
            schluessel = MessageKeys.FREEZE_BLOCKIERT;
            platzhalter = Map.of("grund", record.grund(), "verbleibend",
                    ZeitFormat.formatRestzeit(record.verbleibendeMillis(jetzt)));
        } else {
            String befehl = "/" + BrueckenBefehle.tunnelBasisFuer(
                    event.getResult().getCommand().orElse(event.getCommand()));
            boolean blockiert = config.muteBlockierteBefehle().stream().anyMatch(eintrag ->
                    eintrag.endsWith("*")
                            ? befehl.startsWith(eintrag.substring(0, eintrag.length() - 1))
                            : befehl.equals(eintrag));
            if (!blockiert) {
                return;
            }
            var mute = muteService.findeAktivenMuteFuer(uuid, jetzt, server);
            if (mute.isPresent()) {
                var record = mute.get();
                platzhalter = Map.of("grund", record.grund(), "verbleibend",
                        ZeitFormat.formatRestzeit(record.verbleibendeMillis(jetzt)));
            } else {
                var ipMute = ipMuteService == null ? Optional.<IpMuteRecord>empty()
                        : ipMuteService.findeAktivenMuteFuer(ipVon(spieler), jetzt, server);
                if (ipMute.isEmpty()) {
                    return;
                }
                var record = ipMute.get();
                platzhalter = Map.of("grund", record.grund(), "verbleibend",
                        ZeitFormat.formatRestzeit(record.verbleibendeMillis(jetzt)));
            }
            schluessel = MessageKeys.MUTE_BLOCKIERT;
        }
        if (event.getInvocationInfo().signedState() == CommandExecuteEvent.SignedState.SIGNED_WITH_ARGS) {
            event.setResult(CommandExecuteEvent.CommandResult.forwardToServer());
            return;
        }
        event.setResult(CommandExecuteEvent.CommandResult.denied());
        messageService.senden(new VelocitySender(spieler), schluessel, platzhalter);
    }

    @Subscribe(priority = -32767)
    public void onPreConnect(ServerPreConnectEvent event) {
        Player spieler;
        UUID uuid;
        String serverName;
        try {
            var ziel = event.getResult().getServer().orElse(null);
            if (ziel == null) {
                return;
            }
            spieler = event.getPlayer();
            uuid = Objects.requireNonNull(spieler.getUniqueId(), "UUID fehlt");
            serverName = ziel.getServerInfo().getName();
        } catch (RuntimeException e) {
            boolean sperren = beiFehlerSperren();
            logger.warn("Spieler oder Zielserver nicht lesbar. Serverwechsel {}.",
                    sperren ? "verweigert" : "zugelassen", e);
            if (sperren) {
                event.setResult(ServerPreConnectEvent.ServerResult.denied());
            }
            return;
        }
        if (serverName == null || serverName.isBlank()) {
            verweigereServerwechsel(event, spieler, fallbackSperre());
            return;
        }
        Component sperre = serverSperre(spieler, uuid, serverName, System.currentTimeMillis());
        if (sperre != null) {
            verweigereServerwechsel(event, spieler, sperre);
        }
    }

    private Component serverSperre(Player spieler, UUID uuid, String serverName, long jetzt) {
        boolean failClosed = beiFehlerSperren();
        Component sperre = pruefeServerStrafe("Bann", uuid, failClosed,
                () -> banService.findeWirksam(uuid, serverName).filter(bann -> bann.istAktiv(jetzt)),
                bann -> ScreenTexte.baueBannScreen(bann, jetzt, config));
        if (sperre != null) {
            return sperre;
        }
        String ip = ipVon(spieler);
        boolean ipBekannt = !"unbekannt".equals(ip);
        if (!ipBekannt) {
            logger.warn("IP für {} beim Serverwechsel nicht lesbar. {}.", uuid,
                    failClosed ? "Zugang verweigert" : "IP-Prüfungen übersprungen");
            if (failClosed) {
                return fallbackSperre();
            }
        } else {
            sperre = pruefeServerStrafe("IP-Bann", uuid, failClosed,
                    () -> ipBanService.findeWirksam(ip, serverName).filter(bann -> bann.istAktiv(jetzt)),
                    bann -> ScreenTexte.baueIpBannScreen(bann, config));
            if (sperre != null) {
                return sperre;
            }
        }
        sperre = pruefeServerStrafe("Timeout", uuid, failClosed,
                () -> timeoutService.findeWirksamOhneCleanup(uuid, serverName, jetzt),
                timeout -> timeoutService.baueTimeoutScreen(timeout, jetzt));
        if (sperre != null || ipTimeoutService == null || !ipBekannt) {
            return sperre;
        }
        return pruefeServerStrafe("IP-Timeout", uuid, failClosed,
                () -> ipTimeoutService.findeWirksamOhneCleanup(ip, serverName, jetzt),
                timeout -> ipTimeoutService.baueIpTimeoutScreen(timeout, jetzt));
    }

    private <T> Component pruefeServerStrafe(String art, UUID uuid, boolean failClosed,
                                             Supplier<Optional<T>> suche,
                                             Function<T, Component> hinweis) {
        Optional<T> strafe;
        try {
            strafe = Objects.requireNonNull(suche.get());
        } catch (RuntimeException e) {
            logger.warn("{} für {} beim Serverwechsel nicht prüfbar. {}.", art, uuid,
                    failClosed ? "Zugang verweigert" : "Übrige Prüfungen bleiben aktiv", e);
            return failClosed ? fallbackSperre() : null;
        }
        if (strafe.isEmpty()) {
            return null;
        }
        // Eine bereits festgestellte Strafe gilt auch dann, wenn ihr Text fehlerhaft ist.
        try {
            return Objects.requireNonNull(hinweis.apply(strafe.get()));
        } catch (RuntimeException e) {
            logger.warn("{}-Hinweis für {} nicht verfügbar. Verwende den Ersatztext.", art, uuid, e);
            return fallbackSperre();
        }
    }

    private void verweigereServerwechsel(ServerPreConnectEvent event, Player spieler, Component grund) {
        event.setResult(ServerPreConnectEvent.ServerResult.denied());
        try {
            if (event.getPreviousServer() == null) {
                spieler.disconnect(grund);
            } else {
                spieler.sendMessage(grund);
            }
        } catch (RuntimeException e) {
            logger.warn("Sperrhinweis beim verweigerten Serverwechsel fehlgeschlagen.", e);
        }
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        Player spieler = event.getPlayer();
        UUID uuid = spieler.getUniqueId();
        synchronized (nachsendung.sitzungssperre(uuid)) {
            long jetzt = System.currentTimeMillis();
            if (!nachsendung.entferneLogin(uuid, spieler, jetzt)) {
                return;
            }
            try {
                playerCache.finden(uuid).ifPresent(alt -> playerCache.aktualisieren(alt.mitZuletztGesehen(jetzt)));
            } catch (RuntimeException e) {
                logger.debug("PlayerCache-Nachupdate beim Disconnect fehlgeschlagen.", e);
            }
        }
    }

    @Subscribe
    public void onServerConnected(ServerConnectedEvent event) {
        try {
            kanal.mutePushAn(event.getServer());
        } catch (RuntimeException e) {
            logger.debug("Mute-Heilung nach Serverwechsel fehlgeschlagen.", e);
        }
        Player spieler;
        UUID uuid;
        try {
            spieler = event.getPlayer();
            uuid = spieler.getUniqueId();
        } catch (RuntimeException e) {
            logger.debug("ServerConnected ohne Spielerdaten, keine Verpasst-Nachsendung.", e);
            return;
        }
        nachsendung.beiServerbeitritt(uuid, spieler);
        try {
            String server = event.getServer().getServerInfo().getName();
            boolean erstbeitritt = event.getPreviousServer().isEmpty();
            planer.spaeter(() -> sendeMuteBeimBeitritt(spieler, server, erstbeitritt), 20L);
        } catch (RuntimeException e) {
            logger.debug("Mute-Hinweis beim Serverbeitritt konnte nicht geplant werden.", e);
        }
    }

    private void sendeMuteBeimBeitritt(Player spieler, String server, boolean erstbeitritt) {
        UUID uuid = spieler.getUniqueId();
        try {
            if (proxy.getPlayer(uuid).orElse(null) != spieler || spieler.getCurrentServer()
                    .map(v -> v.getServerInfo().getName()).filter(server::equalsIgnoreCase).isEmpty()) {
                return;
            }
            long jetzt = System.currentTimeMillis();
            var mute = muteService.findeAktivenMuteFuer(uuid, jetzt, server);
            if (mute.isPresent()) {
                var record = mute.get();
                if (erstbeitritt || record.scope().typ() == ServerScope.Typ.SERVER) {
                    sendeMuteHinweis(spieler, MessageKeys.ZIEL_GEMUTET, record.scope(), record.ausfuehrer(),
                            record.grund(), record.ablaufAm(), record.verbleibendeMillis(jetzt), "");
                }
                return;
            }
            if (ipMuteService != null) {
                ipMuteService.findeAktivenMuteFuer(ipVon(spieler), jetzt, server).ifPresent(record -> {
                    if (erstbeitritt || record.scope().typ() == ServerScope.Typ.SERVER) {
                        sendeMuteHinweis(spieler, MessageKeys.ZIEL_GEMUTET_IP, record.scope(), record.ausfuehrer(),
                                record.grund(), record.ablaufAm(), record.verbleibendeMillis(jetzt), record.ip());
                    }
                });
            }
        } catch (RuntimeException e) {
            logger.debug("Mute-Hinweis beim Serverbeitritt fehlgeschlagen.", e);
        }
    }

    private void sendeMuteHinweis(Player spieler, String schluessel, ServerScope scope, String ausfuehrer,
                                  String grund, long ablauf, long verbleibend, String ip) {
        String restzeit = ZeitFormat.formatRestzeit(verbleibend);
        messageService.senden(new VelocitySender(spieler), schluessel, Map.of(
                "spieler", spieler.getUsername(), "ausfuehrer", ausfuehrer, "grund", grund,
                "ip", ip, "scope", scope.anzeige(), "dauer", restzeit,
                "verbleibend", restzeit, "ablauf", ZeitFormat.formatZeitpunkt(ablauf)));
    }

    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        if (!event.getIdentifier().getId().equals(Protokoll.KANAL)) {
            return;
        }
        event.setResult(PluginMessageEvent.ForwardResult.handled());
        if (!(event.getSource() instanceof ServerConnection verbindung)) {
            return;
        }
        RegisteredServer server;
        try {
            server = verbindung.getServer();
        } catch (RuntimeException e) {
            logger.warn("Quellserver einer Tunnel-Nachricht konnte nicht ermittelt werden.", e);
            return;
        }
        byte[] innen = kanal.empfangePlugin(server, event.getData());
        if (innen != null) { verarbeiteTunnelNachricht(server, innen); }
    }

    void verarbeiteTunnelNachricht(RegisteredServer server, byte[] innen) {
        tunnel.verarbeite(server, innen);
    }

    private static String ipVon(Player spieler) {
        try {
            if (spieler.getRemoteAddress() != null
                    && spieler.getRemoteAddress().getAddress() != null) {
                String roh = spieler.getRemoteAddress().getAddress().getHostAddress();
                if (roh == null || roh.isBlank()) {
                    return "unbekannt";
                }
                try {
                    return IpBanRecord.kanonisieren(roh);
                } catch (IllegalArgumentException e) {
                    LOG.debug("Spieler-IP hat ein ungültiges Format.");
                    return "unbekannt";
                }
            }
        } catch (RuntimeException e) {
            LOG.debug("IP-Lookup fehlgeschlagen.", e);
        }
        return "unbekannt";
    }
}
