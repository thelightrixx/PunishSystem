package de.lightrixx.punish.command;

import de.lightrixx.punish.core.AuftragsPlaner;
import de.lightrixx.punish.core.BefehlsSender;
import de.lightrixx.punish.core.Konfiguration;
import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.core.SpielerVerzeichnis;
import de.lightrixx.punish.model.CachedPlayer;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.model.WarnRecord;
import de.lightrixx.punish.service.BanService;
import de.lightrixx.punish.service.IpBanService;
import de.lightrixx.punish.service.IpMuteService;
import de.lightrixx.punish.service.IpTimeoutService;
import de.lightrixx.punish.service.MessageService;
import de.lightrixx.punish.service.MuteService;
import de.lightrixx.punish.service.NoteService;
import de.lightrixx.punish.service.ProtectionService;
import de.lightrixx.punish.service.TimeoutService;
import de.lightrixx.punish.service.VerstossService;
import de.lightrixx.punish.service.WarnService;
import de.lightrixx.punish.storage.PlayerCache;
import de.lightrixx.punish.util.TimeParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PunishEditWarnFelderTest {

    private final UUID ziel = UUID.randomUUID();
    private final MessageService messages = mock(MessageService.class);
    private final WarnService warns = mock(WarnService.class);
    private final ProtectionService schutz = mock(ProtectionService.class);
    private PunishEditCommand befehl;

    @BeforeEach
    void aufbauen() {
        Konfiguration config = mock(Konfiguration.class);
        when(config.standardScope()).thenReturn(ServerScope.global());
        when(config.bekannteServer()).thenReturn(List.of("lobby"));
        when(config.serverName()).thenReturn("lobby");

        PlayerCache cache = mock(PlayerCache.class);
        when(cache.findenNachName("Ziel")).thenReturn(Optional.of(
                new CachedPlayer(ziel, "Ziel", "192.0.2.1", System.currentTimeMillis())));
        when(cache.istFrischeNamensZuordnung("Ziel")).thenReturn(true);

        SpielerVerzeichnis verzeichnis = mock(SpielerVerzeichnis.class);
        when(verzeichnis.onlineSpielerNachName(anyString())).thenReturn(Optional.empty());
        when(verzeichnis.onlineSpieler()).thenReturn(List.of());

        when(schutz.istSelbstbestrafung(any(BefehlsSender.class), any(UUID.class))).thenReturn(false);
        when(schutz.pruefeSchutzSofort(eq(ziel), any())).thenReturn(
                Optional.of(ProtectionService.SchutzErgebnis.NICHT_GESCHUETZT));

        when(warns.findeWarns(ziel)).thenReturn(List.of(
                new WarnRecord(1, "Ziel", "Alt", "Mod", 1000L)));

        befehl = new PunishEditCommand(messages, config, schutz, cache,
                mock(VerstossService.class), warns, mock(NoteService.class),
                mock(BanService.class), mock(MuteService.class), mock(TimeoutService.class),
                mock(IpBanService.class), mock(IpMuteService.class), mock(IpTimeoutService.class),
                new TimeParser(), mock(AuftragsPlaner.class), verzeichnis);
    }

    private BefehlsSender sender() {
        BefehlsSender sender = mock(BefehlsSender.class);
        when(sender.hatRecht(anyString())).thenReturn(true);
        when(sender.istSpieler()).thenReturn(false);
        when(sender.name()).thenReturn("Mod");
        return sender;
    }

    @Test
    void ungueltigesDauerfeldWirdGemeldetStattDenGrundZuAendern() {
        befehl.ausfuehren(sender(), new String[]{"warn", "Ziel", "1", "dauer=irgendwann"});

        verify(messages).senden(any(), eq(MessageKeys.DAUER_UNGUELTIG));
        verify(warns, never()).bearbeiten(any(), anyString(), eq(1), anyString(), anyString(), anyBoolean());
    }

    @Test
    void grundMitFuehrendemZahlwortBleibtGrund() {
        when(warns.bearbeiten(eq(ziel), eq("Ziel"), eq(1), eq("2fa Verstoß"), eq("Mod"), eq(false)))
                .thenReturn(Optional.of(new WarnRecord(1, "Ziel", "2fa Verstoß", "Mod", 1000L)));

        befehl.ausfuehren(sender(), new String[]{"warn", "Ziel", "1", "2fa Verstoß"});

        verify(warns).bearbeiten(ziel, "Ziel", 1, "2fa Verstoß", "Mod", false);
        verify(messages, never()).senden(any(), eq(MessageKeys.DAUER_UNGUELTIG));
    }
}
