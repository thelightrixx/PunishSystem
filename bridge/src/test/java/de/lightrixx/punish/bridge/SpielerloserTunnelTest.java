package de.lightrixx.punish.bridge;

import de.lightrixx.punish.net.DirektServer;
import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.net.TunnelSignatur;
import de.lightrixx.punish.net.TunnelSitzung;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SpielerloserTunnelTest {
    private static final String SECRET = "isoliertes-bridge-tunnel-test-secret";
    private static byte[] key(TunnelSignatur.Richtung richtung) { return TunnelSignatur.schluesselAus(SECRET, richtung); }
    private static TunnelSitzung proxySitzung(String name) {
        return new TunnelSitzung(true, name, key(TunnelSignatur.Richtung.PROXY_ZU_BRIDGE),
                key(TunnelSignatur.Richtung.BRIDGE_ZU_PROXY));
    }
    @Test void direkterKanalSynchronisiertAlleCachesUndReloadOhneSpielerOderServerThread() throws Exception {
        var plugin = mock(Plugin.class);
        var bukkit = mock(Server.class);
        when(plugin.getServer()).thenReturn(bukkit);
        when(bukkit.getOnlinePlayers()).thenReturn(List.of());
        var mutes = new MuteCache(); var ips = new IpMuteCache(); var banns = new BanCache();
        var timeouts = new TimeoutCache(); var freezes = new FreezeCache();
        var client = new KanalClient(plugin, mutes, ips, banns, timeouts, freezes);
        client.setTunnelSecret(SECRET);
        var reloaded = new java.util.concurrent.CountDownLatch(1);
        client.mitReloadHandler(reloaded::countDown);
        UUID ziel = UUID.randomUUID();
        var referenz = new AtomicReference<DirektServer>();
        var seq = new AtomicLong();
        var fehler = new AtomicReference<Throwable>();
        try (var proxy = new DirektServer("127.0.0.1", 0, 4, SpielerloserTunnelTest::proxySitzung,
                (name, innen) -> {
                    try {
                        var klar = TunnelSignatur.pruefenUndAbziehen(innen, key(TunnelSignatur.Richtung.BRIDGE_ZU_PROXY));
                        var paket = Protokoll.paket(Protokoll.entrahmeSequenz(klar).paket());
                        if (paket.typ() != Protokoll.HELLO) { return; }
                        var hello = Protokoll.leseHello(paket.nutzdaten());
                        byte[][] daten = {
                                Protokoll.helloAck(Protokoll.VERSION, name, "v4.6.0", hello.sessionId()),
                                Protokoll.muteSync(List.of(new Protokoll.MuteEintrag(ziel, "Ziel", "Spam", "Mod", 1, Long.MAX_VALUE, "global"))),
                                Protokoll.ipMuteSync(List.of(new Protokoll.IpMuteEintrag("192.0.2.7", "Spam", "Mod", 1, Long.MAX_VALUE, "global"))),
                                Protokoll.banSync(List.of(new Protokoll.BanEintrag(ziel, "Ziel", "Hack", "Mod", 1, Long.MAX_VALUE, "global"))),
                                Protokoll.timeoutSync(List.of(new Protokoll.TimeoutEintrag(ziel, "Ziel", "Hack", "Mod", 1, Long.MAX_VALUE, "global"))),
                                Protokoll.freezeSync(List.of(new Protokoll.FreezeEintrag(ziel, "Ziel", "Prüfung", "Mod", 1, Long.MAX_VALUE, "global"))),
                                Protokoll.configReload()
                        };
                        for (byte[] nachricht : daten) {
                            assertTrue(referenz.get().senden(name, TunnelSignatur.signieren(
                                    Protokoll.rahmeMitSequenz(nachricht, seq.incrementAndGet()), key(TunnelSignatur.Richtung.PROXY_ZU_BRIDGE))));
                        }
                    } catch (Throwable e) { fehler.set(e); }
                }, name -> { })) {
            referenz.set(proxy);
            client.konfiguriereDirekt(true, "127.0.0.1", proxy.port(), "lobby");
            assertTrue(reloaded.await(10, java.util.concurrent.TimeUnit.SECONDS));
            assertNull(fehler.get());
            assertEquals(Protokoll.VERSION, client.proxyVersion());
            assertTrue(mutes.findeAktiv(ziel, "lobby", 100).isPresent());
            assertTrue(ips.findeAktiv("192.0.2.7", "lobby", 100).isPresent());
            assertTrue(banns.findeAktiv(ziel, "lobby", 100).isPresent());
            assertTrue(timeouts.findeAktiv(ziel, "lobby", 100).isPresent());
            assertTrue(freezes.findeAktiv(ziel, "lobby", 100).isPresent());
            verify(bukkit, never()).getScheduler();
            verify(bukkit, never()).getOnlinePlayers();
        } finally { client.abmelden(); }
    }

    @Test void pluginRueckfallwegBestaetigtSitzungBevorErNutzpaketeSendet() throws Exception {
        var plugin = mock(Plugin.class); var bukkit = mock(Server.class); var spieler = mock(Player.class);
        when(spieler.getUniqueId()).thenReturn(UUID.randomUUID());
        when(plugin.getServer()).thenReturn(bukkit);
        when(bukkit.isPrimaryThread()).thenReturn(true);
        doReturn(List.of(spieler)).when(bukkit).getOnlinePlayers();
        var ausgang = new java.util.ArrayList<byte[]>();
        doAnswer(inv -> { ausgang.add(inv.getArgument(2)); return null; })
                .when(spieler).sendPluginMessage(eq(plugin), eq(Protokoll.KANAL), any(byte[].class));
        var cache = new MuteCache();
        var client = new KanalClient(plugin, cache);
        client.setTunnelSecret(SECRET);
        var proxy = proxySitzung("plugin");
        client.sendeHello("lobby");
        assertEquals(1, ausgang.size());
        client.onPluginMessageReceived(Protokoll.KANAL, spieler, proxy.empfangen(ausgang.getFirst()).antwort());
        assertEquals(2, ausgang.size());
        client.onPluginMessageReceived(Protokoll.KANAL, spieler, proxy.empfangen(ausgang.get(1)).antwort());
        assertEquals(6, ausgang.size(), "Nach Bestätigung folgen HELLO und drei Statusmeldungen");
        var hello = Protokoll.leseHello(Protokoll.paket(Protokoll.entrahmeSequenz(TunnelSignatur.pruefenUndAbziehen(
                proxy.empfangen(ausgang.get(2)).paket(), key(TunnelSignatur.Richtung.BRIDGE_ZU_PROXY))).paket()).nutzdaten());
        byte[] ack = proxy.senden(TunnelSignatur.signieren(Protokoll.rahmeMitSequenz(
                Protokoll.helloAck(Protokoll.VERSION, "lobby", "v4.6.0", hello.sessionId()), 1), key(TunnelSignatur.Richtung.PROXY_ZU_BRIDGE)));
        client.onPluginMessageReceived(Protokoll.KANAL, spieler, ack);
        assertTrue(client.letzteProxyBestaetigungMillis() > 0);
        long kontakt = client.letzteProxyBestaetigungMillis();
        client.onPluginMessageReceived(Protokoll.KANAL, spieler, ack);
        assertEquals(kontakt, client.letzteProxyBestaetigungMillis());
        UUID ziel = UUID.randomUUID();
        byte[] sync = proxy.senden(TunnelSignatur.signieren(Protokoll.rahmeMitSequenz(Protokoll.muteSync(
                List.of(new Protokoll.MuteEintrag(ziel, "Ziel", "Spam", "Mod", 1, Long.MAX_VALUE, "global"))), 2),
                key(TunnelSignatur.Richtung.PROXY_ZU_BRIDGE)));
        client.onPluginMessageReceived(Protokoll.KANAL, spieler, sync);
        assertTrue(cache.findeAktiv(ziel, "lobby", 100).isPresent());
    }
}
