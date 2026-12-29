package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerInfo;
import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.net.UpdateTransfer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UpdateVerteilungTest {
    private final ProxyServer proxy = mock(ProxyServer.class);
    private final RegisteredServer server = mock(RegisteredServer.class);
    private final LinkedBlockingQueue<byte[]> pakete = new LinkedBlockingQueue<>();
    private UpdateVerteilung verteilung;

    UpdateVerteilungTest() {
        var info = mock(ServerInfo.class);
        when(info.getName()).thenReturn("Lobby");
        when(server.getServerInfo()).thenReturn(info);
    }

    @AfterEach
    void ende() {
        verteilung.schliessen();
    }

    private Protokoll.Paket lese(int typ) throws Exception {
        byte[] daten = pakete.poll(3, TimeUnit.SECONDS);
        assertNotNull(daten, "Paket fehlt: " + typ);
        var paket = Protokoll.paket(daten);
        assertEquals(typ, paket.typ());
        return paket;
    }

    @Test
    void falscheVarianteUndUnbestellteQuittungZaehlenNicht() throws Exception {
        verteilung = new UpdateVerteilung(proxy, LoggerFactory.getLogger(getClass()), (s, p) -> pakete.add(p));
        verteilung.legeAb("v4.7.0", new byte[]{1}, new byte[]{2});
        verteilung.quittungEmpfangen(server, new Protokoll.UpdateQuittung("bridge", "v4.7.0", true));
        assertTrue(verteilung.quittungen().isEmpty());
        verteilung.pushVarianteAn(server, "bridge");
        lese(Protokoll.UPDATE_META);
        lese(Protokoll.UPDATE_BLOCK);
        lese(Protokoll.UPDATE_FERTIG);
        verteilung.quittungEmpfangen(server, new Protokoll.UpdateQuittung("bridge-1.21", "v4.7.0", true));
        assertTrue(verteilung.quittungen().isEmpty());
    }

    @Test
    void verloreneVormerkungEntkraeftetFruehereQuittung() throws Exception {
        verteilung = new UpdateVerteilung(proxy, LoggerFactory.getLogger(getClass()), (s, p) -> pakete.add(p));
        verteilung.legeAb("v4.7.0", new byte[]{1}, null);
        verteilung.standEmpfangen(server, "lobby", "bridge", "v4.6.4", server, "keine");
        lese(Protokoll.UPDATE_META);
        lese(Protokoll.UPDATE_BLOCK);
        lese(Protokoll.UPDATE_FERTIG);
        verteilung.quittungEmpfangen(server, new Protokoll.UpdateQuittung("bridge", "v4.7.0", true));
        assertEquals(Boolean.TRUE, verteilung.quittungen().get("Lobby"));
        verteilung.standEmpfangen(server, "lobby", "bridge", "v4.6.4", server, "unbekannt");
        assertEquals(Boolean.TRUE, verteilung.quittungen().get("Lobby"));
        verteilung.standEmpfangen(server, "lobby", "bridge", "v4.6.4", server, "keine");
        assertEquals(Boolean.FALSE, verteilung.quittungen().get("Lobby"));
        assertTrue(verteilung.status().get("Lobby").contains("Update-Ordner prüfen"));
        assertTrue(pakete.isEmpty());
    }

    private UpdateTransfer gelieferterVersuch() throws Exception {
        lese(Protokoll.UPDATE_META);
        lese(Protokoll.UPDATE_BLOCK);
        var ende = lese(Protokoll.UPDATE_FERTIG).nutzdaten();
        Protokoll.leseUpdateFertig(ende);
        return java.util.Objects.requireNonNull(UpdateTransfer.liesAnhang(ende));
    }

    private void bestaetige(Object sitzung, UpdateTransfer transfer) throws Exception {
        var quittung = Protokoll.updateQuittung(new Protokoll.UpdateQuittung("bridge", "v4.7.0", true));
        verteilung.empfangeQuittung(server, sitzung, Protokoll.paket(transfer.ergaenze(quittung)).nutzdaten());
    }

    @Test
    void verspaeteteQuittungenStoppenWederWiederholungNochNeueSitzung() throws Exception {
        var zeit = new java.util.concurrent.atomic.AtomicLong(1);
        var kanal = mock(BrueckenKanal.class);
        Object erste = new Object();
        Object zweite = new Object();
        when(kanal.transportSitzung(server)).thenReturn(erste);
        doAnswer(aufruf -> {
            pakete.add(aufruf.getArgument(2));
            return null;
        }).when(kanal).sendeAnInSitzung(eq(server), any(), any());
        verteilung = new UpdateVerteilung(proxy, LoggerFactory.getLogger(getClass()), kanal, zeit::get);
        verteilung.legeAb("v4.7.0", new byte[]{1}, null);
        verteilung.standEmpfangen(server, "Lobby", "bridge", "v4.6.4", erste);
        var versuch = gelieferterVersuch();
        for (int nr = 1; nr <= 3; nr++) {
            zeit.addAndGet(TimeUnit.SECONDS.toNanos(91));
            verteilung.pruefeFristen();
            assertEquals(Boolean.FALSE, verteilung.quittungen().get("Lobby"));
            zeit.addAndGet(TimeUnit.SECONDS.toNanos(16));
            verteilung.pruefeFristen();
            if (nr < 3) {
                var alt = versuch;
                versuch = gelieferterVersuch();
                assertNotEquals(alt, versuch);
                bestaetige(erste, alt);
                assertTrue(verteilung.quittungen().isEmpty());
            }
        }
        assertTrue(verteilung.status().get("Lobby").contains("Quittung ausgeblieben"));
        when(kanal.transportSitzung(server)).thenReturn(zweite);
        verteilung.standEmpfangen(server, "Lobby", "bridge", "v4.6.4", zweite);
        var neu = gelieferterVersuch();
        bestaetige(erste, versuch);
        bestaetige(zweite, versuch);
        assertTrue(verteilung.quittungen().isEmpty());
        bestaetige(zweite, neu);
        assertEquals(Boolean.TRUE, verteilung.quittungen().get("Lobby"));
        assertTrue(pakete.isEmpty());
    }

    @Test
    void letzterAuftragFolgtOhneWeiteresHello() throws Exception {
        var weiter = new CountDownLatch(1);
        verteilung = new UpdateVerteilung(proxy, LoggerFactory.getLogger(getClass()), (s, p) -> {
            pakete.add(p);
            if (p[0] == Protokoll.UPDATE_BLOCK) {
                assertTrue(weiter.await(5, TimeUnit.SECONDS), "Freigabe des blockierten Updates fehlt");
            }
        });
        verteilung.legeAb("v4.7.0", new byte[]{1}, null);
        verteilung.pushVarianteAn(server, "bridge");
        lese(Protokoll.UPDATE_META);
        lese(Protokoll.UPDATE_BLOCK);
        verteilung.legeAb("v4.7.1", new byte[]{2}, null);
        verteilung.pushVarianteAn(server, "bridge");
        verteilung.legeAb("v4.7.2", new byte[]{3}, null);
        verteilung.pushVarianteAn(server, "bridge");
        weiter.countDown();
        assertEquals("v4.7.2", Protokoll.leseUpdateMeta(lese(Protokoll.UPDATE_META).nutzdaten()).version());
        assertArrayEquals(new byte[]{3}, Protokoll.leseUpdateBlock(lese(Protokoll.UPDATE_BLOCK).nutzdaten()).daten());
        lese(Protokoll.UPDATE_FERTIG);
    }
}
