package de.lightrixx.punish.net;

import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class DirektTunnelTest {
    @Test void synchronisiertOhneSpielerUndVerbindetNachAbbruchNeu() throws Exception {
        var proxyEmpfang = new LinkedBlockingQueue<byte[]>();
        var bridgeEmpfang = new LinkedBlockingQueue<byte[]>();
        var anmeldungen = new LinkedBlockingQueue<String>();
        DirektServer server = new DirektServer("127.0.0.1", 0, 4,
                name -> name.equals("lobby") ? TunnelSitzungTest.sitzung(true) : null,
                (name, paket) -> proxyEmpfang.add(paket), anmeldungen::add);
        int port = server.port();
        try (var client = new DirektClient("127.0.0.1", port, () -> TunnelSitzungTest.sitzung(false),
                bridgeEmpfang::add, () -> { })) {
            assertEquals("lobby", anmeldungen.poll(10, TimeUnit.SECONDS));
            assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
                while (!client.istVerbunden()) { Thread.sleep(10); }
            });
            assertTrue(client.senden(new byte[]{1, 2}));
            assertArrayEquals(new byte[]{1, 2}, proxyEmpfang.poll(5, TimeUnit.SECONDS));
            assertTrue(server.senden("lobby", Protokoll.configReload()));
            assertArrayEquals(Protokoll.configReload(), bridgeEmpfang.poll(5, TimeUnit.SECONDS));
            server.close();
            try (var neu = new DirektServer("127.0.0.1", port, 4,
                    name -> TunnelSitzungTest.sitzung(true), (name, paket) -> proxyEmpfang.add(paket), anmeldungen::add)) {
                assertEquals("lobby", anmeldungen.poll(15, TimeUnit.SECONDS));
                assertTrue(neu.senden("lobby", new byte[]{8}));
                assertArrayEquals(new byte[]{8}, bridgeEmpfang.poll(5, TimeUnit.SECONDS));
            }
        } finally { server.close(); }
    }
    @Test
    void portIstNachDemSchliessenAuchOhneAnmeldungSofortWiederVerwendbar() throws Exception {
        int port = 0;
        for (int i = 0; i < 20; i++) {
            try (var server = new DirektServer("127.0.0.1", port, 1, name -> null,
                    (name, paket) -> fail("Keine Anmeldung erwartet"), name -> fail())) {
                if (port == 0) { port = server.port(); }
                assertEquals(port, server.port());
            }
        }
    }

    @Test void falschesSecretErhaeltKeinenZugang() throws Exception {
        var zugang = new LinkedBlockingQueue<String>();
        try (var server = new DirektServer("127.0.0.1", 0, 2, name -> TunnelSitzungTest.sitzung(true),
                (name, paket) -> fail("Unauthentifiziertes Paket"), zugang::add);
             var client = new DirektClient("127.0.0.1", server.port(),
                     () -> TunnelSitzungTest.sitzung(false, "falsches-geheimes-test-secret"), paket -> fail(), () -> fail())) {
            assertNull(zugang.poll(2, TimeUnit.SECONDS));
            assertFalse(client.istVerbunden());
            assertFalse(server.senden("lobby", new byte[]{1}));
        }
    }
}
