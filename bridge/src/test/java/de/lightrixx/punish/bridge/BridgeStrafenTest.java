package de.lightrixx.punish.bridge;

import de.lightrixx.punish.bridge.chatfilter.ChatfilterService;
import de.lightrixx.punish.chatfilter.FilterKanal;
import de.lightrixx.punish.chatfilter.FilterTreffer;
import de.lightrixx.punish.chatfilter.TrefferQuelle;
import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.storage.PlayerCache;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.*;

class BridgeStrafenTest {
    private final UUID uuid = UUID.randomUUID();
    private final Player spieler = mock(Player.class);
    private final BridgeKonfiguration config = mock(BridgeKonfiguration.class);
    private final MuteCache mutes = new MuteCache();
    private final BanCache bans = new BanCache();
    private final TimeoutCache timeouts = new TimeoutCache();
    private final FreezeCache freezes = new FreezeCache();
    private final ChatfilterService filter = mock(ChatfilterService.class);

    @BeforeEach
    void vorbereiten() {
        when(spieler.getUniqueId()).thenReturn(uuid);
        when(config.serverName()).thenReturn("lobby");
        when(config.praefix()).thenReturn("[Punish]");
        when(config.nachricht(anyString())).thenReturn("Gesperrt");
        when(config.muteBlockierteBefehle()).thenReturn(List.of("/msg", "/whisp*"));
        mutes.ersetzeAlle(List.of());
        bans.ersetzeAlle(List.of());
        timeouts.ersetzeAlle(List.of());
    }

    private BridgeEnforcementListener listener(MuteCache cache) {
        var listener = new BridgeEnforcementListener(cache, new IpMuteCache(), bans, timeouts, freezes,
                config, mock(KanalClient.class), MiniMessage.miniMessage(), mock(PlayerCache.class));
        listener.setChatfilter(filter);
        return listener;
    }

    @Test
    void loginRespektiertGeltungsbereichUndUnterscheidetBannVonTimeout() {
        var event = mock(AsyncPlayerPreLoginEvent.class);
        when(event.getUniqueId()).thenReturn(uuid);
        var listener = listener(mutes);
        bans.ersetzeAlle(List.of(new Protokoll.BanEintrag(uuid, "Steve", "Test", "Team", 1L,
                Long.MAX_VALUE, "survival")));
        listener.beiPreLogin(event);
        verify(event, never()).disallow(any(AsyncPlayerPreLoginEvent.Result.class), any(Component.class));

        when(config.serverName()).thenReturn("survival");
        listener.beiPreLogin(event);
        verify(event).disallow(eq(AsyncPlayerPreLoginEvent.Result.KICK_BANNED), any(Component.class));

        bans.ersetzeAlle(List.of());
        timeouts.ersetzeAlle(List.of(new Protokoll.TimeoutEintrag(uuid, "Steve", "Test", "Team", 1L,
                Long.MAX_VALUE, "global")));
        listener.beiPreLogin(event);
        verify(event).disallow(eq(AsyncPlayerPreLoginEvent.Result.KICK_OTHER), any(Component.class));
    }

    @Test
    void unbekannterSyncStatusErlaubtWederLoginNochChat() {
        var cache = mock(MuteCache.class);
        when(cache.istJeSynchronisiert()).thenThrow(new IllegalStateException());
        var listener = listener(cache);
        var event = mock(AsyncPlayerPreLoginEvent.class);
        when(event.getUniqueId()).thenReturn(uuid);
        listener.beiPreLogin(event);
        verify(event).disallow(eq(AsyncPlayerPreLoginEvent.Result.KICK_OTHER), any(Component.class));
        var chat = mock(AsyncChatEvent.class);
        when(chat.getPlayer()).thenReturn(spieler);
        listener.beiChat(chat);
        verify(chat).setCancelled(true);
        verifyNoInteractions(filter);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/MSG Alex Text", "/minecraft:msg Alex Text", "/whisper Alex Text"})
    void muteBeachtetNamensraumUndPraefixBisZumNeuladen(String befehl) {
        var listener = listener(mutes);
        mutes.ersetzeAlle(List.of(new Protokoll.MuteEintrag(uuid, "Steve", "Test", "Team", 1L,
                Long.MAX_VALUE, "global")));
        var event = mock(PlayerCommandPreprocessEvent.class);
        when(event.getPlayer()).thenReturn(spieler);
        when(event.getMessage()).thenReturn(befehl);
        listener.beiBefehl(event);
        verify(event).setCancelled(true);
        verifyNoInteractions(filter);

        when(config.muteBlockierteBefehle()).thenReturn(List.of());
        listener.invalidiereBlockliste();
        listener.beiBefehl(event);
        verify(event, times(1)).setCancelled(true);
        verify(filter).pruefeStufe1(spieler, FilterKanal.PRIVATNACHRICHT, "Alex Text");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void schildPrueftAlleZeilenUndBeachtetBeobachtungsmodus(boolean beobachten) {
        var listener = listener(mutes);
        var event = mock(SignChangeEvent.class);
        when(event.getPlayer()).thenReturn(spieler);
        when(event.lines()).thenReturn(List.of(Component.text("Eins"), Component.text("Zwei")));
        var treffer = new FilterTreffer(FilterKanal.SCHILD, TrefferQuelle.WORTLISTE, 1, "b".repeat(64));
        when(filter.pruefeBlockierend(spieler, FilterKanal.SCHILD, "Eins Zwei")).thenReturn(Optional.of(treffer));
        when(filter.beobachten()).thenReturn(beobachten);
        listener.beiSchild(event);
        verify(event, times(beobachten ? 0 : 1)).setCancelled(true);
        verify(filter).melden(spieler, "Eins Zwei", treffer);
    }

    @Test
    void freezeBlockiertAbbauUndSpielerTeleportAberErlaubtPluginTeleport() {
        freezes.ersetzeAlle(List.of(new Protokoll.FreezeEintrag(uuid, "Steve", "Test", "Team", 1L,
                Long.MAX_VALUE, "global")));
        var listener = listener(mutes);
        var abbau = mock(BlockBreakEvent.class);
        when(abbau.getPlayer()).thenReturn(spieler);
        listener.beiFreezeAbbau(abbau);
        verify(abbau).setCancelled(true);
        var teleport = mock(PlayerTeleportEvent.class);
        when(teleport.getPlayer()).thenReturn(spieler);
        when(teleport.getCause()).thenReturn(PlayerTeleportEvent.TeleportCause.PLUGIN);
        listener.beiFreezeTeleport(teleport);
        verify(teleport, never()).setCancelled(true);
        when(teleport.getCause()).thenReturn(PlayerTeleportEvent.TeleportCause.ENDER_PEARL);
        listener.beiFreezeTeleport(teleport);
        verify(teleport).setCancelled(true);
    }
}
