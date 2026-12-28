package de.lightrixx.punish.bridge.gui;

import de.lightrixx.punish.bridge.BridgeKonfiguration;
import de.lightrixx.punish.bridge.KanalClient;
import de.lightrixx.punish.command.ScopeParser;
import de.lightrixx.punish.model.ServerScope;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GuiScopeTest {

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"--alter-server", "--server=server"})
    void verschwundenerServerDarfDieAuswahlNichtAufGlobalErweitern(String flag) {
        var spieler = mock(Player.class);
        when(spieler.getUniqueId()).thenReturn(UUID.randomUUID());
        var ansicht = mock(InventoryView.class);
        var inventar = mock(Inventory.class);
        var auswahl = mock(ItemStack.class);
        var meta = mock(ItemMeta.class);
        when(meta.displayName()).thenReturn(Component.text(flag));
        when(auswahl.getItemMeta()).thenReturn(meta);
        when(inventar.getItem(12)).thenReturn(auswahl);
        when(inventar.getHolder()).thenReturn(new GuiMenues.GuiHolder(
                GuiMenues.Menue.SCOPE, java.util.Map.of(12, flag)));
        when(ansicht.getTopInventory()).thenReturn(inventar);
        when(spieler.getOpenInventory()).thenReturn(ansicht);
        var daten = mock(GuiDatenDienst.class);
        when(daten.katalogWennFrisch("")).thenReturn(new GuiDatenDienst.Katalog(
                List.of(), List.of(), List.of("lobby"), List.of()));
        var manager = spy(new GuiManager(mock(Plugin.class), mock(KanalClient.class),
                mock(BridgeKonfiguration.class), daten));
        doNothing().when(manager).oeffneBestaetigen(spieler);
        doNothing().when(manager).oeffneScope(spieler);
        manager.sitzung(spieler).scope("--lobby");

        manager.klick(spieler, new GuiMenues.GuiHolder(GuiMenues.Menue.SCOPE), 12);

        assertEquals("--lobby", manager.sitzung(spieler).scope());
        verify(manager, never()).oeffneBestaetigen(spieler);
        verify(manager).oeffneScope(spieler);
    }

    @ParameterizedTest
    @EnumSource(value = GuiSitzung.Aktion.class, names = {"KICK", "WARN", "NOTE"})
    void aktionOhneScopeFuehrtDirektZurBestaetigung(GuiSitzung.Aktion aktion) {
        var spieler = mock(Player.class);
        UUID uuid = UUID.randomUUID();
        when(spieler.getUniqueId()).thenReturn(uuid);
        var ansicht = mock(InventoryView.class);
        var inventar = mock(Inventory.class);
        var auswahl = mock(ItemStack.class);
        var meta = mock(ItemMeta.class);
        when(meta.displayName()).thenReturn(Component.text("Anderer Anzeigetext"));
        when(auswahl.getItemMeta()).thenReturn(meta);
        when(inventar.getItem(0)).thenReturn(auswahl);
        when(inventar.getHolder()).thenReturn(new GuiMenues.GuiHolder(
                GuiMenues.Menue.GRUND, java.util.Map.of(0, "Spam")));
        when(ansicht.getTopInventory()).thenReturn(inventar);
        when(spieler.getOpenInventory()).thenReturn(ansicht);
        var manager = spy(new GuiManager(mock(Plugin.class), mock(KanalClient.class),
                mock(BridgeKonfiguration.class), mock(GuiDatenDienst.class)));
        doNothing().when(manager).oeffneBestaetigen(spieler);
        doNothing().when(manager).oeffneScope(spieler);
        var sitzung = manager.sitzung(spieler);
        sitzung.ziel("Max");
        sitzung.aktion(aktion);

        manager.klick(spieler, new GuiMenues.GuiHolder(GuiMenues.Menue.GRUND), 0);

        assertEquals("Spam", sitzung.grund());
        verify(manager).oeffneBestaetigen(spieler);
        verify(manager, never()).oeffneScope(spieler);
    }

    @Test
    void serverMitNamenServerLiefertEinGueltigesBefehlsFlag() {
        var inventar = mock(Inventory.class);
        var titel = new AtomicReference<String>();
        try (var bukkit = mockStatic(Bukkit.class); var menues = mockStatic(GuiMenues.class, CALLS_REAL_METHODS)) {
            bukkit.when(() -> Bukkit.createInventory(any(GuiMenues.GuiHolder.class), eq(27), any(Component.class)))
                    .thenReturn(inventar);
            menues.when(() -> GuiMenues.item(any(Material.class), anyString(), anyList())).thenAnswer(aufruf -> {
                if (aufruf.getArgument(0) == Material.COMPASS) { titel.set(aufruf.getArgument(1)); }
                return mock(ItemStack.class);
            });

            GuiMenues.scope(List.of("server"));
        }
        assertNotNull(titel.get());
        String flag = PlainTextComponentSerializer.plainText()
                .serialize(MiniMessage.miniMessage().deserialize(titel.get()));
        var geparst = ScopeParser.parsen(new String[]{"Ziel", "5m", "Grund", flag},
                ServerScope.global(), List.of("server"));
        assertEquals("", geparst.ungueltigesFlag());
        assertEquals(ServerScope.server("server"), geparst.scope());
    }
}
