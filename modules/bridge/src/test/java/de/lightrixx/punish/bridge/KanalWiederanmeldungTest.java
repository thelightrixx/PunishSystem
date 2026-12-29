package de.lightrixx.punish.bridge;

import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.net.StrafSyncProtokoll;
import de.lightrixx.punish.net.TunnelSignatur;
import de.lightrixx.punish.net.TunnelSitzung;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class KanalWiederanmeldungTest {
    private static final String SECRET = "isolierter-wiederanlauf-test";
    private final byte[] hin = TunnelSignatur.schluesselAus(SECRET, TunnelSignatur.Richtung.PROXY_ZU_BRIDGE);
    private final byte[] zurueck = TunnelSignatur.schluesselAus(SECRET, TunnelSignatur.Richtung.BRIDGE_ZU_PROXY);
    private final Plugin plugin = mock(Plugin.class);
    private final Player spieler = mock(Player.class);
    private final Server server = mock(Server.class);
    private final BukkitScheduler scheduler = mock(BukkitScheduler.class);
    private final ArrayDeque<byte[]> ausgang = new ArrayDeque<>();
    private final ArrayDeque<Runnable> fristen = new ArrayDeque<>();
    private final MuteCache mutes = new MuteCache();
    private final KanalClient client = new KanalClient(plugin, mutes, new IpMuteCache(), new BanCache(),
            new TimeoutCache(), new FreezeCache());
    private TunnelSitzung proxy = new TunnelSitzung(true, "plugin", hin, zurueck);
    private long seq;

    KanalWiederanmeldungTest() {
        when(plugin.getServer()).thenReturn(server);
        when(server.getScheduler()).thenReturn(scheduler);
        when(server.isPrimaryThread()).thenReturn(true);
        when(spieler.getUniqueId()).thenReturn(UUID.randomUUID());
        doReturn(List.of(spieler)).when(server).getOnlinePlayers();
        doAnswer(inv -> {
            ausgang.add(inv.getArgument(2));
            return null;
        }).when(spieler).sendPluginMessage(eq(plugin), eq(Protokoll.KANAL), any(byte[].class));
        when(scheduler.runTaskLater(eq(plugin), any(Runnable.class), anyLong())).thenAnswer(inv -> {
            fristen.add(inv.getArgument(1));
            return mock(BukkitTask.class);
        });
        client.setTunnelSecret(SECRET);
        client.setUpdateStand("v4.7.0");
    }

    private void eingang(byte[] roh) {
        client.onPluginMessageReceived(Protokoll.KANAL, spieler, roh);
    }

    private byte[] rahmen(byte[] paket) throws IOException {
        return proxy.senden(TunnelSignatur.signieren(Protokoll.rahmeMitSequenz(paket, ++seq), hin));
    }

    private Protokoll.Paket lese(int typ) throws Exception {
        byte[] innen = proxy.empfangen(ausgang.remove()).paket();
        var paket = Protokoll.paket(Protokoll.entrahmeSequenz(
                TunnelSignatur.pruefenUndAbziehen(innen, zurueck)).paket());
        assertEquals(typ, paket.typ());
        return paket;
    }

    private void anmelden() throws Exception {
        eingang(proxy.empfangen(ausgang.remove()).antwort());
        eingang(proxy.empfangen(ausgang.remove()).antwort());
        var hello = Protokoll.leseHello(lese(Protokoll.HELLO).nutzdaten());
        assertTrue(hello.sessionId().startsWith(StrafSyncProtokoll.HELLO_PRAEFIX));
        assertTrue(hello.vollSyncAngefordert());
        lese(Protokoll.MODELL_STAND);
        lese(Protokoll.TEXT_STAND);
        assertEquals("v4.7.0", Protokoll.leseUpdateStand(lese(Protokoll.UPDATE_STAND).nutzdaten()).version());
        eingang(rahmen(Protokoll.helloAck(Protokoll.VERSION, "lobby", "v4.7.0", hello.sessionId(), true)));
        assertTrue(client.letzteProxyBestaetigungMillis() > 0);
        fristen.remove().run();
        assertTrue(ausgang.isEmpty(), "Bestätigte Sitzung bleibt erhalten");
    }

    @Test
    void frischerProxyErhaeltHelloStandUndQuittungOhneBridgeNeustart() throws Exception {
        client.sendeHello("lobby");
        client.sendeHello("lobby");
        assertEquals(1, ausgang.size(), "Keine überlappende Anmeldung");
        anmelden();
        Object alt = client.transportSitzung();
        var verspaetet = rahmen(Protokoll.muteSync(StrafAbgleichTest.stand("veraltet").mutes()));
        proxy = new TunnelSitzung(true, "plugin", hin, zurueck);
        seq = 0;
        client.sendeHello("lobby");
        client.sendeHello("lobby");
        assertEquals(1, fristen.size());
        while (!ausgang.isEmpty()) {
            assertThrows(IOException.class, () -> proxy.empfangen(ausgang.remove()));
        }
        fristen.remove().run();
        assertEquals(0, client.letzteProxyBestaetigungMillis());
        anmelden();
        assertNotSame(alt, client.transportSitzung());
        assertFalse(client.sendeAnProxyInSitzung(alt, Protokoll.configReload()));
        eingang(verspaetet);
        assertFalse(mutes.istJeSynchronisiert());
        var neu = StrafAbgleichTest.stand("neu");
        for (byte[] paket : StrafSyncProtokoll.pakete(1, neu, true)) {
            eingang(rahmen(paket));
        }
        assertEquals(neu.mutes(), mutes.alle());
        assertEquals(1, StrafSyncProtokoll.leseMarkierung(lese(StrafSyncProtokoll.QUITTUNG).nutzdaten()));
        client.sendeUpdateQuittung("bridge", "v4.7.0", true);
        lese(Protokoll.UPDATE_QUITTUNG);
    }

    @Test
    void wechselNachEingangVerhindertUebernahmeUndQuittung() throws Exception {
        client.sendeHello("lobby");
        anmelden();
        var pakete = StrafSyncProtokoll.pakete(1, StrafAbgleichTest.stand("veraltet"), true);
        for (byte[] paket : pakete.subList(0, pakete.size() - 1)) {
            eingang(rahmen(paket));
        }
        var wechsel = org.mockito.Mockito.spy(client);
        org.mockito.Mockito.doReturn(client.transportSitzung(), new Object()).when(wechsel).transportSitzung();
        wechsel.onPluginMessageReceived(Protokoll.KANAL, spieler, rahmen(pakete.getLast()));
        assertFalse(mutes.istJeSynchronisiert());
        assertTrue(ausgang.isEmpty());
    }

    @Test
    void diagnoseTrenntKontaktStrafenUndBestaetigtenText(@org.junit.jupiter.api.io.TempDir java.nio.file.Path ordner)
            throws Exception {
        java.nio.file.Files.writeString(ordner.resolve("rest.yml"), "rest: true");
        var config = mock(BridgeKonfiguration.class);
        when(config.syncOrdner()).thenReturn(ordner.toFile());
        var diagnose = new BridgeDiagnosticsBefehl(config, client, mutes, () -> "v4.7.0",
                client::proxyPluginVersion, () -> new BridgeDiagnosticsBefehl.ChatfilterInfo(false, "aus"));
        java.util.function.Predicate<String> ok = name -> diagnose.pruefe().stream()
                .filter(z -> z.name().equals(name)).findFirst().orElseThrow().ok();
        assertFalse(ok.test("Proxy-Version"));
        client.sendeHello("lobby");
        anmelden();
        assertTrue(ok.test("Proxy-Kontakt"));
        assertTrue(ok.test("Proxy-Version"));
        var pakete = StrafSyncProtokoll.pakete(1, StrafAbgleichTest.stand("neu"), true);
        for (byte[] paket : pakete) {
            assertFalse(ok.test("Proxy-Sync"));
            eingang(rahmen(paket));
        }
        assertTrue(ok.test("Proxy-Sync"));
        eingang(rahmen(StrafSyncProtokoll.pakete(2, StrafAbgleichTest.stand("offen"), true).getFirst()));
        assertFalse(ok.test("Proxy-Sync"));
        client.setTextStand("a".repeat(64));
        assertFalse(ok.test("Text-Sync"));
        client.sendeTextQuittung("a".repeat(64), true);
        assertTrue(ok.test("Text-Sync"));
        client.setTextStand("b".repeat(64));
        assertFalse(ok.test("Text-Sync"));
    }

    @Test
    void zeitlimitVerhindertSpaeterenVersandSelbstWennSchedulerTaskNochStartet() throws Exception {
        client.sendeHello("lobby");
        anmelden();
        when(server.isPrimaryThread()).thenReturn(false);
        var task = mock(BukkitTask.class);
        var geparkt = new ArrayDeque<Runnable>();
        when(scheduler.runTask(eq(plugin), any(Runnable.class))).thenAnswer(inv -> {
            geparkt.add(inv.getArgument(1));
            return task;
        });
        assertThrows(IllegalStateException.class, () ->
                KanalVersand.aufServerthread(plugin, 1, () -> ausgang.add(new byte[]{1})));
        verify(task).cancel();
        geparkt.remove().run();
        assertTrue(ausgang.isEmpty());

        Thread.currentThread().interrupt();
        try {
            assertThrows(IllegalStateException.class, () -> client.sendeBefehl(UUID.randomUUID(), "mute Ziel"));
        } finally {
            assertTrue(Thread.interrupted(), "Interrupt muss nach dem Abbruch erhalten bleiben.");
        }
        geparkt.remove().run();
        assertTrue(ausgang.isEmpty());
        verify(task, times(2)).cancel();
    }
}
