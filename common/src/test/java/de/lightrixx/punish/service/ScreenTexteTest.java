package de.lightrixx.punish.service;

import de.lightrixx.punish.core.Konfiguration;
import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.model.BanRecord;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ScreenTexteTest {
    @Test
    void alterAutoBannZeigtKeineErfundenenPunkteNachKonfigurationswechsel() {
        var config = mock(Konfiguration.class);
        when(config.screen(MessageKeys.SCREEN_BANN_AUTO))
                .thenReturn("%spieler% %punkte%/%max% (%anzahl%) [%scope%]");
        when(config.verstoesseMaxPunkte()).thenReturn(27);
        when(config.bannUnbanAntragLink()).thenReturn("https://example.com/antrag");
        when(config.bannUnbanAntragText()).thenReturn("Eigener Antragstext");
        var bann = new BanRecord(UUID.randomUUID(), "Spieler", "Grund", "System", 1000, 100000L, true);

        String text = MiniMessage.miniMessage().serialize(ScreenTexte.baueBannScreen(bann, 2000, config));

        assertTrue(text.contains("Spieler unbekannt/unbekannt (unbekannt) [global]"), text);
        assertTrue(text.contains("https://example.com/antrag") && text.contains("Eigener Antragstext"), text);
        String mitAusloesepunkten = MiniMessage.miniMessage().serialize(
                ScreenTexte.baueBannScreen(bann, 2000, config, 7, 6));
        assertTrue(mitAusloesepunkten.contains("Spieler 7/6 (7) [global]"), mitAusloesepunkten);
        assertTrue(mitAusloesepunkten.contains("https://example.com/antrag"), mitAusloesepunkten);
        var helper = new BanKickHelper(mock(de.lightrixx.punish.core.AuftragsPlaner.class), config,
                mock(ProtectionService.class), mock(de.lightrixx.punish.core.SpielerVerzeichnis.class));
        String direkt = MiniMessage.miniMessage().serialize(helper.baueScreen(MessageKeys.SCREEN_BANN_AUTO,
                java.util.Map.of("spieler", "Spieler", "punkte", "7", "anzahl", "7", "max", "6", "scope", "global")));
        org.junit.jupiter.api.Assertions.assertEquals(mitAusloesepunkten, direkt);
    }
}
