package de.lightrixx.punish.bridge;

import de.lightrixx.punish.bridge.chatfilter.ChatfilterDateisatz;
import de.lightrixx.punish.bridge.chatfilter.ChatfilterKonfiguration;
import de.lightrixx.punish.bridge.chatfilter.ChatfilterReload;
import de.lightrixx.punish.bridge.chatfilter.ChatfilterService;
import de.lightrixx.punish.bridge.chatfilter.ModellEmpfaenger;
import de.lightrixx.punish.bridge.chatfilter.OnnxToxicityService;
import de.lightrixx.punish.bridge.gui.GuiManager;
import de.lightrixx.punish.bridge.papi.PlatzhalterCache;
import de.lightrixx.punish.bridge.papi.PunishExpansion;
import de.lightrixx.punish.chatfilter.BertWordPieceTokenizer;
import de.lightrixx.punish.chatfilter.FilterKanal;
import de.lightrixx.punish.chatfilter.ToxizitaetsModell;
import de.lightrixx.punish.chatfilter.WortlistenFilter;
import de.lightrixx.punish.core.BukkitAuftragsPlaner;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.storage.BukkitOfflineVerzeichnis;
import de.lightrixx.punish.storage.BukkitYamlSpeicher;
import de.lightrixx.punish.storage.DateiSicherung;
import de.lightrixx.punish.storage.IoExecutor;
import de.lightrixx.punish.storage.PlayerCache;
import de.lightrixx.punish.storage.YamlUtil;
import de.lightrixx.punish.update.GithubUpdateService;
import de.lightrixx.punish.update.UpdateZeitplan;
import de.lightrixx.punish.util.MiniMessageUtil;
import de.lightrixx.punish.util.StartBanner;
import de.lightrixx.punish.util.ZeitFormat;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

public final class PunishBridge extends JavaPlugin {

    private static final Logger LOG = LoggerFactory.getLogger(PunishBridge.class);

    private IoExecutor ioExecutor;
    private BukkitAuftragsPlaner planer;
    private volatile GuiManager guiManager;
    private KanalClient kanal;
    private BridgeEnforcementListener enforcementListener;
    private BridgeKonfiguration bridgeKonfiguration;
    private volatile ChatfilterKonfiguration chatfilterKonfiguration;
    private volatile ChatfilterService chatfilterService;
    private volatile Optional<String> chatfilterDateiStand = Optional.of("");
    private final ChatfilterReload chatfilterReload = new ChatfilterReload(
            auftrag -> planer.spaeterAsync(auftrag, 0L), this::ladeChatfilterNeu);
    private volatile boolean gestoppt;
    private final Object chatfilterSchalterSperre = new Object();
    private volatile Boolean ausstehenderFilterSchalter;
    private volatile Boolean ausstehenderKiSchalter;
    private volatile ModellEmpfaenger modellEmpfaengerAktuell;
    private volatile TextEmpfaenger textEmpfaengerAktuell;
    private volatile JarEmpfaenger jarEmpfaengerAktuell;
    private volatile boolean kiAusfallBereitsGemeldet;
    private final UpdateZeitplan updateZeitplan = new UpdateZeitplan();
    private BridgeUpdater bridgeUpdater;
    private Object papiExpansion;

    @Override
    public void onEnable() {
        try {
            starteBridge();
        } catch (RuntimeException | LinkageError t) {
            LOG.error("Start der Bridge abgebrochen.", t);
            try {
                getServer().getPluginManager().disablePlugin(this);
            } catch (RuntimeException e) {
                LOG.warn("Bridge konnte nach einem Startfehler nicht deaktiviert werden.", e);
            }
        }
    }

    private void starteBridge() {
        for (String zeile : StartBanner.zeilen(liesPluginVersion(), liesPlattform())) {
            LOG.info(zeile);
        }
        warneBeiArchOhneOnnxNatives();
        if (istFolia()) {
            LOG.error("PunishSystemBridge unterstützt Folia nicht. Bitte Paper oder Purpur verwenden.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        File datenOrdner = bereiteDatenVor();
        BridgeKonfiguration config = ladeKonfiguration();
        planer = new BukkitAuftragsPlaner(this, getServer().getScheduler());
        PlayerCache spieler = ladeSpielerCache(datenOrdner, config);
        pruefeNetzwerk();
        richteDiensteEin(config, spieler);
    }

    private static boolean istFolia() {
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer", false, PunishBridge.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException e) {
            LOG.debug("Kein Folia – Paper/Purpur.");
            return false;
        }
    }

    private File bereiteDatenVor() {
        File datenOrdner = getDataFolder();
        BridgeDateien.migriereLegacyOrdner(datenOrdner);
        if (!datenOrdner.exists() && !datenOrdner.mkdirs()) {
            LOG.warn("Der Datenordner konnte nicht angelegt werden.");
        }
        try {
            ChatfilterDateisatz.wiederherstellen(datenOrdner.toPath());
        } catch (IOException e) {
            throw new IllegalStateException("Letzter Chatfilter-Dateisatz konnte nicht wiederhergestellt werden.", e);
        }
        try {
            int snapshots = DateiSicherung.snapshotOrdnerFuerBoot(datenOrdner);
            if (snapshots > 0) {
                LOG.info("Boot-Backup: {} Datendatei(en) gesichert.", snapshots);
            }
        } catch (RuntimeException e) {
            LOG.warn("Boot-Backup fehlgeschlagen (Start läuft weiter).", e);
        }
        return datenOrdner;
    }

    private BridgeKonfiguration ladeKonfiguration() {
        BridgeKonfiguration config = new BridgeKonfiguration(this);
        config.laden();
        this.bridgeKonfiguration = config;
        if (ServerScope.UNBEKANNT_WERT.equals(config.serverName())) {
            LOG.warn("netzwerk.server-name ist leer (Zero-Config): Bridge startet im Lern-Modus und "
                    + "übernimmt den Namen automatisch vom Proxy (HELLO_ACK). Bis dahin fail-closed.");
        }
        try {
            ZeitFormat.setAnzeigeZone(config.anzeigeZone());
        } catch (RuntimeException e) {
            LOG.warn("Anzeige-Zone konnte nicht übernommen werden.", e);
        }
        return config;
    }

    private PlayerCache ladeSpielerCache(File datenOrdner, BridgeKonfiguration config) {
        ioExecutor = new IoExecutor();
        LOG.info("Speicher-Backend: Bridge-lokal (Spieler-Cache, YAML). Strafen kommen per Proxy-Sync.");
        var speicher = new BukkitYamlSpeicher(new YamlUtil());
        var spieler = new PlayerCache(datenOrdner, speicher, ioExecutor, new BukkitOfflineVerzeichnis());
        spieler.laden();
        spieler.setAllowNeverSeen(config.offlineAllowNeverSeen());
        return spieler;
    }

    private void pruefeNetzwerk() {
        try {
            if (!getServer().getOnlineMode()) {
                LOG.warn("Backend läuft im Offline-Mode: Velocity-Forwarding und Firewall-Zugriff nur vom Proxy "
                        + "korrekt einrichten. Ungeschützte Direktjoins erlauben gefälschte UUIDs und umgehen UUID-Banns.");
            }
        } catch (RuntimeException e) {
            LOG.debug("Online-Mode-Check übersprungen.", e);
        }
        LOG.warn("Backend-Ports per Firewall nur für den Proxy freigeben (Proxy-Only). "
                + "Direktjoin ohne Proxy umgeht Proxy-Enforcement; die Bridge hält nur einen "
                + "Fallback-Deny-Cache (Mute/Ban/Timeout) ohne eigene Straflogik.");
        try {
            String bindIp = getServer().getIp();
            if (bindIp != null && !bindIp.isBlank()
                    && !bindIp.trim().equalsIgnoreCase("127.0.0.1")
                    && !bindIp.trim().equalsIgnoreCase("localhost")) {
                LOG.error("Backend bindet auf '{}' (nicht Loopback): Direktjoins umgehen das Proxy-Enforcement. "
                        + "Bitte server-ip=127.0.0.1 setzen + Firewall-Regeln prüfen (siehe Doku).", bindIp);
            }
        } catch (RuntimeException e) {
            LOG.debug("Bind-IP-Check übersprungen.", e);
        }
    }

    private void richteDiensteEin(BridgeKonfiguration config, PlayerCache playerCache) {
        MuteCache muteCache = new MuteCache();
        IpMuteCache ipMuteCache = new IpMuteCache();
        BanCache banCache = new BanCache();
        TimeoutCache timeoutCache = new TimeoutCache();
        FreezeCache freezeCache = new FreezeCache();
        KanalClient kanalClient = new KanalClient(this, muteCache, ipMuteCache, banCache, timeoutCache, freezeCache);
        this.kanal = kanalClient;
        kanalClient.registrieren();
        kanalClient.mitPluginVersion(liesPluginVersion());
        kanalClient.mitHelloAckHandler(config::lerneServerName);
        kanalClient.mitReloadHandler(this::planeChatfilterReload);
        kanalClient.mitSteuerungsHandler(this::wendeChatfilterSteuerungAn);
        kanalClient.mitWortHandler(this::fuegeChatfilterWortHinzu);
        kanalClient.setUpdateStand(liesPluginVersion());
        kanalClient.setTunnelSecret(config.tunnelSecret());
        richteUpdateEmpfaengerEin();

        this.enforcementListener = new BridgeEnforcementListener(muteCache, ipMuteCache, banCache,
                timeoutCache, freezeCache, config, kanalClient,
                MiniMessageUtil.miniMessage(), playerCache);
        enforcementListener.setVentureChatAktiv(getServer().getPluginManager().isPluginEnabled("VentureChat"));
        getServer().getPluginManager().registerEvents(enforcementListener, this);
        this.chatfilterService = starteChatfilterFallsAktiv(config, kanalClient);
        richteModellSyncEin();

        var befehle = new BridgeBefehle(this, kanalClient, config, banCache, muteCache, timeoutCache,
                ipMuteCache, freezeCache, playerCache);
        guiManager = befehle.registrieren(new BridgeDiagnosticsBefehl(config, kanalClient, muteCache,
                this::liesPluginVersion, kanalClient::proxyPluginVersion, this::chatfilterInfoMoment));
        registrierePlatzhalter(kanalClient);
        new BridgeAnmeldung(this, kanalClient, config, planer, muteCache, () -> jarEmpfaengerAktuell).starten();
        LOG.info("PunishSystemBridge by lightrixx aktiviert (Server '{}', Proxy-Kanal bereit).", config.serverName());
    }

    private void registrierePlatzhalter(KanalClient kanalClient) {
        try {
            if (getServer().getPluginManager().getPlugin("PlaceholderAPI") != null) {
                var papiCache = new PlatzhalterCache(this, kanalClient);
                var expansion = new PunishExpansion(this, papiCache);
                if (expansion.register()) {
                    LOG.info("PlaceholderAPI-Expansion 'punish' registriert.");
                    papiExpansion = expansion;
                    getServer().getPluginManager().registerEvents(new Listener() {
                        @EventHandler
                        public void beiQuit(PlayerQuitEvent event) {
                            try {
                                papiCache.vergessen(event.getPlayer().getUniqueId());
                            } catch (RuntimeException e) {
                                LOG.debug("Platzhalter-Cache konnte bei Quit nicht geräumt werden.", e);
                            }
                        }
                    }, this);
                } else {
                    LOG.warn("PlaceholderAPI-Expansion 'punish' konnte nicht registriert werden.");
                }
            } else {
                LOG.info("PlaceholderAPI nicht gefunden – PAPI-Platzhalter bleiben deaktiviert.");
            }
        } catch (LinkageError | RuntimeException e) {
            LOG.debug("PlaceholderAPI-Hook übersprungen.", e);
        }
    }

    @Override
    public void onDisable() {
        gestoppt = true;
        chatfilterReload.schliessen();
        synchronized (updateZeitplan) {
            updateZeitplan.schliessen();
            if (bridgeUpdater != null) bridgeUpdater.schliessen();
        }
        ChatfilterService zuSchliessen;
        synchronized (chatfilterSchalterSperre) {
            zuSchliessen = chatfilterService;
            chatfilterService = null;
        }
        schliesseChatfilter(zuSchliessen);
        if (papiExpansion != null) {
            try {
                papiExpansion.getClass().getMethod("unregister").invoke(papiExpansion);
            } catch (ReflectiveOperationException | RuntimeException e) {
                LOG.debug("PAPI-Expansion konnte nicht entladen werden.", e);
            }
            papiExpansion = null;
        }
        if (textEmpfaengerAktuell != null) {
            try {
                textEmpfaengerAktuell.abbrechen();
            } catch (RuntimeException e) {
                LOG.debug("Text-Empfänger konnte beim Deaktivieren nicht abgebrochen werden.", e);
            }
            textEmpfaengerAktuell = null;
        }
        if (modellEmpfaengerAktuell != null) {
            try {
                modellEmpfaengerAktuell.abbrechen();
            } catch (RuntimeException e) {
                LOG.debug("Modell-Empfänger konnte beim Deaktivieren nicht abgebrochen werden.", e);
            }
            modellEmpfaengerAktuell = null;
        }
        if (jarEmpfaengerAktuell != null) {
            try {
                jarEmpfaengerAktuell.abbrechen();
            } catch (RuntimeException e) {
                LOG.debug("Update-Empfänger konnte beim Deaktivieren nicht abgebrochen werden.", e);
            }
            jarEmpfaengerAktuell = null;
        }
        if (kanal != null) {
            kanal.abmelden();
        }
        if (planer != null) {
            planer.alleAbbrechen();
        }
        try {
            getServer().getScheduler().cancelTasks(this);
        } catch (RuntimeException e) {
            LOG.warn("Bukkit-Tasks konnten nicht abgebrochen werden.", e);
        }
        if (ioExecutor != null) {
            boolean ok = ioExecutor.herunterfahren(15L, TimeUnit.SECONDS);
            if (!ok) {
                LOG.warn("I/O-Queue wurde nicht leer – Datenverlust im lokalen Namens-Cache möglich.");
            }
        }
        LOG.info("PunishSystemBridge deaktiviert.");
    }

    private ChatfilterService starteChatfilterFallsAktiv(
            BridgeKonfiguration config, KanalClient kanalClient) {
        var cfConfig = new ChatfilterKonfiguration(this);
        try {
            cfConfig.laden();
        } catch (RuntimeException e) {
            LOG.warn("Chatfilter-Konfiguration fehlgeschlagen, Filter bleibt aus.", e);
            return null;
        }
        if (cfConfig.hatLadeFehler()) {
            LOG.warn("Chatfilter-Konfiguration unlesbar, Filter bleibt aus; Nachrichten werden durch diesen Filter nicht geprüft.");
            return null;
        }
        stelleLaufzeitSchalterWiederHer(cfConfig);
        this.chatfilterKonfiguration = cfConfig;
        kiAusfallBereitsGemeldet = false;
        var dienst = baueChatfilterService(config, cfConfig, kanalClient);
        if (dienst == null && !cfConfig.aktiv()) {
            LOG.info("Chatfilter deaktiviert (chatfilter.aktiv=false).");
        }
        if (dienst != null) {
            // Persistierte /chatfilter-Schalter gelten auch nach einem Neustart.
            // Der Dienst kennt sie erst, wenn sie nach dem Bau angewendet werden.
            wendeAusstehendeSchalterAn(dienst);
            enforcementListener.setChatfilter(dienst);
        }
        chatfilterDateiStand = BridgeDateien.chatfilterStand(getDataFolder(), cfConfig);
        return dienst;
    }

    static boolean archOhneOnnxNatives(String arch) {
        if (arch == null || arch.isBlank()) {
            return false;
        }
        String normiert = arch.trim().toLowerCase(Locale.ROOT);
        if (normiert.contains("riscv") || normiert.contains("mips") || normiert.contains("sparc")
                || normiert.contains("ppc") || normiert.contains("powerpc") || normiert.contains("s390")) {
            return true;
        }
        if (normiert.contains("arm") || normiert.contains("aarch")) {
            return true;
        }
        return false;
    }

    private void warneBeiArchOhneOnnxNatives() {
        try {
            String arch = System.getProperty("os.arch", "");
            if (archOhneOnnxNatives(arch)) {
                LOG.warn("Architektur '{}' ohne ONNX-Natives: KI-Modell kann nicht laden, nur Wortliste aktiv.", arch);
            }
        } catch (RuntimeException e) {
            LOG.debug("Arch-Check übersprungen.", e);
        }
    }

    private void sendeKiAusfallEinmalig(String detail) {
        if (kiAusfallBereitsGemeldet) {
            return;
        }
        kiAusfallBereitsGemeldet = true;
        String text = detail == null || detail.isBlank()
                ? "Chatfilter-KI ausgefallen, nur Wortliste aktiv. Modelldatei und Logs prüfen."
                : detail;
        LOG.warn("KI-Ausfall: {} (nur Wortliste aktiv).", text);
        try {
            var mini = MiniMessageUtil.miniMessage();
            Component nachricht;
            try {
                nachricht = mini.deserialize("<red>[PunishSystem] " + mini.escapeTags(text));
            } catch (RuntimeException e) {
                LOG.debug("KI-Ausfallmeldung konnte nicht formatiert werden.", e);
                nachricht = Component.text("[PunishSystem] " + text);
            }
            for (Player online : getServer().getOnlinePlayers()) {
                try {
                    if (online != null && online.hasPermission("punish.chatfilter")) {
                        online.sendMessage(nachricht);
                    }
                } catch (RuntimeException e) {
                    LOG.trace("KI-Ausfall-Team-Hinweis konnte nicht gesendet werden.", e);
                }
            }
        } catch (RuntimeException e) {
            LOG.debug("KI-Ausfall-Team-Broadcast fehlgeschlagen.", e);
        }
    }

    private void planeChatfilterReload() {
        if (planer != null && !gestoppt) {
            chatfilterReload.anfordern();
        }
    }

    static boolean rebuildNoetig(String alterStand, String neuerStand, boolean dienstVorhanden) {
        if (!dienstVorhanden) {
            return true;
        }
        if (alterStand == null || neuerStand == null) {
            return true;
        }
        return !alterStand.equals(neuerStand);
    }

    private void ladeChatfilterNeu() {
        BridgeKonfiguration config = bridgeKonfiguration;
        KanalClient kanalClient = kanal;
        if (gestoppt || config == null || kanalClient == null || enforcementListener == null) {
            return;
        }
        ChatfilterKonfiguration cfConfig = new ChatfilterKonfiguration(this);
        synchronized (ChatfilterDateisatz.SPERRE) {
            try {
                ChatfilterDateisatz.wiederherstellen(getDataFolder().toPath());
            } catch (IOException e) {
                throw new IllegalStateException("Chatfilter-Dateisatz konnte nicht wiederhergestellt werden.", e);
            }
            cfConfig.laden();
            if (cfConfig.hatLadeFehler()) {
                LOG.warn("Chatfilter-Konfiguration nicht lesbar. Letzter gültiger Stand bleibt erhalten.");
                return;
            }
            config.laden();
            uebernehmeChatfilter(config, cfConfig, kanalClient);
        }
        if (gestoppt) { return; }
        // Empfänger quittieren unter eigenen Sperren. Keine Dateisperre beim Wechsel der Handler halten.
        planeBackendUpdate();
        richteModellSyncEin();
        var gui = guiManager;
        if (gui != null) { getServer().getScheduler().runTask(this, gui::konfigurationGeaendert); }
        enforcementListener.invalidiereBlockliste();
        kanalClient.setTunnelSecret(config.tunnelSecret());
        kanalClient.konfiguriereDirekt(config.direktAktiv(), config.direktHost(), config.direktPort(), config.serverName());
    }

    private void uebernehmeChatfilter(BridgeKonfiguration config, ChatfilterKonfiguration cfConfig,
                                      KanalClient kanalClient) {
        var dateiStand = BridgeDateien.chatfilterStand(getDataFolder(), cfConfig);
        if (chatfilterDateiStand.isPresent() && dateiStand.isPresent()
                && !rebuildNoetig(chatfilterDateiStand.get(), dateiStand.get(), chatfilterService != null)) {
            return;
        }
        kiAusfallBereitsGemeldet = false;
        ChatfilterService neu = baueChatfilterService(config, cfConfig, kanalClient);
        ChatfilterService alt;
        synchronized (chatfilterSchalterSperre) {
            if (gestoppt) {
                schliesseChatfilter(neu);
                return;
            }
            alt = chatfilterService;
            if (neu != null) {
                if (alt != null) {
                    neu.uebernimmSchalterVon(alt);
                }
                wendeAusstehendeSchalterAn(neu);
                LOG.info("Chatfilter neu geladen (Schwelle {}, Timeout {}ms).",
                        cfConfig.schwelle(), cfConfig.kiTimeoutMillis());
            } else if (sollChatfilterGebautWerden(cfConfig)) {
                LOG.warn("Chatfilter konnte nicht aufgebaut werden. Letzter gültiger Stand bleibt erhalten.");
                return;
            } else {
                LOG.info("Chatfilter per Reload deaktiviert.");
            }
            enforcementListener.setChatfilter(neu);
            chatfilterService = neu;
            chatfilterKonfiguration = cfConfig;
            chatfilterDateiStand = dateiStand;
        }
        schliesseChatfilter(alt);
    }

    private static void schliesseChatfilter(ChatfilterService dienst) {
        if (dienst != null) {
            try {
                dienst.close();
            } catch (RuntimeException e) {
                LOG.warn("Chatfilter konnte nicht beendet werden.", e);
            }
        }
    }

    private void richteModellSyncEin() {
        var cfConfig = chatfilterKonfiguration;
        if (cfConfig != null) {
            richteModellEmpfaengerEin(cfConfig);
            aktualisiereModellStand();
        }
        richteTextEmpfaengerEin();
        aktualisiereTextStand();
    }

    private void planeBackendUpdate() {
        synchronized (updateZeitplan) {
            var config = bridgeKonfiguration;
            var empfaenger = jarEmpfaengerAktuell;
            if (gestoppt || config == null || empfaenger == null || kanal == null) return;
            String quelle = config.backendUpdateAktiv() ? config.backendUpdateRepository() : "";
            long minuten = config.backendUpdateIntervallMinuten();
            if (updateZeitplan.passt(quelle, minuten)) return;
            if (bridgeUpdater != null) bridgeUpdater.schliessen();
            var neu = quelle.isBlank() ? null : new BridgeUpdater(liesPluginVersion(), kanal.variante(), empfaenger,
                    GithubUpdateService.standardAbruf());
            bridgeUpdater = neu;
            updateZeitplan.plane(planer, quelle, minuten, true, () -> {
                if (neu == null) return;
                neu.pruefeMitLog(quelle);
                var aktuell = kanal;
                if (aktuell != null && !gestoppt) aktuell.sendeUpdateStand();
            });
        }
    }

    private void richteUpdateEmpfaengerEin() {
        KanalClient kanalClient = kanal;
        if (kanalClient == null) {
            return;
        }
        try {
            var ordner = getServer().getUpdateFolderFile();
            if (getServer().getUpdateFolder().isBlank()) {
                throw new IllegalStateException("Der Update-Ordner des Servers ist deaktiviert.");
            }
            var empfaenger = new JarEmpfaenger(ordner, getFile().getName(), kanalClient.variante(),
                    getFile().toPath(), getDataFolder().toPath().toAbsolutePath().getParent(), new JarEmpfaenger.Rueckmeldung() {
                @Override
                public void quittung(String variante, String version, boolean erfolg) {
                    try {
                        KanalClient aktuell = kanal;
                        if (aktuell != null) {
                            aktuell.sendeUpdateQuittung(variante, version, erfolg);
                        }
                    } catch (RuntimeException e) {
                        LOG.debug("Update-Quittung fehlgeschlagen.", e);
                    }
                }

                @Override
                public void standMelden() {
                    try {
                        KanalClient aktuell = kanal;
                        if (aktuell != null) {
                            aktuell.sendeUpdateStand();
                        }
                    } catch (RuntimeException e) {
                        LOG.debug("Update-Stand-Meldung fehlgeschlagen.", e);
                    }
                }
            });
            jarEmpfaengerAktuell = empfaenger;
            empfaenger.pruefeVormerkung();
            kanalClient.mitUpdateHandler(empfaenger);
            planeBackendUpdate();
        } catch (RuntimeException e) {
            LOG.warn("Update-Empfänger konnte nicht eingerichtet werden.", e);
        }
    }

    private void richteTextEmpfaengerEin() {
        KanalClient kanalClient = kanal;
        var cfConfig = chatfilterKonfiguration;
        if (kanalClient == null) { return; }
        var alt = textEmpfaengerAktuell;
        if (alt != null) {
            alt.setKonfiguration(cfConfig);
            return;
        }
        var empfaenger = new TextEmpfaenger(this, cfConfig,
                new TextEmpfaenger.Rueckmeldung() {
                    @Override
                    public void quittung(String paketHash, boolean erfolg) {
                        try {
                            KanalClient aktuell = kanal;
                            if (aktuell != null) {
                                aktuell.sendeTextQuittung(paketHash, erfolg);
                            }
                        } catch (RuntimeException e) {
                            LOG.debug("Text-Quittung fehlgeschlagen.", e);
                        }
                        try {
                            aktualisiereTextStand();
                        } catch (RuntimeException e) {
                            LOG.debug("Text-Stand konnte nicht aktualisiert werden.", e);
                        }
                    }

                    @Override
                    public void neuLaden() {
                        planeChatfilterReload();
                    }
                });
        textEmpfaengerAktuell = empfaenger;
        kanalClient.mitTextHandler(empfaenger);
    }

    private void aktualisiereTextStand() {
        KanalClient kanalClient = kanal;
        var empfaenger = textEmpfaengerAktuell;
        if (kanalClient != null && empfaenger != null) {
            kanalClient.setTextStand(empfaenger.paketHash());
        }
    }

    private void richteModellEmpfaengerEin(
            ChatfilterKonfiguration cfConfig) {
        KanalClient kanalClient = kanal;
        if (kanalClient == null || cfConfig == null) {
            return;
        }
        var alt = modellEmpfaengerAktuell;
        if (alt != null) {
            alt.setKonfiguration(cfConfig);
            return;
        }
        var empfaenger = new ModellEmpfaenger(cfConfig,
                new ModellEmpfaenger.Rueckmeldung() {
                    @Override
                    public void quittung(String dateiname, boolean erfolg) {
                        try {
                            KanalClient aktuell = kanal;
                            if (aktuell != null) {
                                aktuell.sendeModellQuittung(dateiname, erfolg);
                            }
                        } catch (RuntimeException e) {
                            LOG.debug("Modell-Quittung fehlgeschlagen.", e);
                        }
                        // SHA-256 über das vollständige Modell gehört nicht in den
                        // Plugin-Message-Handler (Main-Thread).
                        Runnable standAufnahme = () -> {
                            try {
                                aktualisiereModellStand();
                            } catch (RuntimeException e) {
                                LOG.debug("Modell-Stand konnte nicht aktualisiert werden.", e);
                            }
                        };
                        BukkitAuftragsPlaner planerLokal = planer;
                        if (planerLokal != null) {
                            planerLokal.spaeterAsync(standAufnahme, 1L);
                        } else {
                            standAufnahme.run();
                        }
                    }

                    @Override
                    public void neuLaden() {
                        planeChatfilterReload();
                    }
                }, auftrag -> Thread.ofPlatform().daemon(true).name("punish-modell-pruefung").start(auftrag));
        modellEmpfaengerAktuell = empfaenger;
        kanalClient.mitModellHandler(empfaenger);
    }

    private void aktualisiereModellStand() {
        KanalClient kanalClient = kanal;
        var cfConfig = chatfilterKonfiguration;
        if (kanalClient == null || cfConfig == null) {
            return;
        }
        synchronized (ChatfilterDateisatz.SPERRE) {
            kanalClient.setModellStand(BridgeDateien.hashDateiStill(cfConfig, cfConfig.modellDateiname()),
                    BridgeDateien.hashDateiStill(cfConfig, cfConfig.vocabDateiname()));
        }
    }

    private ChatfilterService baueChatfilterService(
            BridgeKonfiguration config,
            ChatfilterKonfiguration cfConfig,
            KanalClient kanalClient) {
        if (!sollChatfilterGebautWerden(cfConfig)) {
            return null;
        }
        WortlistenFilter wortliste = null;
        try {
            var zeilen = cfConfig.leseZeilen(cfConfig.dateiAufloesen(cfConfig.wortlisteDateiname()));
            wortliste = new WortlistenFilter(zeilen);
            LOG.info("Chatfilter-Wortliste geladen ({} Einträge).", wortliste.eintraege().size());
        } catch (IOException | RuntimeException e) {
            if (chatfilterService != null) {
                LOG.warn("Wortliste nicht lesbar. Der bisherige Filter bleibt geladen.", e);
                return null;
            }
            LOG.warn("Wortliste konnte nicht geladen werden, Stufe 1 bleibt aus.", e);
        }
        ToxizitaetsModell modell = null;
        boolean brauchtKi = Arrays.stream(
                        FilterKanal.values())
                .anyMatch(kanal -> cfConfig.modusFuer(kanal)
                        == ChatfilterKonfiguration.Modus.KI);
        if (brauchtKi) {
            try {
                var vocabZeilen = cfConfig.leseZeilen(cfConfig.dateiAufloesen(cfConfig.vocabDateiname()));
                var tokenizer = BertWordPieceTokenizer
                        .ausZeilen(vocabZeilen, 128);
                modell = OnnxToxicityService.laden(
                        cfConfig.dateiAufloesen(cfConfig.modellDateiname()), tokenizer,
                        cfConfig.maxZeichen());
            } catch (IOException | RuntimeException | LinkageError e) {
                ChatfilterService alt = chatfilterService;
                if (alt != null && alt.hatModell()) {
                    LOG.warn("Neues KI-Modell unbrauchbar. Der bisherige Filter bleibt geladen.", e);
                    return null;
                }
                LOG.warn("KI-Modell konnte nicht geladen werden, nur Wortliste verfügbar.", e);
            }
        }
        if (brauchtKi && modell == null) {
            sendeKiAusfallEinmalig("Chatfilter-KI fehlt/defekt, nur Wortliste aktiv. Modelldatei und Logs prüfen.");
        }
        if (wortliste == null && modell == null) {
            LOG.warn("Chatfilter aktiv, aber weder Wortliste noch KI verfügbar – Filter bleibt aus.");
            return null;
        }
        String serverName = config.serverName();
        var dienst = new ChatfilterService(
                cfConfig, wortliste, modell,
                (uuid, name, text, treffer) -> {
                    try {
                        boolean klartext = cfConfig.klartextUbertragen();
                        String gekuerzt = "";
                        if (klartext) {
                            gekuerzt = text == null ? "" : text;
                            if (gekuerzt.length() > 400) {
                                gekuerzt = gekuerzt.substring(0, 400);
                            }
                        }
                        kanalClient.sendeChatfilterTreffer(new Protokoll.ChatfilterTreffer(
                                uuid, name, treffer.kanal().name(), treffer.quelle().name(),
                                treffer.bewertung(), treffer.textHash(), gekuerzt,
                                System.currentTimeMillis(), cfConfig.beobachten()));
                    } catch (RuntimeException e) {
                        LOG.debug("Chatfilter-Treffer konnte nicht gemeldet werden.", e);
                    }
                });
        LOG.info("Chatfilter aktiviert (Server '{}', Schwelle {}, Timeout {}ms).",
                serverName, cfConfig.schwelle(), cfConfig.kiTimeoutMillis());
        return dienst;
    }

    private boolean sollChatfilterGebautWerden(
            ChatfilterKonfiguration cfConfig) {
        boolean dateiAktiv = cfConfig.aktiv();
        Boolean ausstehend;
        synchronized (chatfilterSchalterSperre) {
            ausstehend = ausstehenderFilterSchalter;
        }
        if (ausstehend == null) {
            ausstehend = cfConfig.leseLaufzeitFilter();
        }
        var alt = chatfilterService;
        Boolean altOverride = alt == null ? null : alt.filterAktivOverride();
        return sollChatfilterGebautWerden(dateiAktiv, ausstehend, altOverride);
    }

    static boolean sollChatfilterGebautWerden(boolean dateiAktiv, Boolean ausstehendFilter,
                                                     Boolean altOverride) {
        if (Boolean.TRUE.equals(ausstehendFilter)) {
            return true;
        }
        if (Boolean.FALSE.equals(ausstehendFilter)) {
            return dateiAktiv;
        }
        if (Boolean.TRUE.equals(altOverride)) {
            return true;
        }
        return dateiAktiv;
    }

    private void wendeChatfilterSteuerungAn(
            Protokoll.ChatfilterSteuerung steuerung) {
        if (steuerung == null) {
            return;
        }
        var dienst = chatfilterService;
        if (dienst == null) {
            synchronized (chatfilterSchalterSperre) {
                if (steuerung.filterAn() != null) {
                    ausstehenderFilterSchalter = steuerung.filterAn();
                }
                if (steuerung.kiAn() != null) {
                    ausstehenderKiSchalter = steuerung.kiAn();
                }
            }
            persistiereLaufzeitSchalter(steuerung.filterAn(), steuerung.kiAn());
            LOG.info("Chatfilter-Steuerung empfangen (Filter={}, KI={}), baue Filter auf.",
                    steuerung.filterAn(), steuerung.kiAn());
            planeChatfilterReload();
            return;
        }
        if (steuerung.filterAn() != null) {
            dienst.setFilterAktiv(steuerung.filterAn());
        }
        if (steuerung.kiAn() != null) {
            dienst.setKiAktiv(steuerung.kiAn());
        }
        persistiereLaufzeitSchalter(dienst.filterAktivOverride(), dienst.kiAktivOverride());
        LOG.info("Chatfilter-Steuerung angewendet (Filter={}, KI={}).",
                steuerung.filterAn(), steuerung.kiAn());
    }

    private void stelleLaufzeitSchalterWiederHer(
            ChatfilterKonfiguration cfConfig) {
        if (cfConfig == null) {
            return;
        }
        try {
            synchronized (chatfilterSchalterSperre) {
                if (ausstehenderFilterSchalter == null) {
                    ausstehenderFilterSchalter = cfConfig.leseLaufzeitFilter();
                }
                if (ausstehenderKiSchalter == null) {
                    ausstehenderKiSchalter = cfConfig.leseLaufzeitKi();
                }
            }
        } catch (RuntimeException e) {
            LOG.debug("Laufzeit-Schalter konnten nicht wiederhergestellt werden.", e);
        }
    }

    private void persistiereLaufzeitSchalter(Boolean filter, Boolean ki) {
        try {
            var cfConfig = chatfilterKonfiguration;
            Boolean zielFilter = filter;
            Boolean zielKi = ki;
            if (cfConfig != null) {
                if (zielFilter == null) {
                    zielFilter = cfConfig.leseLaufzeitFilter();
                }
                if (zielKi == null) {
                    zielKi = cfConfig.leseLaufzeitKi();
                }
                synchronized (chatfilterSchalterSperre) {
                    if (ausstehenderFilterSchalter != null && zielFilter == null) {
                        zielFilter = ausstehenderFilterSchalter;
                    }
                    if (ausstehenderKiSchalter != null && zielKi == null) {
                        zielKi = ausstehenderKiSchalter;
                    }
                }
                if (!cfConfig.speichereLaufzeitSchalter(zielFilter, zielKi)) {
                    LOG.warn("Laufzeit-Schalter gelten nur bis zum nächsten Neustart "
                            + "(chatfilter.yml nicht schreibbar).");
                }
            }
        } catch (RuntimeException e) {
            LOG.debug("Laufzeit-Schalter-Persistenz übersprungen.", e);
        }
    }

    private void wendeAusstehendeSchalterAn(
            ChatfilterService dienst) {
        synchronized (chatfilterSchalterSperre) {
            wendeSchalterAn(dienst, ausstehenderFilterSchalter, ausstehenderKiSchalter);
            ausstehenderFilterSchalter = null;
            ausstehenderKiSchalter = null;
        }
    }

    static boolean wendeSchalterAn(
            ChatfilterService dienst,
            Boolean filter, Boolean ki) {
        if (dienst == null) {
            return false;
        }
        if (filter != null) {
            dienst.setFilterAktiv(filter);
        }
        if (ki != null) {
            dienst.setKiAktiv(ki);
        }
        return true;
    }

    private void fuegeChatfilterWortHinzu(String wort) {
        var gueltig = WortlistenFilter.gueltigerEintrag(wort);
        if (gueltig.isEmpty()) {
            LOG.warn("Chatfilter-Wort abgewiesen (ungültig).");
            return;
        }
        var cfConfig = chatfilterKonfiguration;
        if (cfConfig == null) {
            cfConfig = new ChatfilterKonfiguration(this);
            try {
                cfConfig.laden();
            } catch (RuntimeException e) {
                LOG.warn("Chatfilter-Wort abgewiesen (Konfiguration fehlt).", e);
                return;
            }
            chatfilterKonfiguration = cfConfig;
        }
        File datei;
        try {
            datei = cfConfig.dateiAufloesen(cfConfig.wortlisteDateiname());
            BridgeDateien.fuegeWortHinzu(datei, gueltig.get());
        } catch (IOException | RuntimeException e) {
            LOG.warn("Chatfilter-Wort konnte nicht gespeichert werden.", e);
            return;
        }
        var dienst = chatfilterService;
        if (dienst == null) {
            LOG.info("Chatfilter-Wort '{}' gespeichert (aktiv ab Start/Reload).", gueltig.get());
            return;
        }
        try {
            var zeilen = cfConfig.leseZeilen(datei);
            dienst.aktualisiereWortliste(
                    new WortlistenFilter(zeilen));
            LOG.info("Chatfilter-Wort '{}' übernommen (sofort aktiv).", gueltig.get());
        } catch (IOException | RuntimeException e) {
            LOG.warn("Chatfilter-Wort gespeichert, Live-Update fehlgeschlagen (Reload nötig).", e);
        }
    }

    private String liesPluginVersion() {
        try {
            String version = getPluginMeta().getVersion();
            return version == null || version.isBlank() ? "unbekannt" : version.trim();
        } catch (RuntimeException e) {
            LOG.debug("Plugin-Version konnte nicht ermittelt werden.", e);
            return "unbekannt";
        }
    }

    private String liesPlattform() {
        try {
            String name = getServer().getName();
            return name == null || name.isBlank() ? "unbekannt" : name.trim();
        } catch (RuntimeException e) {
            LOG.debug("Server-Plattform konnte nicht ermittelt werden.", e);
            return "unbekannt";
        }
    }

    private BridgeDiagnosticsBefehl.ChatfilterInfo chatfilterInfoMoment() {
        var cfConfig = chatfilterKonfiguration;
        var dienst = chatfilterService;
        if (cfConfig == null) {
            return new BridgeDiagnosticsBefehl.ChatfilterInfo(false, "deaktiviert");
        }
        boolean dateiAktiv = cfConfig.aktiv();
        if (dienst == null) {
            return dateiAktiv
                    ? new BridgeDiagnosticsBefehl.ChatfilterInfo(true, "aktiv, aber Dienst fehlt (Wortliste/Modell fehlt?)")
                    : new BridgeDiagnosticsBefehl.ChatfilterInfo(false, "deaktiviert");
        }
        try {
            // Ein Laufzeitschalter kann den Filter unabhaengig von der Datei abschalten.
            Boolean filterOverride = dienst.filterAktivOverride();
            boolean effektivAktiv = filterOverride != null ? filterOverride : dateiAktiv;
            if (!effektivAktiv) {
                return new BridgeDiagnosticsBefehl.ChatfilterInfo(false,
                        filterOverride == null ? "deaktiviert" : "deaktiviert (Laufzeitschalter)");
            }
            if (Boolean.FALSE.equals(dienst.kiAktivOverride())) {
                return new BridgeDiagnosticsBefehl.ChatfilterInfo(true, "aktiv, KI aus (Laufzeitschalter)");
            }
        } catch (RuntimeException e) {
            LOG.debug("Laufzeit-Schalter konnten fuer die Diagnose nicht gelesen werden.", e);
        }
        try {
            if (dienst.kiDefekt()) {
                return new BridgeDiagnosticsBefehl.ChatfilterInfo(true,
                        "aktiv, aber KI defekt (nur Wortliste, " + dienst.kiFehlerFolge()
                                + " Fehler in Folge) – Modell prüfen");
            }
        } catch (RuntimeException e) {
            LOG.debug("KI-Defekt-Check fehlgeschlagen.", e);
        }
        return new BridgeDiagnosticsBefehl.ChatfilterInfo(true, "aktiv");
    }
}
