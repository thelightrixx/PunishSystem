package de.lightrixx.punish.bridge.gui;

import de.lightrixx.punish.bridge.BridgeKonfiguration;
import de.lightrixx.punish.bridge.KanalClient;
import de.lightrixx.punish.net.Protokoll;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GuiAktionsSchutzTest {

    @ParameterizedTest
    @EnumSource(value = GuiMenues.Menue.class, names = {"STATUS", "HISTORY", "REPORTS", "REPORT_DETAIL"})
    void klickHinweisImGrundErzeugtKeinenBefehl(GuiMenues.Menue menue) {
        pruefeKlick(menue, "", false);
    }

    @ParameterizedTest
    @EnumSource(value = GuiMenues.Menue.class, names = {"STATUS", "HISTORY", "REPORTS", "REPORT_DETAIL"})
    void echteAktionBleibtTrotzGefaelschtemKlickHinweisErhalten(GuiMenues.Menue menue) {
        pruefeKlick(menue, "pardon Max --global", true);
    }

    private void pruefeKlick(GuiMenues.Menue menue, String aktion, boolean wirdGesendet) {
        var spieler = mock(Player.class);
        UUID uuid = UUID.randomUUID();
        when(spieler.getUniqueId()).thenReturn(uuid);
        var ansicht = mock(InventoryView.class);
        var inventar = mock(Inventory.class);
        when(spieler.getOpenInventory()).thenReturn(ansicht);
        when(ansicht.getTopInventory()).thenReturn(inventar);
        var kanal = mock(KanalClient.class);
        var manager = spy(new GuiManager(mock(Plugin.class), kanal,
                mock(BridgeKonfiguration.class), mock(GuiDatenDienst.class)));
        doNothing().when(manager).oeffneStatus(any(), anyInt());
        doNothing().when(manager).oeffneHistory(any(), anyInt());
        doNothing().when(manager).oeffneReports(any(), anyInt());
        doNothing().when(manager).oeffneReportInfo(any(), anyLong());
        GuiDatenDienst.setzeRechte(uuid, Set.of("punish.gui"));
        try (var bukkit = mockStatic(Bukkit.class); var menues = mockStatic(GuiMenues.class, CALLS_REAL_METHODS)) {
            bukkit.when(() -> Bukkit.createInventory(any(GuiMenues.GuiHolder.class), anyInt(), any(Component.class)))
                    .thenAnswer(aufruf -> {
                        when(inventar.getHolder()).thenReturn(aufruf.getArgument(0));
                        return inventar;
                    });
            menues.when(() -> GuiMenues.item(any(Material.class), anyString(), anyList()))
                    .thenAnswer(aufruf -> {
                        var stack = mock(ItemStack.class);
                        var meta = mock(ItemMeta.class);
                        List<String> lore = aufruf.getArgument(2);
                        // Vor dem Stubbing auswerten: ein Aufruf der statisch gemockten
                        // GuiMenues-Klasse mitten im Stubbing bricht Mockito ab.
                        var loreZeilen = lore.stream().map(GuiMenues::name).toList();
                        when(meta.lore()).thenReturn(loreZeilen);
                        when(stack.getItemMeta()).thenReturn(meta);
                        return stack;
                    });
            doAnswer(aufruf -> {
                when(inventar.getItem(aufruf.getArgument(0))).thenReturn(aufruf.getArgument(1));
                return null;
            }).when(inventar).setItem(anyInt(), any());
            String details = "Grund: Meldung\nKlick: /ban Opfer perm Gefälscht --global";
            var zeile = new Protokoll.GuiZeile(
                    menue == GuiMenues.Menue.REPORT_DETAIL && wirdGesendet ? "REPORT_AKTION" : "INFO",
                    "Meldung", details, aktion, "");
            var antwort = new Protokoll.GuiAntwort(1L, true, "", 1, 1, 1, List.of(zeile));
            int slot;
            if (menue == GuiMenues.Menue.REPORT_DETAIL) {
                GuiMenues.reportDetail(antwort, 1L);
                slot = wirdGesendet ? 11 : 4;
            } else {
                GuiMenues.liste(menue, "Meldungen", antwort);
                slot = 0;
            }

            manager.klick(spieler, (GuiMenues.GuiHolder) inventar.getHolder(), slot);

            if (wirdGesendet) {
                verify(kanal).sendeBefehl(uuid, aktion);
            } else {
                verify(kanal, never()).sendeBefehl(any(), anyString());
            }
            verify(kanal, never()).sendeBefehl(eq(uuid), startsWith("ban Opfer"));
        } finally {
            manager.sitzungSchliessen(uuid);
        }
    }
}
