package de.lightrixx.punish.velocity;

import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import de.lightrixx.punish.core.AuftragsPlaner;
import de.lightrixx.punish.model.BanRecord;
import de.lightrixx.punish.model.MuteRecord;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.model.TimeoutRecord;
import de.lightrixx.punish.service.AutoBannService;
import de.lightrixx.punish.service.BanService;
import de.lightrixx.punish.service.IpBanService;
import de.lightrixx.punish.service.MessageService;
import de.lightrixx.punish.service.MuteService;
import de.lightrixx.punish.service.TimeoutService;
import de.lightrixx.punish.storage.BanRepository;
import de.lightrixx.punish.storage.PlayerCache;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.Logger;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class VorabMigrationFehlerTest {

    @ParameterizedTest
    @CsvSource({"ban,true", "ban,false", "mute,true", "mute,false", "timeout,true", "timeout,false"})
    void fehlgeschlageneMigrationBeachtetDieLoginFehlerregel(String typ, boolean failClosed) {
        UUID uuid = UUID.randomUUID();
        UUID vorabUuid = UUID.nameUUIDFromBytes("OfflinePlayer:Steve".getBytes(StandardCharsets.UTF_8));
        var spieler = mock(Player.class);
        when(spieler.getUniqueId()).thenReturn(uuid);
        when(spieler.getUsername()).thenReturn("Steve");
        when(spieler.getRemoteAddress()).thenReturn(new InetSocketAddress("192.0.2.1", 12345));
        var config = mock(VelocityKonfiguration.class);
        when(config.schutzFailClosed()).thenReturn(failClosed);
        var bans = mock(BanService.class);
        var mutes = mock(MuteService.class);
        var timeouts = mock(TimeoutService.class);
        var fehler = new IllegalStateException("Schreibbestätigung fehlgeschlagen");
        switch (typ) {
            case "ban" -> {
                when(bans.findeVorabBannNachName("Steve", uuid)).thenReturn(Optional.of(new BanRecord(
                        vorabUuid, "Steve", "Vorab", "Team", 1L, null, false, ServerScope.global())));
                when(bans.migriereVorabBann(vorabUuid, uuid, "Steve")).thenThrow(fehler);
            }
            case "mute" -> {
                when(mutes.findeVorabMuteNachName("Steve", uuid)).thenReturn(Optional.of(new MuteRecord(
                        vorabUuid, "Steve", "Vorab", "Team", 1L, Long.MAX_VALUE, ServerScope.global())));
                when(mutes.migriereVorabMute(vorabUuid, uuid, "Steve")).thenThrow(fehler);
            }
            case "timeout" -> {
                when(timeouts.findeVorabTimeoutNachName("Steve", uuid)).thenReturn(Optional.of(new TimeoutRecord(
                        vorabUuid, "Steve", "Vorab", "Team", 1L, Long.MAX_VALUE, ServerScope.global())));
                when(timeouts.migriereVorabTimeout(vorabUuid, uuid, "Steve")).thenThrow(fehler);
            }
            default -> throw new AssertionError(typ);
        }
        var listener = new StrafListener(mock(ProxyServer.class), mock(Logger.class), mock(PlayerCache.class),
                bans, mock(IpBanService.class), timeouts, mutes, mock(AutoBannService.class), config,
                mock(MessageService.class), mock(AuftragsPlaner.class), mock(BanRepository.class), mock(BrueckenKanal.class));
        var event = new LoginEvent(spieler);

        listener.onLogin(event);

        assertEquals(!failClosed, event.getResult().isAllowed(), "Speicherfehler bei " + typ);
    }
}
