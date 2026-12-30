package de.lightrixx.punish.bridge;

import de.lightrixx.punish.bridge.gui.GuiDatenDienst;
import de.lightrixx.punish.bridge.gui.GuiListener;
import de.lightrixx.punish.bridge.gui.GuiManager;
import de.lightrixx.punish.bridge.gui.PunishGuiCommand;
import de.lightrixx.punish.storage.PlayerCache;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandSendEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/** Bukkit und Brigadier müssen dieselben Weiterleitungen und Rechte verwenden. */
record BridgeBefehle(JavaPlugin plugin, KanalClient kanal, BridgeKonfiguration config,
                     BanCache bans, MuteCache mutes, TimeoutCache timeouts, IpMuteCache ipMutes,
                     FreezeCache freezes, PlayerCache spieler) implements Listener {

    private static final Logger LOG = LoggerFactory.getLogger(BridgeBefehle.class);

    private record Weiterleitung(String name, String recht, boolean mitScope) { }

    private static final List<Weiterleitung> WEITERLEITUNGEN = List.of(
            new Weiterleitung("mute", "punish.mute", true),
            new Weiterleitung("unmute", "punish.unmute", false),
            new Weiterleitung("mute-ip", "punish.muteip", true),
            new Weiterleitung("unmute-ip", "punish.unmuteip", false),
            new Weiterleitung("mute-all", "punish.muteall", true),
            new Weiterleitung("unmute-all", "punish.unmuteall", false),
            new Weiterleitung("punish-status", "punish.status", true),
            new Weiterleitung("pscheck", "punish.status", false),
            new Weiterleitung("punish-history", "punish.history", true),
            new Weiterleitung("alts", "punish.alts", true),
            new Weiterleitung("ban", "punish.ban", true),
            new Weiterleitung("permabann", "punish.permabann", true),
            new Weiterleitung("ban-ip", "punish.banip", true),
            new Weiterleitung("unban-ip", "punish.unbanip", false),
            new Weiterleitung("ban-all", "punish.banall", true),
            new Weiterleitung("kick", "punish.kick", false),
            new Weiterleitung("kick-ip", "punish.kickip", false),
            new Weiterleitung("kick-all", "punish.kickall", false),
            new Weiterleitung("pardon", "punish.pardon", false),
            new Weiterleitung("pardon-all", "punish.pardonall", true),
            new Weiterleitung("timeout", "punish.timeout", true),
            new Weiterleitung("untimeout", "punish.untimeout", false),
            new Weiterleitung("timeout-ip", "punish.timeoutip", true),
            new Weiterleitung("untimeout-ip", "punish.untimeoutip", false),
            new Weiterleitung("timeout-all", "punish.timeoutall", true),
            new Weiterleitung("untimeout-all", "punish.untimeoutall", false),
            new Weiterleitung("freeze", "punish.freeze", true),
            new Weiterleitung("unfreeze", "punish.unfreeze", false),
            new Weiterleitung("verstoss", "punish.verstoss", false),
            new Weiterleitung("punish-note", "punish.note", false),
            new Weiterleitung("punish-edit", "punish.edit", true),
            new Weiterleitung("warn", "punish.warn", false),
            new Weiterleitung("punish", "punish.templates", true),
            new Weiterleitung("punish-delete-ip", "punish.deleteip", false),
            new Weiterleitung("punish-version", "punish.version", false),
            new Weiterleitung("punish-help", "punish.help", false),
            new Weiterleitung("chatfilter", "punish.chatfilter", false),
            new Weiterleitung("punish-undo", "punish.undo", false),
            new Weiterleitung("punish-stats", "punish.stats", false),
            new Weiterleitung("punish-export", "punish.export", false),
            new Weiterleitung("punish-search", "punish.search", false),
            new Weiterleitung("punish-fall", "punish.fall", false),
            new Weiterleitung("punish-katalog", "punish.katalog", true),
            new Weiterleitung("chatfilter-pruefung", "punish.chatfilter.pruefung", false));

    GuiManager registrieren(BridgeDiagnosticsBefehl diagnose) {
        var eintraege = new ArrayList<BridgeBrigadierBefehle.Eintrag>();
        for (String name : List.of("report", "reports")) {
            registriere(eintraege, new ReportWeiterleitung(kanal, name, "punish." + name), true, false);
        }
        GuiManager gui = registriereGui(eintraege);
        for (Weiterleitung ziel : WEITERLEITUNGEN) {
            var tunnel = new BridgeBefehlWeiterleitung(kanal, ziel.name(), ziel.recht(), ziel.mitScope(), config);
            if ("punish".equals(ziel.name())) { tunnel.zentrale = gui; }
            tunnel.mitStrafCaches(bans, mutes, timeouts, ipMutes);
            tunnel.mitFreezeCache(freezes);
            tunnel.mitSpielerCache(spieler);
            registriere(eintraege, tunnel, true, true);
        }
        try {
            registriereBukkit("punish-diagnostics", diagnose, true);
        } catch (RuntimeException e) {
            LOG.warn("Diagnose-Befehl konnte nicht registriert werden.", e);
        }
        try {
            registriereBrigadier(eintraege);
        } catch (RuntimeException | LinkageError e) {
            LOG.debug("Brigadier-TAB übersprungen (Legacy-TAB bleibt aktiv).", e);
        }
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        return gui;
    }

    @EventHandler
    public void filtereBukkitBefehle(PlayerCommandSendEvent event) {
        // Bukkit behält bei der Registrierung auch eigene Namen und Aliase ohne Brigadier-Prüfung.
        var server = plugin.getServer();
        var sender = event.getPlayer();
        event.getCommands().removeIf(name -> {
            PluginCommand befehl = server.getPluginCommand(name);
            if (befehl == null || befehl.getPlugin() != plugin) {
                return false;
            }
            if (befehl.getExecutor() instanceof TunnelVorschlag tunnel) {
                return !tunnel.darfSehen(sender);
            }
            return befehl.getExecutor() instanceof BridgeDiagnosticsBefehl
                    && !sender.hasPermission("punish.diagnostics");
        });
    }

    private GuiManager registriereGui(List<BridgeBrigadierBefehle.Eintrag> eintraege) {
        try {
            var daten = new GuiDatenDienst(kanal, config);
            var gui = new GuiManager(plugin, kanal, config, daten);
            registriere(eintraege, new PunishGuiCommand(gui), false, true);
            registriere(eintraege, new PunishGuiCommand(gui, true), false, true);
            plugin.getServer().getPluginManager().registerEvents(new GuiListener(gui), plugin);
            return gui;
        } catch (RuntimeException e) {
            LOG.warn("PunishGUI konnte nicht registriert werden (Bridge läuft ohne GUI weiter).", e);
            return null;
        }
    }

    private <T extends CommandExecutor & TabCompleter & TunnelVorschlag> void registriere(
            List<BridgeBrigadierBefehle.Eintrag> eintraege, T tunnel, boolean mitNamensraum, boolean eigeneRechte) {
        String name = tunnel.zielBefehl();
        PluginCommand befehl = registriereBukkit(name, tunnel, eigeneRechte);
        List<String> aliase = new ArrayList<>();
        String beschreibung = "";
        if (befehl != null) {
            for (String alias : befehl.getAliases()) {
                if (alias != null && !alias.isBlank()) aliase.add(alias.trim());
            }
            beschreibung = befehl.getDescription();
        }
        if (mitNamensraum) {
            var original = List.copyOf(aliase);
            aliase.add("punish:" + name);
            for (String alias : original) aliase.add("punish:" + alias);
        }
        eintraege.add(new BridgeBrigadierBefehle.Eintrag(name, aliase, beschreibung, tunnel));
    }

    private <T extends CommandExecutor & TabCompleter> PluginCommand registriereBukkit(
            String name, T ausfuehrung, boolean eigeneRechte) {
        PluginCommand befehl = plugin.getCommand(name);
        if (befehl == null) {
            LOG.warn("Der Befehl '{}' ist nicht in der plugin.yml definiert.", name);
            return null;
        }
        // Der Tunnel prüft auch alternative Rechte wie punish.chatfilter.sync.
        if (eigeneRechte) befehl.setPermission(null);
        befehl.setExecutor(ausfuehrung);
        befehl.setTabCompleter(ausfuehrung);
        return befehl;
    }

    private void registriereBrigadier(List<BridgeBrigadierBefehle.Eintrag> eintraege) {
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS,
                event -> BridgeBrigadierBefehle.registrieren(event.registrar(), eintraege,
                        config.befehleUeberschreiben()));
        LOG.info("Brigadier-TAB für {} Befehle registriert.", eintraege.size());
    }
}
