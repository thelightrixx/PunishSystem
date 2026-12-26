package de.lightrixx.punish.bridge.gui;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GuiBetaTest {

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void verspaeteterKatalogErsetztNurDasUrspruenglicheInventar(boolean nochDasselbeInventar) {
        var plugin = mock(Plugin.class);
        var scheduler = mock(BukkitScheduler.class);
        var spieler = mock(Player.class);
        var uuid = java.util.UUID.randomUUID();
        when(spieler.getUniqueId()).thenReturn(uuid);
        var ansicht = mock(InventoryView.class);
        var urspruenglich = mock(Inventory.class);
        var frisch = mock(Inventory.class);
        var inzwischen = mock(Inventory.class);
        when(urspruenglich.getHolder()).thenReturn(new GuiMenues.GuiHolder(GuiMenues.Menue.GRUND));
        when(inzwischen.getHolder()).thenReturn(new GuiMenues.GuiHolder(GuiMenues.Menue.GRUND));
        var offen = new java.util.concurrent.atomic.AtomicReference<>(urspruenglich);
        when(ansicht.getTopInventory()).thenAnswer(aufruf -> offen.get());
        when(spieler.getOpenInventory()).thenReturn(ansicht);
        var daten = mock(GuiDatenDienst.class);
        var katalog = new GuiDatenDienst.Katalog(java.util.List.of("Ban-Grund"), java.util.List.of(),
                java.util.List.of(), java.util.List.of());
        when(daten.katalogLokal("ban")).thenReturn(katalog);
        when(daten.katalogWennFrisch("ban")).thenReturn(null, katalog);
        try (var bukkit = mockStatic(Bukkit.class); var menues = mockStatic(GuiMenues.class)) {
            bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
            bukkit.when(() -> Bukkit.getPlayer(uuid)).thenReturn(spieler);
            menues.when(() -> GuiMenues.grund(katalog.gruende(), katalog.vorlagen(), 1, true))
                    .thenReturn(urspruenglich);
            menues.when(() -> GuiMenues.grund(katalog.gruende(), katalog.vorlagen(), 1, false))
                    .thenReturn(frisch);
            var manager = new GuiManager(plugin, mock(de.lightrixx.punish.bridge.KanalClient.class),
                    mock(de.lightrixx.punish.bridge.BridgeKonfiguration.class), daten);
            manager.sitzung(spieler).aktion(GuiSitzung.Aktion.BAN);
            manager.oeffneGrund(spieler);
            var async = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTaskAsynchronously(eq(plugin), async.capture());
            if (!nochDasselbeInventar) {
                manager.sitzung(spieler).aktion(GuiSitzung.Aktion.MUTE);
                offen.set(inzwischen);
            }
            async.getValue().run();
            var haupt = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTask(eq(plugin), haupt.capture());
            clearInvocations(spieler);

            haupt.getValue().run();

            verify(spieler, times(nochDasselbeInventar ? 1 : 0)).openInventory(frisch);
        }
    }

    @Test
    void hauptTitel_ohneBetaMarker() {
        String text = MiniMessage.miniMessage().serialize(GuiMenues.titel(GuiMenues.HAUPT_TITEL + "  •  mute Max"));
        assertTrue(text.contains("Menü"), "GUI-Titel fehlt: " + text);
        assertFalse(text.contains("Beta"), "GUI-Titel als Beta markiert: " + text);
    }

    @Test
    void altsLore_weistAufHeuristikHin() {
        assertFalse(GuiMenues.ALTS_HINWEIS.contains("Beta"), "Alts-Lore als Beta markiert: " + GuiMenues.ALTS_HINWEIS);
        String text = MiniMessage.miniMessage().serialize(GuiMenues.name(GuiMenues.ALTS_HINWEIS));
        assertTrue(text.contains("IP-Heuristik, kein Beweis"), "Alts-Lore ohne Heuristik-Hinweis: " + text);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void klickLaeuftErstImNaechstenTickUndNurImSelbenInventar(boolean inventarNochOffen) {
        var plugin = mock(Plugin.class);
        var scheduler = mock(BukkitScheduler.class);
        var spieler = mock(Player.class);
        var ansicht = mock(InventoryView.class);
        var inventar = mock(Inventory.class);
        var holder = new GuiMenues.GuiHolder(GuiMenues.Menue.BESTAETIGEN);
        var event = mock(InventoryClickEvent.class);
        when(event.getView()).thenReturn(ansicht);
        when(ansicht.getTopInventory()).thenReturn(inventar);
        when(inventar.getHolder()).thenReturn(holder);
        when(event.getClickedInventory()).thenReturn(inventar);
        when(event.getWhoClicked()).thenReturn(spieler);
        when(event.getSlot()).thenReturn(15);
        when(spieler.isOnline()).thenReturn(true);
        when(spieler.getOpenInventory()).thenReturn(ansicht);

        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
            var manager = spy(new GuiManager(plugin, mock(de.lightrixx.punish.bridge.KanalClient.class),
                    mock(de.lightrixx.punish.bridge.BridgeKonfiguration.class), mock(GuiDatenDienst.class)));
            doReturn(true).when(manager).klick(spieler, holder, 15);

            new GuiListener(manager).beiKlick(event);

            verify(event).setCancelled(true);
            verify(manager, never()).klick(spieler, holder, 15);
            var aufgabe = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTask(eq(plugin), aufgabe.capture());
            if (!inventarNochOffen) {
                when(ansicht.getTopInventory()).thenReturn(mock(Inventory.class));
            }
            aufgabe.getValue().run();
            verify(manager, times(inventarNochOffen ? 1 : 0)).klick(spieler, holder, 15);
        }
    }
}
