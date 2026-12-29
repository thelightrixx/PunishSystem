package de.lightrixx.punish.net;

import org.junit.jupiter.api.Test;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class DirektTunnelTest {
    @Test void synchronisiertOhneSpielerUndVerbindetNachAbbruchNeu() throws Exception {
        var proxyEmpfang = new LinkedBlockingQueue<byte[]>();
        var bridgeEmpfang = new LinkedBlockingQueue<byte[]>();
        var anmeldungen = new LinkedBlockingQueue<String>();
        var bereit = new CountDownLatch(1);
        try (var server = new DirektServer("127.0.0.1", 0, 4,
                     name -> name.equals("lobby") ? TunnelSitzungTest.sitzung(true) : null,
                     (name, paket) -> proxyEmpfang.add(paket), anmeldungen::add);
             var client = new DirektClient("127.0.0.1", server.port(), () -> TunnelSitzungTest.sitzung(false),
                     bridgeEmpfang::add, bereit::countDown)) {
            int port = server.port();
            assertEquals("lobby", anmeldungen.poll(10, TimeUnit.SECONDS));
            assertTrue(bereit.await(5, TimeUnit.SECONDS), "Client-Anmeldung fehlt");
            assertTrue(client.istVerbunden());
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
        }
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
        var versuch = new CountDownLatch(1);
        var unerlaubt = new LinkedBlockingQueue<String>();
        try (var server = new DirektServer("127.0.0.1", 0, 2, name -> {
                    versuch.countDown();
                    return TunnelSitzungTest.sitzung(true);
                }, (name, paket) -> unerlaubt.add("Paket von " + name), unerlaubt::add);
             var client = new DirektClient("127.0.0.1", server.port(),
                     () -> TunnelSitzungTest.sitzung(false, "falsches-geheimes-test-secret"),
                     paket -> unerlaubt.add("Paket vom Proxy"), () -> unerlaubt.add("Client angemeldet"))) {
            assertTrue(versuch.await(5, TimeUnit.SECONDS), "Kein Anmeldeversuch am Proxy");
            assertNull(unerlaubt.poll(2, TimeUnit.SECONDS));
            assertFalse(client.istVerbunden());
            assertFalse(server.senden("lobby", new byte[]{1}));
        }
    }
}
