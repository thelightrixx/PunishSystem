package de.lightrixx.punish.bridge;

import de.lightrixx.punish.core.AuftragsPlaner;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.Supplier;

/** Wiederholt die Anmeldung, wenn beim Start noch kein Spieler den Plugin-Kanal trägt. */
record BridgeAnmeldung(Plugin plugin, KanalClient kanal, BridgeKonfiguration config, AuftragsPlaner planer,
                       MuteCache mutes, Supplier<JarEmpfaenger> updateEmpfaenger) implements Listener {

    private static final Logger LOG = LoggerFactory.getLogger(BridgeAnmeldung.class);

    void starten() {
        try {
            kanal.konfiguriereDirekt(config.direktAktiv(), config.direktHost(), config.direktPort(), config.serverName());
        } catch (RuntimeException e) {
            LOG.error("Direkttunnel konnte nicht gestartet werden. Der Plugin-Kanal bleibt verfügbar.", e);
        }
        sendeHello();
        for (long ticks : new long[]{100L, 300L, 600L}) {
            planer.spaeterAsync(() -> {
                if (!mutes.istJeSynchronisiert()) sendeHello();
            }, ticks);
        }
        planer.intervallAsync(this::auffrischen, 2400L, 2400L);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @EventHandler
    public void beiJoin(PlayerJoinEvent event) {
        long vorJoin = kanal.letzteProxyBestaetigungMillis();
        for (long ticks : new long[]{40L, 100L, 220L}) {
            planer.spaeterAsync(() -> {
                if (kanal.vollSyncNoetig() || kanal.letzteProxyBestaetigungMillis() == vorJoin) {
                    sendeHello();
                }
            }, ticks);
        }
    }

    private void sendeHello() {
        try {
            // Der Proxy kann den Namen seit der Planung per HELLO_ACK korrigiert haben.
            kanal.sendeHello(config.serverName());
        } catch (RuntimeException e) {
            LOG.debug("HELLO konnte nicht gesendet werden.", e);
        }
    }

    private void auffrischen() {
        try {
            var empfaenger = updateEmpfaenger.get();
            if (empfaenger != null) empfaenger.pruefeVormerkung();
        } catch (RuntimeException e) {
            LOG.warn("Update-Vormerkung konnte nicht geprüft werden.", e);
        }
        sendeHello();
        if (!mutes.istJeSynchronisiert()) return;
        long kontakt = Math.max(mutes.letzteSyncMillis(), kanal.letzteProxyBestaetigungMillis());
        long alter = System.currentTimeMillis() - kontakt;
        if (kontakt > 0 && alter > 600_000L && !plugin.getServer().getOnlinePlayers().isEmpty()) {
            LOG.warn("Seit {} Min keine Proxy-Bestätigung oder Strafsynchronisation. "
                    + "Gecachte Strafen bleiben aktiv. Bridge-Verbindung prüfen.", alter / 60_000L);
        }
    }
}
