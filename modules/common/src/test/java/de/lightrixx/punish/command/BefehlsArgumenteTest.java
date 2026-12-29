package de.lightrixx.punish.command;

import de.lightrixx.punish.core.AuftragsPlaner;
import de.lightrixx.punish.core.BefehlsSender;
import de.lightrixx.punish.core.Konfiguration;
import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.core.SpielerVerzeichnis;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.service.BanService;
import de.lightrixx.punish.service.IpBanService;
import de.lightrixx.punish.service.MessageService;
import de.lightrixx.punish.service.MuteService;
import de.lightrixx.punish.service.ProtectionService;
import de.lightrixx.punish.service.TimeoutService;
import de.lightrixx.punish.service.WarnService;
import de.lightrixx.punish.storage.IpBanRepository;
import de.lightrixx.punish.storage.PlayerCache;
import de.lightrixx.punish.util.TimeParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BefehlsArgumenteTest {
    private final MessageService texte = mock(MessageService.class);
    private final Konfiguration config = mock(Konfiguration.class);
    private final ProtectionService schutz = mock(ProtectionService.class);
    private final PlayerCache cache = mock(PlayerCache.class);
    private final AuftragsPlaner planer = mock(AuftragsPlaner.class);
    private final SpielerVerzeichnis spieler = mock(SpielerVerzeichnis.class);
    private final BefehlsSender sender = mock(BefehlsSender.class);

    @Test
    void fehlendesZielMeldetFehlerOhneIpBannAufzuheben() {
        when(config.standardScope()).thenReturn(ServerScope.global());
        var banns = mock(IpBanService.class);
        var befehl = new UnbanIpCommand(texte, config, schutz, cache, banns,
                mock(IpBanRepository.class), planer, spieler);

        befehl.ausfuehren(sender, new String[]{null, "--global"});

        verify(texte).senden(sender, MessageKeys.SPIELER_NICHT_GEFUNDEN, Map.of("spieler", ""));
        verifyNoInteractions(banns);
    }

    @Test
    void warnUnterscheidetUnbekanntenUnterbefehlVonFehlendemSpieler() {
        var warnungen = mock(WarnService.class);
        var warn = new WarnCommand(texte, config, schutz, cache, warnungen, planer, spieler);

        warn.ausfuehren(sender, new String[]{"Unbekannt", "Grund"});
        warn.ausfuehren(sender, new String[]{"add", "Unbekannt", "Grund"});

        verify(texte).senden(sender, MessageKeys.SYNTAX_WARN);
        verify(texte).senden(sender, MessageKeys.SPIELER_NICHT_GEFUNDEN, Map.of("spieler", "Unbekannt"));
        verifyNoInteractions(warnungen);
    }

    @Test
    void leereArgumentlisteHatKeineVorschlaegeUndConfirmBleibtAnZweiterStelle() {
        var zeit = mock(TimeParser.class);
        var ban = new BanAllCommand(texte, config, schutz, cache, mock(BanService.class), zeit, planer, spieler);
        var mute = new MuteAllCommand(texte, config, schutz, cache, mock(MuteService.class), zeit, planer, spieler);
        var timeout = new TimeoutAllCommand(texte, config, schutz, cache, mock(TimeoutService.class), zeit, planer, spieler);
        var warn = new WarnCommand(texte, config, schutz, cache, mock(WarnService.class), planer, spieler);
        for (var befehl : List.of(ban, mute, timeout, warn)) {
            assertTrue(befehl.vervollstaendigen(sender, new String[0]).isEmpty());
        }
        when(config.bestaetigungBanAll()).thenReturn(true);
        assertEquals(List.of("confirm"), ban.vervollstaendigen(sender, new String[]{"1h", "co"}));
    }
}
