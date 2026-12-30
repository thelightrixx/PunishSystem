package de.lightrixx.punish.bridge;

import de.lightrixx.punish.bridge.chatfilter.ChatfilterKonfiguration;
import de.lightrixx.punish.core.AuftragsPlaner;
import de.lightrixx.punish.core.BukkitAuftragsPlaner;
import de.lightrixx.punish.storage.IoExecutor;
import org.bukkit.Server;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.PluginCommandYamlParser;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerCommandSendEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BridgeStartTest {
    private final Server server = mock(Server.class);
    private final PluginManager manager = mock(PluginManager.class);
    private final KanalClient kanal = mock(KanalClient.class);
    private final BridgeKonfiguration config = mock(BridgeKonfiguration.class);
    private final AuftragsPlaner planer = mock(AuftragsPlaner.class);
    private final MuteCache mutes = new MuteCache();
    private final JavaPlugin plugin = mock(JavaPlugin.class);

    @BeforeEach
    void vorbereiten() {
        when(server.getPluginManager()).thenReturn(manager);
        when(server.getName()).thenReturn("Paper");
        when(server.getUpdateFolder()).thenReturn("");
        when(plugin.getServer()).thenReturn(server);
        when(config.serverName()).thenReturn("lobby");
    }

    @Test
    void anmeldungBenutztDenSeitDemStartGelerntenNamenUndStopptNachSync() {
        var anmeldung = new BridgeAnmeldung(plugin, kanal, config, planer, mutes, () -> null);
        anmeldung.starten();
        verify(kanal).sendeHello("lobby");
        var versuche = ArgumentCaptor.forClass(Runnable.class);
        verify(planer, times(3)).spaeterAsync(versuche.capture(), anyLong());
        when(config.serverName()).thenReturn("survival");
        versuche.getAllValues().getFirst().run();
        mutes.ersetzeAlle(java.util.List.of());
        versuche.getAllValues().getLast().run();
        verify(kanal).sendeHello("survival");
    }

    @Test
    void joinVersucheEndenErstNachBestaetigungOhneOffenenVollabgleich() {
        var anmeldung = new BridgeAnmeldung(plugin, kanal, config, planer, mutes, () -> null);
        anmeldung.beiJoin(mock(PlayerJoinEvent.class));
        var versuche = ArgumentCaptor.forClass(Runnable.class);
        verify(planer, times(3)).spaeterAsync(versuche.capture(), anyLong());
        versuche.getAllValues().getFirst().run();
        when(kanal.letzteProxyBestaetigungMillis()).thenReturn(1L);
        versuche.getAllValues().get(1).run();
        verify(kanal).sendeHello("lobby");
        when(kanal.vollSyncNoetig()).thenReturn(true);
        versuche.getAllValues().getLast().run();
        verify(kanal, times(2)).sendeHello("lobby");
    }

    @Test
    void fehlerBeiUpdatePruefungVerhindertKeinenProxyKontakt() {
        var empfaenger = mock(JarEmpfaenger.class);
        doThrow(new IllegalStateException()).when(empfaenger).pruefeVormerkung();
        var anmeldung = new BridgeAnmeldung(plugin, kanal, config, planer, mutes, () -> empfaenger);
        anmeldung.starten();
        var intervall = ArgumentCaptor.forClass(Runnable.class);
        verify(planer).intervallAsync(intervall.capture(), anyLong(), anyLong());
        intervall.getValue().run();
        verify(kanal, times(2)).sendeHello("lobby");
    }

    @Test
    void startOhneChatfilterRegistriertAlleDeklariertenBefehleUndStrafpruefung(@TempDir Path ordner) throws Exception {
        var bridge = mock(PunishBridge.class, CALLS_REAL_METHODS);
        doReturn(server).when(bridge).getServer();
        doReturn(ordner.toFile()).when(bridge).getDataFolder();
        try (var datei = getClass().getResourceAsStream("/plugin.yml")) {
            assertNotNull(datei, "plugin.yml fehlt");
            var beschreibung = new PluginDescriptionFile(datei);
            doReturn(beschreibung).when(bridge).getDescription();
            doReturn(beschreibung).when(bridge).getPluginMeta();
        }
        var befehle = new HashMap<String, PluginCommand>();
        var rechte = new HashMap<String, String>();
        for (var befehl : PluginCommandYamlParser.parse(bridge)) {
            befehle.put(befehl.getName(), (PluginCommand) befehl);
            rechte.put(befehl.getName(), befehl.getPermission());
        }
        doAnswer(aufruf -> befehle.get(aufruf.getArgument(0, String.class))).when(bridge).getCommand(anyString());
        try (var io = mockConstruction(IoExecutor.class);
             var auftraege = mockConstruction(BukkitAuftragsPlaner.class);
             var einstellungen = mockConstruction(BridgeKonfiguration.class, (cfg, kontext) ->
                     when(cfg.serverName()).thenReturn("lobby"));
             var chat = mockConstruction(ChatfilterKonfiguration.class, (cfg, kontext) ->
                     when(cfg.hatLadeFehler()).thenReturn(true));
             var kanaele = mockConstruction(KanalClient.class)) {
            bridge.onEnable();
            verify(manager, never()).disablePlugin(bridge);
            verify(einstellungen.constructed().getFirst()).laden();
            verify(chat.constructed().getFirst()).laden();
            verify(auftraege.constructed().getFirst()).intervallAsync(any(), eq(2400L), eq(2400L));
            assertEquals(1, io.constructed().size());
            verify(manager).registerEvents(isA(BridgeEnforcementListener.class), eq(bridge));
            verify(kanaele.constructed().getFirst()).sendeHello("lobby");
            assertFalse(befehle.isEmpty());
            var listener = ArgumentCaptor.forClass(BridgeBefehle.class);
            verify(manager).registerEvents(listener.capture(), eq(bridge));
            pruefeBefehlsliste(listener.getValue(), befehle);
            for (var befehl : befehle.values()) {
                String name = befehl.getName();
                var ausfuehrung = befehl.getExecutor();
                assertSame(ausfuehrung, befehl.getTabCompleter(), name);
                if (name.equals("punish-diagnostics")) {
                    assertInstanceOf(BridgeDiagnosticsBefehl.class, ausfuehrung);
                } else {
                    var tunnel = assertInstanceOf(TunnelVorschlag.class, ausfuehrung, name);
                    assertEquals(name, tunnel.zielBefehl());
                    assertEquals(rechte.get(name), tunnel.recht(), name);
                }
            }
        }
    }

    private void pruefeBefehlsliste(BridgeBefehle listener, java.util.Map<String, PluginCommand> befehle) {
        var spieler = mock(Player.class);
        when(spieler.hasPermission("punish.own")).thenReturn(true);
        var namen = new ArrayList<String>();
        for (var befehl : befehle.values()) {
            var labels = new ArrayList<>(befehl.getAliases());
            labels.add(befehl.getName());
            for (String label : labels) {
                for (String name : List.of(label, "punishsystembridge:" + label)) {
                    when(server.getPluginCommand(name)).thenReturn(befehl);
                    namen.add(name);
                }
            }
        }
        var fremd = mock(PluginCommand.class);
        when(fremd.getPlugin()).thenReturn(plugin);
        when(fremd.getExecutor()).thenReturn(befehle.get("punish").getExecutor());
        when(server.getPluginCommand("fremd:ps")).thenReturn(fremd);
        namen.addAll(List.of("fremd:ps", "minecraft:help"));
        var sichtbar = new ArrayList<>(namen);
        listener.filtereBukkitBefehle(new PlayerCommandSendEvent(spieler, sichtbar));
        assertTrue(sichtbar.containsAll(List.of("punish-status", "punish-history", "fremd:ps", "minecraft:help")));
        for (String name : List.of("punish", "ps", "punish-gui", "psgui", "punish-dossier", "psdossier",
                "pscheck", "punish-diagnostics", "psdiagnostics", "ban")) {
            assertFalse(sichtbar.contains(name), name);
            assertFalse(sichtbar.contains("punishsystembridge:" + name), name);
        }
        when(spieler.hasPermission("punish.gui")).thenReturn(true);
        when(spieler.hasPermission("punish.diagnostics")).thenReturn(true);
        listener.filtereBukkitBefehle(new PlayerCommandSendEvent(spieler, namen));
        assertTrue(namen.containsAll(List.of("ps", "psgui", "psdossier", "psdiagnostics")));
        assertFalse(namen.contains("ban"));
    }

    @Test
    void unlesbareKonfigurationDeaktiviertDieBridgeVorKanalstart(@TempDir Path ordner) {
        var bridge = mock(PunishBridge.class, CALLS_REAL_METHODS);
        doReturn(server).when(bridge).getServer();
        doReturn(ordner.toFile()).when(bridge).getDataFolder();
        try (var einstellungen = mockConstruction(BridgeKonfiguration.class, (cfg, kontext) ->
                     doThrow(new IllegalStateException()).when(cfg).laden());
             var kanaele = mockConstruction(KanalClient.class)) {
            bridge.onEnable();
            verify(einstellungen.constructed().getFirst()).laden();
            verify(manager).disablePlugin(bridge);
            assertTrue(kanaele.constructed().isEmpty());
        }
    }
}
