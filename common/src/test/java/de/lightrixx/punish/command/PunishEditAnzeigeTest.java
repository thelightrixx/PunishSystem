package de.lightrixx.punish.command;

import de.lightrixx.punish.core.BefehlsSender;
import de.lightrixx.punish.core.Konfiguration;
import de.lightrixx.punish.core.Permissions;
import de.lightrixx.punish.core.SpielerVerzeichnis;
import de.lightrixx.punish.model.IpBanRecord;
import de.lightrixx.punish.model.ServerScope;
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
import de.lightrixx.punish.util.MiniMessageUtil;
import de.lightrixx.punish.util.TimeParser;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PunishEditAnzeigeTest {

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void zeigtIpUndEditVorschlagNurMitAltsRecht(boolean darfIpSehen) {
        String ip = "192.0.2.4";
        ServerScope scope = ServerScope.server("lobby");
        IpBanService ipBanService = mock(IpBanService.class);
        when(ipBanService.ipFinden(ip, scope)).thenReturn(Optional.of(
                new IpBanRecord(ip, "Grund", "Mod", System.currentTimeMillis(), null, scope)));
        MessageService nachrichten = mock(MessageService.class);
        when(nachrichten.mitPraefix(any(Component.class))).thenAnswer(aufruf -> aufruf.getArgument(0));
        Konfiguration config = mock(Konfiguration.class);
        when(config.bekannteServer()).thenReturn(List.of("lobby"));
        when(config.standardScope()).thenReturn(ServerScope.global());
        var dienste = new PunishEditCommand.Dienste(
                mock(VerstossService.class), mock(WarnService.class), mock(NoteService.class),
                mock(BanService.class), mock(MuteService.class), mock(TimeoutService.class),
                ipBanService, mock(IpMuteService.class), mock(IpTimeoutService.class));
        var befehl = new PunishEditCommand(nachrichten, config, mock(ProtectionService.class),
                mock(PlayerCache.class), new TimeParser(), null, mock(SpielerVerzeichnis.class), dienste);
        BefehlsSender sender = mock(BefehlsSender.class);
        when(sender.hatRecht(Permissions.PUNISH_BANIP.node())).thenReturn(true);
        when(sender.hatRecht(Permissions.PUNISH_ALTS.node())).thenReturn(darfIpSehen);

        befehl.ausfuehren(sender, new String[]{"show", "ipban", ip, "--server=lobby"});

        ArgumentCaptor<List<Component>> ausgabe = ArgumentCaptor.captor();
        verify(nachrichten).sendeBlock(eq(sender), ausgabe.capture());
        List<Component> zeilen = ausgabe.getValue();
        var mini = MiniMessageUtil.miniMessage();
        if (darfIpSehen) {
            assertTrue(mini.serialize(zeilen.getFirst()).contains(ip));
            assertEquals(ClickEvent.suggestCommand("/punish-edit ban-ip " + ip + " grund= " + scope.alsFlag()),
                    zeilen.getLast().clickEvent());
        } else {
            assertTrue(mini.serialize(zeilen.getFirst()).contains("192.0.…"));
            assertFalse(zeilen.stream().map(mini::serialize).anyMatch(zeile -> zeile.contains(ip)));
        }
    }
}
