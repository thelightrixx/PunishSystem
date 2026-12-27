package de.lightrixx.punish.bridge;

import com.destroystokyo.paper.event.server.AsyncTabCompleteEvent;
import de.lightrixx.punish.bridge.chatfilter.ChatfilterService;
import de.lightrixx.punish.chatfilter.ChatfilterAusfall;
import de.lightrixx.punish.chatfilter.FilterKanal;
import de.lightrixx.punish.chatfilter.FilterTreffer;
import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.model.CachedPlayer;
import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.storage.PlayerCache;
import de.lightrixx.punish.util.ZeitFormat;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Vehicle;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerEditBookEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.event.vehicle.VehicleMoveEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

public final class BridgeEnforcementListener implements Listener {

    private static final Logger LOG = LoggerFactory.getLogger(BridgeEnforcementListener.class);

    private volatile Set<String> blockierteBefehleCache = null;
    private volatile long blockierteBefehleCacheZeit = 0L;
    private static final long BLOCKLISTE_TTL_MILLIS = 30_000L;
    static final long SYNC_SPERRFENSTER_MILLIS = 10_000L;
    private final long startMillis = System.currentTimeMillis();

    private final MuteCache muteCache;
    private final IpMuteCache ipMuteCache;
    private final BanCache banCache;
    private final TimeoutCache timeoutCache;
    private final FreezeCache freezeCache;
    private final ConcurrentHashMap<UUID, Long> freezeHinweisCooldown =
            new ConcurrentHashMap<>();
    private static final long FREEZE_HINWEIS_COOLDOWN_MILLIS = 3000L;
    private final ConcurrentHashMap<UUID, Long> ambossHinweisCooldown =
            new ConcurrentHashMap<>();
    static final long AMBOSS_HINWEIS_COOLDOWN_MILLIS = 1000L;
    private final BridgeKonfiguration config;
    private final KanalClient kanal;
    private final BridgeHinweise hinweise;
    private final PlayerCache playerCache;
    private volatile ChatfilterService chatfilterService;
    private volatile boolean ventureChatAktiv;

    public BridgeEnforcementListener(MuteCache muteCache, BridgeKonfiguration config,
                                     KanalClient kanal, MiniMessage miniMessage,
                                     PlayerCache playerCache) {
        this(muteCache, null, null, null, null, config, kanal, miniMessage, playerCache);
    }

    public BridgeEnforcementListener(MuteCache muteCache, IpMuteCache ipMuteCache, BridgeKonfiguration config,
                                     KanalClient kanal, MiniMessage miniMessage,
                                     PlayerCache playerCache) {
        this(muteCache, ipMuteCache, null, null, null, config, kanal, miniMessage, playerCache);
    }

    public BridgeEnforcementListener(MuteCache muteCache, IpMuteCache ipMuteCache, BanCache banCache,
                                     TimeoutCache timeoutCache, BridgeKonfiguration config,
                                     KanalClient kanal, MiniMessage miniMessage,
                                     PlayerCache playerCache) {
        this(muteCache, ipMuteCache, banCache, timeoutCache, null, config, kanal, miniMessage, playerCache);
    }

    public BridgeEnforcementListener(MuteCache muteCache, IpMuteCache ipMuteCache, BanCache banCache,
                                     TimeoutCache timeoutCache, FreezeCache freezeCache, BridgeKonfiguration config,
                                     KanalClient kanal, MiniMessage miniMessage,
                                     PlayerCache playerCache) {
        this.muteCache = Objects.requireNonNull(muteCache, "Der Mute-Cache darf nicht null sein.");
        this.ipMuteCache = ipMuteCache;
        this.banCache = banCache;
        this.timeoutCache = timeoutCache;
        this.freezeCache = freezeCache;
        this.config = Objects.requireNonNull(config, "Die Konfiguration darf nicht null sein.");
        this.kanal = Objects.requireNonNull(kanal, "Der Kanal darf nicht null sein.");
        this.hinweise = new BridgeHinweise(config, Objects.requireNonNull(miniMessage, "MiniMessage darf nicht null sein."));
        this.playerCache = Objects.requireNonNull(playerCache, "Der PlayerCache darf nicht null sein.");
    }

    private String aktuellerServer() {
        try {
            return config.serverName();
        } catch (RuntimeException e) {
            LOG.debug("Servername für Bridge-Enforcement konnte nicht gelesen werden.", e);
            return "unbekannt";
        }
    }

    private record ChatStrafen(boolean erstSyncFehlt, Optional<Protokoll.FreezeEintrag> freeze,
                               Optional<Protokoll.MuteEintrag> mute, Optional<Protokoll.IpMuteEintrag> ipMute) { }

    private ChatStrafen chatStrafen(Player spieler) {
        synchronized (muteCache) {
            return new ChatStrafen(muteErstSyncFehlt(), findeAktivenFreeze(spieler),
                    muteCache.findeAktiv(spieler.getUniqueId(), aktuellerServer(), System.currentTimeMillis()),
                    findeAktivenIpMute(spieler));
        }
    }

    private Optional<Protokoll.FreezeEintrag> findeAktivenFreeze(Player spieler) {
        if (freezeCache == null || spieler == null) {
            return Optional.empty();
        }
        try {
            return freezeCache.findeAktiv(spieler.getUniqueId(), aktuellerServer(), System.currentTimeMillis());
        } catch (RuntimeException e) {
            LOG.debug("Freeze-Check fehlgeschlagen (Fail-Open).", e);
            return Optional.empty();
        }
    }

    private Optional<Protokoll.IpMuteEintrag> findeAktivenIpMute(Player spieler) {
        if (ipMuteCache == null || spieler == null) {
            return Optional.empty();
        }
        String ip = ipVon(spieler);
        if (ip == null || ip.isBlank() || "unbekannt".equalsIgnoreCase(ip)) {
            return Optional.empty();
        }
        return ipMuteCache.findeAktiv(ip, aktuellerServer(), System.currentTimeMillis());
    }

    private static String ipVon(Player spieler) {
        try {
            InetSocketAddress adresse = spieler.getAddress();
            if (adresse != null && adresse.getAddress() != null) {
                String roh = adresse.getAddress().getHostAddress();
                if (roh != null && !roh.isBlank()) {
                    return roh;
                }
            }
        } catch (RuntimeException e) {
            LOG.trace("Spieler-IP konnte nicht gelesen werden.", e);
        }
        return "unbekannt";
    }

    boolean muteErstSyncFehlt() {
        try {
            return muteCache == null || !muteCache.istJeSynchronisiert();
        } catch (RuntimeException e) {
            LOG.warn("Mute-Status unbekannt. Chat bleibt bis zur Synchronisierung gesperrt.", e);
            return true;
        }
    }

    static boolean ambossCooldownFaellig(long letzter, long jetzt) {
        return letzter <= 0L || jetzt - letzter >= AMBOSS_HINWEIS_COOLDOWN_MILLIS;
    }

    private boolean darfAmbossHinweis(UUID uuid) {
        long jetzt = System.currentTimeMillis();
        try {
            Long letzter = ambossHinweisCooldown.get(uuid);
            long wert = letzter == null ? 0L : letzter;
            if (!ambossCooldownFaellig(wert, jetzt)) {
                return false;
            }
            ambossHinweisCooldown.put(uuid, jetzt);
            return true;
        } catch (RuntimeException e) {
            LOG.debug("Amboss-Hinweis-Cooldown konnte nicht geprüft werden.", e);
            return true;
        }
    }

    boolean istFilterAusnahme(String befehl) {
        try {
            ChatfilterService chatfilter = chatfilterService;
            if (chatfilter == null) {
                return false;
            }
            return chatfilter.istFilterAusnahme(befehl);
        } catch (RuntimeException e) {
            LOG.debug("Chatfilter-Ausnahme konnte nicht geprüft werden.", e);
            return false;
        }
    }

    /**
     * Fallback-Deny für Direktjoins ohne Proxy (zweite Schicht hinter Proxy-Enforcement +
     * Firewall). Greift nur bei synchronisiertem Cache; vor Erst-Sync wird im
     * Startfenster (10s) fail-closed mit Hinweis abgewiesen, danach fail-open.
     * Der Proxy bleibt Source of Truth.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void beiPreLogin(AsyncPlayerPreLoginEvent event) {
        UUID uuid;
        try {
            uuid = event.getUniqueId();
        } catch (RuntimeException e) {
            LOG.debug("Bridge-PreLogin ohne UUID, überspringe Fallback-Deny.", e);
            return;
        }
        if (uuid == null) {
            return;
        }
        long jetzt = System.currentTimeMillis();
        String server = aktuellerServer();
        var grund = loginSperre(uuid, server, jetzt);
        if (grund != null) {
            try {
                event.disallow(grund == LoginSperre.BANN
                                ? AsyncPlayerPreLoginEvent.Result.KICK_BANNED
                                : AsyncPlayerPreLoginEvent.Result.KICK_OTHER,
                        grund == LoginSperre.SYNC ? hinweise.syncKick() : hinweise.fallbackKick());
            } catch (RuntimeException e) {
                LOG.debug("Bridge-PreLogin-Disallow fehlgeschlagen.", e);
            }
        }
    }

    private enum LoginSperre { SYNC, BANN, SONSTIGE }

    private LoginSperre loginSperre(UUID uuid, String server, long jetzt) {
        synchronized (muteCache) {
            if (istSyncSperrfensterAktiv()) {
                return LoginSperre.SYNC;
            }
            try {
                if (banCache != null && banCache.istJeSynchronisiert()
                        && banCache.findeAktiv(uuid, server, jetzt).isPresent()) {
                    LOG.warn("Bridge-Fallback-Deny: gebannter Spieler {} abgewiesen (Direktjoin?).", uuid);
                    return LoginSperre.BANN;
                }
                if (timeoutCache != null && timeoutCache.istJeSynchronisiert()
                        && timeoutCache.findeAktiv(uuid, server, jetzt).isPresent()) {
                    LOG.warn("Bridge-Fallback-Deny: Timeout-Spieler {} abgewiesen (Direktjoin?).", uuid);
                    return LoginSperre.SONSTIGE;
                }
                return null;
            } catch (RuntimeException e) {
                LOG.warn("Bridge-Fallback-Check fehlgeschlagen – Login wird zur Sicherheit abgewiesen.", e);
                return LoginSperre.SONSTIGE;
            }
        }
    }

    static boolean sperrfensterAktiv(long alterMillis, boolean banSync, boolean timeoutSync, boolean muteSync) {
        if (alterMillis >= SYNC_SPERRFENSTER_MILLIS) {
            return false;
        }
        return !(banSync && timeoutSync && muteSync);
    }

    boolean istSyncSperrfensterAktiv() {
        try {
            long alter = Math.max(0L, System.currentTimeMillis() - startMillis);
            boolean banSync = banCache != null && banCache.istJeSynchronisiert();
            boolean timeoutSync = timeoutCache != null && timeoutCache.istJeSynchronisiert();
            boolean muteSync = muteCache != null && muteCache.istJeSynchronisiert();
            return sperrfensterAktiv(alter, banSync, timeoutSync, muteSync);
        } catch (RuntimeException e) {
            LOG.warn("Status der Strafsynchronisierung unbekannt. Login vorerst abgewiesen.", e);
            return true;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void beiJoin(PlayerJoinEvent event) {
        try {
            Player spieler = event.getPlayer();
            playerCache.aktualisieren(new CachedPlayer(spieler.getUniqueId(), spieler.getName(),
                    ipVon(spieler), System.currentTimeMillis()));
        } catch (RuntimeException e) {
            LOG.debug("Bridge-Cache-Update fehlgeschlagen.", e);
        }
        try {
            kanal.sendeHello(aktuellerServer());
        } catch (RuntimeException e) {
            LOG.debug("HELLO-Heilung fehlgeschlagen.", e);
        }
        try {
            Player spieler = event.getPlayer();
            findeAktivenFreeze(spieler).ifPresent(eintrag -> sendeFreezeBlockiert(spieler, eintrag));
        } catch (RuntimeException e) {
            LOG.debug("Freeze-Join-Hinweis fehlgeschlagen.", e);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void beiQuit(PlayerQuitEvent event) {
        try {
            Player spieler = event.getPlayer();
            freezeHinweisCooldown.remove(spieler.getUniqueId());
            ambossHinweisCooldown.remove(spieler.getUniqueId());
            long jetzt = System.currentTimeMillis();
            playerCache.finden(spieler.getUniqueId()).ifPresent(alt -> {
                try {
                    playerCache.aktualisieren(alt.mitZuletztGesehen(jetzt));
                } catch (RuntimeException e) {
                    LOG.debug("Quit-Cache-Update fehlgeschlagen.", e);
                }
            });
        } catch (RuntimeException e) {
            LOG.debug("Bridge-Cache-Quit fehlgeschlagen.", e);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void beiChat(AsyncChatEvent event) {
        if (!ventureChatAktiv) {
            pruefeChat(event.getPlayer(), () -> PlainTextComponentSerializer.plainText().serialize(event.message()),
                    event.isAsynchronous(), () -> event.setCancelled(true));
        }
    }

    public void setVentureChatAktiv(boolean aktiv) {
        ventureChatAktiv = aktiv;
    }

    @EventHandler
    public void beiChatPluginAktiviert(PluginEnableEvent event) {
        if ("VentureChat".equalsIgnoreCase(event.getPlugin().getName())) {
            ventureChatAktiv = true;
        }
    }

    @EventHandler
    public void beiChatPluginDeaktiviert(PluginDisableEvent event) {
        if ("VentureChat".equalsIgnoreCase(event.getPlugin().getName())) {
            ventureChatAktiv = false;
        }
    }

    @SuppressWarnings("deprecation")
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void beiVentureChat(AsyncPlayerChatEvent event) {
        if (ventureChatAktiv) {
            pruefeChat(event.getPlayer(), event::getMessage, event.isAsynchronous(), () -> event.setCancelled(true));
        }
    }

    private void pruefeChat(Player spieler, Supplier<String> textLieferant, boolean asynchron, Runnable ablehnen) {
        var strafen = chatStrafen(spieler);
        Optional<Protokoll.FreezeEintrag> freeze = strafen.freeze();
        if (freeze.isPresent()) {
            ablehnen.run();
            sendeFreezeBlockiert(spieler, freeze.get());
            return;
        }
        if (strafen.erstSyncFehlt()) {
            ablehnen.run();
            hinweise.sendeSyncLaeuft(spieler);
            return;
        }
        Optional<Protokoll.MuteEintrag> mute = strafen.mute();
        if (mute.isPresent()) {
            ablehnen.run();
            sendeBlockiert(spieler, mute.get());
            return;
        }
        var ipMute = strafen.ipMute();
        if (ipMute.isPresent()) {
            ablehnen.run();
            sendeIpBlockiert(spieler, ipMute.get());
            return;
        }
        ChatfilterService chatfilter = chatfilterService;
        if (chatfilter == null) {
            return;
        }
        String text;
        try {
            text = textLieferant.get();
        } catch (RuntimeException e) {
            LOG.debug("Chat-Text konnte nicht gelesen werden.", e);
            return;
        }
        Optional<FilterTreffer> treffer;
        try {
            treffer = asynchron ? chatfilter.pruefeChat(spieler, text)
                    : chatfilter.pruefeStufe1(spieler, FilterKanal.CHAT, text);
        } catch (RuntimeException e) {
            LOG.debug("Chatfilter-Prüfung fehlgeschlagen (Fail-Open).", e);
            return;
        }
        if (treffer.isPresent()) {
            if (!chatfilter.beobachten()) {
                ablehnen.run();
                hinweise.sendeChatfilterBlockiert(spieler, treffer.get());
            }
            chatfilter.melden(spieler, text, treffer.get());
            return;
        }
        if (!asynchron && !chatfilter.umgeht(spieler)) {
            try {
                chatfilter.pruefeKiNachgelagert(spieler.getUniqueId(), spieler.getName(), FilterKanal.CHAT, text);
            } catch (RuntimeException e) {
                LOG.debug("Nachgelagerte KI-Prüfung (Chat) fehlgeschlagen.", e);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void beiBefehl(PlayerCommandPreprocessEvent event) {
        Player spieler = event.getPlayer();
        var strafen = chatStrafen(spieler);
        Optional<Protokoll.FreezeEintrag> freeze = strafen.freeze();
        if (freeze.isPresent()) {
            event.setCancelled(true);
            sendeFreezeBlockiert(spieler, freeze.get());
            return;
        }
        if (strafen.erstSyncFehlt()) {
            event.setCancelled(true);
            hinweise.sendeSyncLaeuft(spieler);
            return;
        }
        String befehl = extrahiereBefehl(event.getMessage().toLowerCase(Locale.ROOT));
        boolean muteRelevant = istMuteBlockiert(befehl);
        if (muteRelevant) {
            Optional<Protokoll.MuteEintrag> mute = strafen.mute();
            if (mute.isPresent()) {
                event.setCancelled(true);
                sendeBlockiert(spieler, mute.get());
                return;
            }
            var ipMute = strafen.ipMute();
            if (ipMute.isPresent()) {
                event.setCancelled(true);
                sendeIpBlockiert(spieler, ipMute.get());
                return;
            }
        }
        if (istFilterAusnahme(befehl)) {
            return;
        }
        ChatfilterService chatfilter = chatfilterService;
        if (chatfilter == null || chatfilter.umgeht(spieler)) {
            return;
        }
        String inhalt = befehlsInhalt(event.getMessage());
        if (inhalt.isBlank()) {
            return;
        }
        Optional<FilterTreffer> treffer;
        try {
            treffer = chatfilter.pruefeStufe1(spieler, FilterKanal.PRIVATNACHRICHT, inhalt);
        } catch (RuntimeException e) {
            LOG.debug("Chatfilter-Prüfung (Befehl) fehlgeschlagen (Fail-Open).", e);
            return;
        }
        if (treffer.isPresent()) {
            if (!chatfilter.beobachten()) {
                event.setCancelled(true);
                hinweise.sendeChatfilterBlockiert(spieler, treffer.get());
            }
            chatfilter.melden(spieler, inhalt, treffer.get());
            return;
        }
        try {
            chatfilter.pruefeKiNachgelagert(spieler.getUniqueId(), spieler.getName(),
                    FilterKanal.PRIVATNACHRICHT, inhalt);
        } catch (RuntimeException e) {
            LOG.debug("Nachgelagerte KI-Prüfung (Befehl) fehlgeschlagen.", e);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void beiBuch(PlayerEditBookEvent event) {
        pruefeMedium(event.getPlayer(), event, FilterKanal.BUCH, () -> buchText(event));
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void beiSchild(SignChangeEvent event) {
        pruefeMedium(event.getPlayer(), event, FilterKanal.SCHILD, () -> schildText(event));
    }

    private void pruefeMedium(Player spieler, Cancellable event,
                              FilterKanal kanal, Supplier<String> text) {
        var strafen = chatStrafen(spieler);
        if (strafen.erstSyncFehlt()) {
            event.setCancelled(true);
            hinweise.sendeSyncLaeuft(spieler);
            return;
        }
        var freeze = strafen.freeze();
        if (freeze.isPresent()) {
            event.setCancelled(true);
            sendeFreezeBlockiert(spieler, freeze.get());
            return;
        }
        Optional<Protokoll.MuteEintrag> mute = strafen.mute();
        if (mute.isPresent()) {
            event.setCancelled(true);
            sendeBlockiert(spieler, mute.get());
            return;
        }
        var ipMute = strafen.ipMute();
        if (ipMute.isPresent()) {
            event.setCancelled(true);
            sendeIpBlockiert(spieler, ipMute.get());
            return;
        }
        pruefeInhaltNachMute(spieler, kanal, text.get(), () -> event.setCancelled(true));
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void beiAmboss(PrepareAnvilEvent event) {
        if (!(event.getView().getPlayer() instanceof Player spieler)) {
            return;
        }
        var strafen = chatStrafen(spieler);
        if (strafen.erstSyncFehlt()) {
            event.setResult(null);
            if (darfAmbossHinweis(spieler.getUniqueId())) {
                hinweise.sendeSyncLaeuft(spieler);
            }
            return;
        }
        var freeze = strafen.freeze();
        if (freeze.isPresent()) {
            event.setResult(null);
            sendeFreezeBlockiert(spieler, freeze.get());
            return;
        }
        if (event.getResult() == null) {
            return;
        }
        Optional<Protokoll.MuteEintrag> mute = strafen.mute();
        if (mute.isPresent()) {
            event.setResult(null);
            if (darfAmbossHinweis(spieler.getUniqueId())) {
                sendeBlockiert(spieler, mute.get());
            }
            return;
        }
        var ipMute = strafen.ipMute();
        if (ipMute.isPresent()) {
            event.setResult(null);
            if (darfAmbossHinweis(spieler.getUniqueId())) {
                sendeIpBlockiert(spieler, ipMute.get());
            }
            return;
        }
        String name;
        try {
            name = event.getView().getRenameText();
        } catch (RuntimeException e) {
            LOG.debug("Amboss-Text konnte nicht gelesen werden.", e);
            return;
        }
        pruefeInhaltNachMute(spieler, FilterKanal.AMBOSS, name, () -> event.setResult(null));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void beiFreezeBewegung(PlayerMoveEvent event) {
        var freeze = findeAktivenFreeze(event.getPlayer());
        if (freeze.isEmpty()) {
            return;
        }
        var von = event.getFrom();
        var nach = event.getTo();
        if (nach == null) {
            return;
        }
        if (von.getX() != nach.getX() || von.getY() != nach.getY() || von.getZ() != nach.getZ()
                || !von.getWorld().equals(nach.getWorld())) {
            event.setCancelled(true);
            sendeFreezeBlockiert(event.getPlayer(), freeze.get());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void beiFreezeFahrzeug(VehicleMoveEvent event) {
        boolean eingefroren = false;
        try {
            for (Entity passagier : event.getVehicle().getPassengers()) {
                if (passagier instanceof Player spieler) {
                    var freeze = findeAktivenFreeze(spieler);
                    if (freeze.isPresent()) {
                        eingefroren = true;
                        sendeFreezeBlockiert(spieler, freeze.get());
                    }
                }
            }
        } catch (RuntimeException e) {
            LOG.debug("Freeze-Fahrzeugcheck fehlgeschlagen.", e);
        }
        if (eingefroren) {
            try {
                BridgePlattform.setzeFahrzeugZurueck(event.getVehicle(), event.getFrom());
            } catch (RuntimeException e) {
                LOG.debug("Freeze-Fahrzeug konnte nicht zurückgesetzt werden.", e);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void beiFreezeAufsitzen(VehicleEnterEvent event) {
        try {
            if (event.getEntered() instanceof Player spieler) {
                var freeze = findeAktivenFreeze(spieler);
                if (freeze.isPresent()) {
                    event.setCancelled(true);
                    sendeFreezeBlockiert(spieler, freeze.get());
                    return;
                }
            }
            Optional<Protokoll.FreezeEintrag> gefrorenerInsasse = findeGefrorenenInsassen(event.getVehicle());
            if (gefrorenerInsasse.isPresent()) {
                event.setCancelled(true);
                if (event.getEntered() instanceof Player einsteiger) {
                    sendeFreezeBlockiert(einsteiger, gefrorenerInsasse.get());
                }
            }
        } catch (RuntimeException e) {
            LOG.debug("Freeze-Aufsitzcheck fehlgeschlagen.", e);
        }
    }

    private Optional<Protokoll.FreezeEintrag> findeGefrorenenInsassen(Vehicle fahrzeug) {
        if (fahrzeug == null || freezeCache == null) {
            return Optional.empty();
        }
        try {
            for (Entity passagier : fahrzeug.getPassengers()) {
                if (passagier instanceof Player spieler) {
                    var freeze = findeAktivenFreeze(spieler);
                    if (freeze.isPresent()) {
                        return freeze;
                    }
                }
            }
        } catch (RuntimeException e) {
            LOG.debug("Freeze-Insassen-Check fehlgeschlagen.", e);
        }
        return Optional.empty();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void beiFreezeTeleport(PlayerTeleportEvent event) {
        var freeze = findeAktivenFreeze(event.getPlayer());
        if (freeze.isEmpty()) {
            return;
        }
        switch (event.getCause()) {
            case PLUGIN, UNKNOWN -> {
            }
            default -> {
                event.setCancelled(true);
                sendeFreezeBlockiert(event.getPlayer(), freeze.get());
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void beiFreezeAbbau(BlockBreakEvent event) {
        blockiereBeiFreeze(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void beiFreezePlatzieren(BlockPlaceEvent event) {
        blockiereBeiFreeze(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void beiFreezeInteraktion(PlayerInteractEvent event) {
        blockiereBeiFreeze(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void beiFreezeEntitaetInteraktion(PlayerInteractEntityEvent event) {
        blockiereBeiFreeze(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void beiFreezeAngriff(EntityDamageByEntityEvent event) {
        Player angreifer = null;
        if (event.getDamager() instanceof Player direkt) {
            angreifer = direkt;
        } else if (event.getDamager() instanceof Projectile projektil
                && projektil.getShooter() instanceof Player schuetze) {
            angreifer = schuetze;
        }
        if (angreifer == null) {
            return;
        }
        blockiereBeiFreeze(angreifer, event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void beiFreezeBogen(EntityShootBowEvent event) {
        if (!(event.getEntity() instanceof Player spieler)) {
            return;
        }
        blockiereBeiFreeze(spieler, event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void beiFreezeVerbrauchen(PlayerItemConsumeEvent event) {
        blockiereBeiFreeze(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void beiFreezeDrop(PlayerDropItemEvent event) {
        blockiereBeiFreeze(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void beiFreezePickup(EntityPickupItemEvent event) {
        if (!(event.getEntity() instanceof Player spieler)) {
            return;
        }
        blockiereBeiFreeze(spieler, event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void beiFreezeInventarKlick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player spieler)) {
            return;
        }
        blockiereBeiFreeze(spieler, event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void beiFreezeInventarZiehen(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player spieler)) {
            return;
        }
        blockiereBeiFreeze(spieler, event);
    }

    private void blockiereBeiFreeze(Player spieler, Cancellable event) {
        findeAktivenFreeze(spieler).ifPresent(freeze -> {
            event.setCancelled(true);
            sendeFreezeBlockiert(spieler, freeze);
        });
    }

    private void sendeFreezeBlockiert(Player spieler, Protokoll.FreezeEintrag freeze) {
        long jetzt = System.currentTimeMillis();
        try {
            Long letzter = freezeHinweisCooldown.get(spieler.getUniqueId());
            if (letzter != null && jetzt - letzter < FREEZE_HINWEIS_COOLDOWN_MILLIS) {
                return;
            }
            freezeHinweisCooldown.put(spieler.getUniqueId(), jetzt);
        } catch (RuntimeException e) {
            LOG.trace("Freeze-Cooldown konnte nicht geprüft werden.", e);
        }
        String rest = freeze.istPermanent() ? "Permanent" : ZeitFormat.formatRestzeit(Math.max(0L, freeze.ablaufAm() - jetzt));
        hinweise.sperre(spieler, MessageKeys.FREEZE_BLOCKIERT, freeze.grund(), rest);
    }

    private void pruefeInhaltNachMute(Player spieler, FilterKanal kanal, String text, Runnable abbrechen) {
        if (text == null || text.isBlank()) {
            return;
        }
        ChatfilterService chatfilter = chatfilterService;
        if (chatfilter == null || chatfilter.umgeht(spieler)) {
            return;
        }
        Optional<FilterTreffer> treffer;
        try {
            treffer = chatfilter.pruefeBlockierend(spieler, kanal, text);
        } catch (ChatfilterAusfall e) {
            LOG.debug("Synchroner KI-Check für {} nicht möglich. Prüfe nachgelagert.", kanal, e);
            try {
                chatfilter.pruefeKiNachgelagert(spieler.getUniqueId(), spieler.getName(), kanal, text);
            } catch (RuntimeException ex) {
                LOG.debug("Nachgelagerte KI-Prüfung fehlgeschlagen.", ex);
            }
            return;
        } catch (RuntimeException e) {
            LOG.debug("Chatfilter-Prüfung fehlgeschlagen (Fail-Open).", e);
            return;
        }
        if (treffer.isPresent()) {
            if (!chatfilter.beobachten()) {
                try {
                    abbrechen.run();
                } catch (RuntimeException e) {
                    LOG.debug("Event-Abbruch fehlgeschlagen.", e);
                }
                if (kanal != FilterKanal.AMBOSS || darfAmbossHinweis(spieler.getUniqueId())) {
                    hinweise.sendeChatfilterBlockiert(spieler, treffer.get());
                }
            }
            chatfilter.melden(spieler, text, treffer.get());
        }
    }

    private static String buchText(PlayerEditBookEvent event) {
        try {
            var meta = event.getNewBookMeta();
            if (meta == null) {
                return "";
            }
            StringBuilder sb = new StringBuilder();
            Component titel = meta.title();
            if (titel != null) {
                sb.append(PlainTextComponentSerializer.plainText().serialize(titel));
            }
            for (Component seite : meta.pages()) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                try {
                    sb.append(PlainTextComponentSerializer.plainText().serialize(seite));
                } catch (RuntimeException e) {
                    LOG.trace("Buch-Seite konnte nicht gelesen werden.", e);
                }
            }
            return sb.toString();
        } catch (RuntimeException e) {
            LOG.debug("Buch-Text konnte nicht gelesen werden.", e);
            return "";
        }
    }

    private static String schildText(SignChangeEvent event) {
        try {
            StringBuilder sb = new StringBuilder();
            for (Component zeile : event.lines()) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                try {
                    sb.append(PlainTextComponentSerializer.plainText().serialize(zeile));
                } catch (RuntimeException e) {
                    LOG.trace("Schild-Zeile konnte nicht gelesen werden.", e);
                }
            }
            return sb.toString();
        } catch (RuntimeException e) {
            LOG.debug("Schild-Text konnte nicht gelesen werden.", e);
            return "";
        }
    }

    private static String befehlsInhalt(String nachricht) {
        if (nachricht == null) {
            return "";
        }
        String getrimmt = nachricht.trim();
        int leerzeichen = getrimmt.indexOf(' ');
        if (leerzeichen < 0) {
            return "";
        }
        return getrimmt.substring(leerzeichen + 1).trim();
    }

    private void sendeBlockiert(Player spieler, Protokoll.MuteEintrag mute) {
        hinweise.sperre(spieler, MessageKeys.MUTE_BLOCKIERT, mute.grund(),
                ZeitFormat.formatRestzeit(mute.verbleibend(System.currentTimeMillis())));
    }

    private void sendeIpBlockiert(Player spieler, Protokoll.IpMuteEintrag mute) {
        hinweise.sperre(spieler, MessageKeys.MUTE_BLOCKIERT, mute.grund(),
                ZeitFormat.formatRestzeit(mute.verbleibend(System.currentTimeMillis())));
    }

    private String extrahiereBefehl(String nachricht) {
        if (nachricht == null) {
            return "/";
        }
        String getrimmt = nachricht.trim();
        int leerzeichenIndex = getrimmt.indexOf(' ');
        String befehl = (leerzeichenIndex == -1) ? getrimmt : getrimmt.substring(0, leerzeichenIndex);
        befehl = befehl.replaceAll("^/+", "/");
        int namespaceIndex = befehl.lastIndexOf(':');
        if (namespaceIndex >= 0) {
            befehl = "/" + befehl.substring(namespaceIndex + 1);
        }
        int atIndex = befehl.indexOf('@');
        if (atIndex >= 0) {
            befehl = befehl.substring(0, atIndex);
        }
        int doppelpunktIndex = befehl.indexOf(':', 1);
        if (doppelpunktIndex >= 0) {
            befehl = befehl.substring(0, doppelpunktIndex);
        }
        if (!befehl.startsWith("/")) {
            befehl = "/" + befehl;
        }
        return befehl;
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void beiTabComplete(AsyncTabCompleteEvent event) {
        if (!(event.getSender() instanceof Player spieler)) {
            return;
        }
        var strafen = chatStrafen(spieler);
        try {
            if (strafen.freeze().isPresent()) {
                event.setCompletions(List.of());
                return;
            }
        } catch (RuntimeException e) {
            LOG.debug("Freeze-Tab-Complete-Filter fehlgeschlagen.", e);
        }
        String befehl;
        try {
            befehl = extrahiereBefehl(event.getBuffer().toLowerCase(Locale.ROOT));
        } catch (RuntimeException e) {
            LOG.debug("Befehl für Tab-Complete-Filter konnte nicht gelesen werden.", e);
            return;
        }
        if (!istMuteBlockiert(befehl)) {
            return;
        }
        try {
            if (strafen.mute().isPresent()
                    || strafen.ipMute().isPresent()) {
                event.setCompletions(List.of());
            }
        } catch (RuntimeException e) {
            LOG.debug("Tab-Complete-Filter fehlgeschlagen.", e);
        }
    }

    private boolean istMuteBlockiert(String befehl) {
        long jetzt = System.currentTimeMillis();
        Set<String> gecacht = blockierteBefehleCache;
        if (gecacht == null || jetzt - blockierteBefehleCacheZeit > BLOCKLISTE_TTL_MILLIS) {
            Set<String> neu;
            try {
                neu = Set.copyOf(config.muteBlockierteBefehle());
            } catch (RuntimeException e) {
                LOG.debug("Mute-Befehlsliste konnte nicht gelesen werden; verwende Fallback.", e);
                neu = (gecacht != null) ? gecacht : Set.of(
                        "/msg", "/tell", "/w", "/whisper", "/t",
                        "/r", "/reply",
                        "/me", "/action",
                        "/tellraw", "/say", "/teammsg",
                        "/pm", "/dm", "/message",
                        "/party", "/p",
                        "/guild", "/g",
                        "/plot",
                        "/channel", "/ch",
                        "/mail", "/nick", "/emsg", "/ereply", "/m");
            }
            gecacht = neu;
            blockierteBefehleCache = neu;
            blockierteBefehleCacheZeit = jetzt;
        }
        for (String blockiert : gecacht) {
            if (blockiert == null || blockiert.isBlank()) {
                continue;
            }
            String eintrag = blockiert.trim();
            if (eintrag.endsWith("*")) {
                String praefix = eintrag.substring(0, eintrag.length() - 1).trim();
                if (!praefix.isEmpty() && befehl.toLowerCase(Locale.ROOT).startsWith(praefix.toLowerCase(Locale.ROOT))) {
                    return true;
                }
                continue;
            }
            if (eintrag.equalsIgnoreCase(befehl)) {
                return true;
            }
        }
        return false;
    }

    public void invalidiereBlockliste() {
        blockierteBefehleCacheZeit = 0L;
    }

    public void setChatfilter(ChatfilterService chatfilterService) {
        this.chatfilterService = chatfilterService;
    }
}
