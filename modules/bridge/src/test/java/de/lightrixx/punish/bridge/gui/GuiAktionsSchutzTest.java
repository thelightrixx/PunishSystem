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
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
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
    void alteAktionszeileOhneRevisionWirdAuchMitKlickHinweisNichtAusgefuehrt(GuiMenues.Menue menue) {
        pruefeKlick(menue, "pardon Max --global", true);
    }

    @ParameterizedTest
    @ValueSource(strings = {"gleich", "neue Sitzung", "neuer Spieler", "Recht entzogen"})
    void eingabeErreichtNurDenUrspruenglichenDialogAufDemServerthread(String fall) {
        UUID uuid = UUID.randomUUID();
        var spieler = mock(Player.class);
        when(spieler.getUniqueId()).thenReturn(uuid);
        var plugin = mock(Plugin.class);
        var manager = spy(new GuiManager(plugin, mock(KanalClient.class),
                mock(BridgeKonfiguration.class), mock(GuiDatenDienst.class)));
        doNothing().when(manager).oeffneHaupt(any(Player.class));
        var entwurf = manager.sitzung(spieler);
        entwurf.grund("alt");
        var planer = mock(BukkitScheduler.class);
        var arbeit = new java.util.ArrayList<Runnable>();
        when(planer.runTask(eq(plugin), any(Runnable.class))).thenAnswer(aufruf -> {
            arbeit.add(aufruf.getArgument(1));
            return mock(org.bukkit.scheduler.BukkitTask.class);
        });
        GuiDatenDienst.setzeRechte(uuid, Set.of("punish.gui"));
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getScheduler).thenReturn(planer);
            Player online = "neuer Spieler".equals(fall) ? mock(Player.class) : spieler;
            bukkit.when(() -> Bukkit.getPlayer(uuid)).thenReturn(online);
            assertTrue(manager.klick(spieler, new GuiMenues.GuiHolder(GuiMenues.Menue.GRUND), 49));
            manager.inventarGeschlossen(spieler);
            assertTrue(manager.chatEingabe(spieler, "neu"));
            assertTrue(manager.chatEingabe(spieler, "zweite Nachricht"));
            assertEquals(1, arbeit.size());
            assertEquals("alt", entwurf.grund());
            if ("neue Sitzung".equals(fall)) {
                manager.sitzungSchliessen(uuid);
                manager.sitzung(spieler).grund("anderer Entwurf");
                GuiDatenDienst.setzeRechte(uuid, Set.of("punish.gui"));
            }
            if ("Recht entzogen".equals(fall)) {
                GuiDatenDienst.setzeRechte(uuid, Set.of());
            }
            arbeit.getFirst().run();
            assertEquals("gleich".equals(fall) ? "neu" : "alt", entwurf.grund());
            verify(manager, times("gleich".equals(fall) ? 1 : 0)).oeffneHaupt(spieler);
            if ("neue Sitzung".equals(fall)) {
                assertEquals("anderer Entwurf", manager.sitzung(spieler).grund());
            }
            assertFalse(manager.wartetAufEingabe(spieler));
        } finally {
            manager.sitzungSchliessen(uuid);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"reports", "reports info 42"})
    void reportAusDossierOeffnetDieAngeboteneAnsicht(String aktion) {
        pruefeKlick(GuiMenues.Menue.DOSSIER, aktion, true);
    }

    private void pruefeKlick(GuiMenues.Menue menue, String aktion, boolean mitAktion) {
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
                    menue == GuiMenues.Menue.REPORT_DETAIL && mitAktion ? "REPORT_AKTION" : "INFO",
                    "Meldung", details, aktion, "");
            var antwort = new Protokoll.GuiAntwort(1L, true, "", 1, 1, 1, List.of(zeile));
            int slot;
            if (menue == GuiMenues.Menue.REPORT_DETAIL) {
                GuiMenues.reportDetail(antwort, 1L);
                slot = mitAktion ? 11 : 4;
            } else {
                GuiMenues.liste(menue, "Meldungen", antwort);
                slot = 0;
            }

            manager.klick(spieler, (GuiMenues.GuiHolder) inventar.getHolder(), slot);

            if (menue == GuiMenues.Menue.DOSSIER) {
                if (aktion.equals("reports")) {
                    verify(manager).oeffneReports(spieler, 1);
                } else {
                    verify(manager).oeffneReportInfo(spieler, 42L);
                }
            }
        var holder = (GuiMenues.GuiHolder) inventar.getHolder();
        if (mitAktion) {
            org.junit.jupiter.api.Assertions.assertEquals(aktion, holder.aktionen().get(slot));
        }
        verify(kanal, never()).sendeBefehl(any(), anyString());
        verify(kanal, never()).frageGuiAn(any(), anyLong());
            verify(kanal, never()).sendeBefehl(eq(uuid), startsWith("ban Opfer"));
        } finally {
            manager.sitzungSchliessen(uuid);
        }
    }
}
