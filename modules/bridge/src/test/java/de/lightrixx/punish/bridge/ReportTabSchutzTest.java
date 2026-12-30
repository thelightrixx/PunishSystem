package de.lightrixx.punish.bridge;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ReportTabSchutzTest {

    private static Player spieler(boolean op, boolean ignore) {
        Player spieler = mock(Player.class);
        when(spieler.isOp()).thenReturn(op);
        when(spieler.hasPermission("punish.ignore.*")).thenReturn(ignore);
        when(spieler.hasPermission(org.mockito.ArgumentMatchers.startsWith("punish.ignore.")))
                .thenReturn(ignore);
        return spieler;
    }

    @Test
    void opNichtGeschuetzt() {
        assertFalse(SpielerVorschlaege.istGeschuetzt(spieler(true, false)),
                "OPs sind keine Schutzquelle; nur punish.ignore zählt");
    }

    @Test
    void ignoreGeschuetzt() {
        assertTrue(SpielerVorschlaege.istGeschuetzt(spieler(false, true)));
    }

    @Test
    void normalNichtGeschuetzt() {
        assertFalse(SpielerVorschlaege.istGeschuetzt(spieler(false, false)),
                "Normale Spieler bleiben im /report-Tab sichtbar");
    }

    @Test
    void fehlerBeiDerRechtepruefungBlendetZielInReportUndGuiAus() {
        var sender = spieler(false, false);
        when(sender.getName()).thenReturn("Team");
        when(sender.hasPermission("punish.gui")).thenReturn(true);
        var ziel = spieler(false, false);
        when(ziel.getName()).thenReturn("Ziel");
        when(ziel.hasPermission("punish.ignore.ban")).thenThrow(new IllegalStateException("Testfehler"));
        var sichtbar = spieler(false, false);
        when(sichtbar.getName()).thenReturn("Sichtbar");
        var report = new ReportWeiterleitung(mock(KanalClient.class), "report");
        var gui = new de.lightrixx.punish.bridge.gui.PunishGuiCommand(
                mock(de.lightrixx.punish.bridge.gui.GuiManager.class));
        try (var bukkit = org.mockito.Mockito.mockStatic(org.bukkit.Bukkit.class)) {
            bukkit.when(org.bukkit.Bukkit::getOnlinePlayers).thenReturn(java.util.List.of(sender, ziel, sichtbar));
            for (TunnelVorschlag befehl : java.util.List.of(report, gui)) {
                org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of("Sichtbar"),
                        befehl.vorschlaege(sender, new String[]{""}));
            }
        }
    }

    @Test
    void nullGeschuetzt() {
        assertTrue(SpielerVorschlaege.istGeschuetzt(null));
    }
}
