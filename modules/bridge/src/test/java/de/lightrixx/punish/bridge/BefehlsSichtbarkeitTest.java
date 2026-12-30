package de.lightrixx.punish.bridge;

import de.lightrixx.punish.bridge.gui.GuiManager;
import de.lightrixx.punish.bridge.gui.PunishGuiCommand;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BefehlsSichtbarkeitTest {
    private final Player spieler = mock(Player.class);
    private final GuiManager gui = mock(GuiManager.class);
    private final KanalClient kanal = mock(KanalClient.class);
    private final BridgeBefehlWeiterleitung punish =
            new BridgeBefehlWeiterleitung(kanal, "punish", "punish.templates", true);

    BefehlsSichtbarkeitTest() {
        punish.zentrale = gui;
    }

    @Test
    void eigeneAuskunftErlaubtKeineFremdeAkte() {
        when(spieler.hasPermission("punish.own")).thenReturn(true);
        assertTrue(new BridgeBefehlWeiterleitung(kanal, "punish-status", "punish.status", true).darfSehen(spieler));
        assertTrue(new BridgeBefehlWeiterleitung(kanal, "punish-history", "punish.history", true).darfSehen(spieler));
        var check = new BridgeBefehlWeiterleitung(kanal, "pscheck", "punish.status", false);
        assertFalse(check.darfSehen(spieler));
        when(spieler.hasPermission("punish.status.server")).thenReturn(true);
        assertFalse(check.darfSehen(spieler));
        when(spieler.hasPermission("punish.status")).thenReturn(true);
        assertTrue(check.darfSehen(spieler));
    }

    @ParameterizedTest
    @ValueSource(strings = {"punish.gui", "punish.*", "punish.all"})
    void guiBefehlePruefenRechteAuchVorDemErstenOeffnenUndNachEntzug(String recht) {
        var ziel = mock(Player.class);
        when(ziel.getName()).thenReturn("Alex");
        var klassisch = new PunishGuiCommand(gui);
        var akte = new PunishGuiCommand(gui, true);
        var befehl = mock(Command.class);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(ziel));
            when(spieler.hasPermission(recht)).thenReturn(true);
            for (TunnelVorschlag tunnel : List.of(punish, klassisch, akte)) {
                assertTrue(tunnel.darfSehen(spieler));
                assertEquals(List.of("Alex"), tunnel.vorschlaege(spieler, new String[]{"A"}));
            }
            assertEquals(List.of("Alex"), klassisch.onTabComplete(spieler, befehl, "psgui", new String[]{""}));
            when(spieler.hasPermission(recht)).thenReturn(false);
            for (TunnelVorschlag tunnel : List.of(punish, klassisch, akte)) {
                assertFalse(tunnel.darfSehen(spieler));
                assertTrue(tunnel.vorschlaege(spieler, new String[]{""}).isEmpty());
                tunnel.fuehreAus(spieler, new String[]{"Alex"});
            }
            assertTrue(akte.onTabComplete(spieler, befehl, "psdossier", new String[]{""}).isEmpty());
            assertTrue(punish.onTabComplete(spieler, befehl, "ps", new String[]{""}).isEmpty());
            verifyNoInteractions(gui, kanal);
        }
    }

    @Test
    void guiAlleinErlaubtKeineVorlagenOderFlags() {
        when(spieler.hasPermission("punish.gui")).thenReturn(true);
        punish.fuehreAus(spieler, new String[]{"Alex"});
        verify(gui).zentrale(spieler, "Alex", false);
        assertTrue(punish.vorschlaege(spieler, new String[]{"--"}).isEmpty());
        assertTrue(punish.vorschlaege(spieler, new String[]{"Alex", "--"}).isEmpty());
        punish.fuehreAus(spieler, new String[]{"Alex", "Spam"});
        verifyNoInteractions(kanal);
    }

    @Test
    void dossierOeffnetWeiterhinDieAkteStattDesBaukastens() {
        when(spieler.hasPermission("punish.gui")).thenReturn(true);
        new PunishGuiCommand(gui, true).fuehreAus(spieler, new String[]{"Alex"});
        verify(gui).spielerakte(spieler, "Alex");
    }

    @Test
    void vorlagenBleibenOhneGuiVerfuegbar() {
        var id = UUID.randomUUID();
        when(spieler.getUniqueId()).thenReturn(id);
        when(spieler.hasPermission("punish.templates")).thenReturn(true);
        assertTrue(punish.darfSehen(spieler));
        assertFalse(new PunishGuiCommand(gui).darfSehen(spieler));
        assertFalse(new PunishGuiCommand(gui, true).darfSehen(spieler));
        punish.fuehreAus(spieler, new String[0]);
        verify(kanal).sendeBefehl(id, "punish");
        verifyNoInteractions(gui);
    }
}
