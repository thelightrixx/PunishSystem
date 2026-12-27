package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerInfo;
import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.net.TunnelSignatur;
import de.lightrixx.punish.storage.MuteRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TunnelSequenzTest {

    private static final String SECRET = "punish-test-secret-lange";

    private static BrueckenKanal kanal() {
        ProxyServer proxy = mock(ProxyServer.class);
        MuteRepository repo = mock(MuteRepository.class);
        when(repo.alle()).thenReturn(List.of());
        BrueckenKanal kanal = new BrueckenKanal(mock(PunishVelocity.class), proxy,
                mock(org.slf4j.Logger.class), repo, null);
        kanal.setBridgeSecrets(Map.of("lobby", SECRET));
        return kanal;
    }

    private static RegisteredServer server(String name) {
        RegisteredServer server = mock(RegisteredServer.class);
        ServerInfo info = mock(ServerInfo.class);
        when(server.getServerInfo()).thenReturn(info);
        when(info.getName()).thenReturn(name);
        when(server.sendPluginMessage(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(byte[].class)))
                .thenReturn(true);
        return server;
    }

    private static byte[] signiert(byte[] paket) throws Exception {
        return TunnelSignatur.signieren(paket,
                TunnelSignatur.schluesselAus(SECRET,
                        TunnelSignatur.Richtung.BRIDGE_ZU_PROXY));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.NullAndEmptySource
    @org.junit.jupiter.params.provider.ValueSource(strings = {"   ", "123456789012345", " 123456789012345 "})
    void ungueltigesSecretSperrtNurDieBetroffeneBridgeUndEntferntAlteSchluessel(String secret) throws Exception {
        var kanal = kanal();
        var secrets = new java.util.LinkedHashMap<String, String>();
        secrets.put("lobby", secret);
        secrets.put("survival", SECRET);
        kanal.setBridgeSecrets(secrets);
        var lobby = server("lobby");
        byte[] paket = Protokoll.configReload();

        assertTrue(kanal.tunnelSigniert());
        assertNull(kanal.eingehendPruefen(lobby, signiert(paket)));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> kanal.sendeAn(lobby, paket));
        org.mockito.Mockito.verify(lobby, org.mockito.Mockito.never())
                .sendPluginMessage(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(byte[].class));
        var survival = server("survival");
        assertNotNull(kanal.eingehendPruefen(survival, signiert(paket)));
        TunnelTestHilfe.verbinde(kanal, survival, SECRET);
        kanal.sendeAn(survival, paket);

        kanal.setBridgeSecrets(java.util.Collections.singletonMap("lobby", secret));
        assertFalse(kanal.tunnelSigniert());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"1234567890123456", " 1234567890123456 "})
    void secretMitGenauSechzehnZeichenWirdAkzeptiert(String secret) throws Exception {
        var kanal = kanal();
        kanal.setBridgeSecrets(Map.of("lobby", secret));
        byte[] paket = Protokoll.configReload();
        byte[] signatur = TunnelSignatur.signieren(paket,
                TunnelSignatur.schluesselAus(secret.trim(), TunnelSignatur.Richtung.BRIDGE_ZU_PROXY));
        assertTrue(kanal.tunnelSigniert());
        org.junit.jupiter.api.Assertions.assertArrayEquals(paket, kanal.eingehendPruefen(server("lobby"), signatur));
    }

    @Test
    void nichtHelloVorHelloVerworfen() throws Exception {
        BrueckenKanal kanal = kanal();
        RegisteredServer server = server("lobby");
        var tunnel = TunnelTestHilfe.verbinde(kanal, server, SECRET);
        byte[] paket = Protokoll.befehlAusfuehren(null, "ban Notch 7d X");
        byte[] klar = kanal.eingehendPruefen(server, signiert(paket));
        assertNotNull(klar);
        assertNull(kanal.sequenzPruefen(server, klar),
                "Nicht-HELLO vor erstem HELLO muss verworfen werden (B-012)");
    }

    @Test
    void helloReplayWirdAbgewiesen() throws Exception {
        BrueckenKanal kanal = kanal();
        RegisteredServer server = server("lobby");
        var tunnel = TunnelTestHilfe.verbinde(kanal, server, SECRET);
        byte[] hello = Protokoll.hello("lobby", "1.0", "bridge");
        byte[] klar = kanal.eingehendPruefen(server, signiert(hello));
        assertNotNull(kanal.sequenzPruefen(server, klar));
        assertNull(kanal.sequenzPruefen(server, klar.clone()),
                "Ein wiedergegebenes HELLO darf die Empfangssequenz nicht erneut zurücksetzen");
    }

    @Test
    void helloOhneLesbarenVelocityNamenErlaubtKeineBefehle() throws Exception {
        var kanal = kanal();
        var server = server("lobby");
        var info = server.getServerInfo();
        when(server.getServerInfo()).thenThrow(new IllegalStateException("Backend getrennt")).thenReturn(info);

        kanal.beantworteHello(server, "lobby", Protokoll.VERSION, "v4.7.0", "bridge");

        assertNull(kanal.sequenzPruefen(server, Protokoll.rahmeMitSequenz(
                Protokoll.befehlAusfuehren(null, "mute Ziel 5m"), 1L)));
    }

    @Test
    void abweichenderNameSetztEmpfangsstandNichtZurueck() throws Exception {
        var kanal = kanal();
        var server = server("lobby");
        kanal.beantworteHello(server, "unbekannt", Protokoll.VERSION, "v4.7.0", "bridge");
        byte[] befehl = Protokoll.rahmeMitSequenz(Protokoll.befehlAusfuehren(null, "mute Ziel 5m"), 1L);
        assertNotNull(kanal.sequenzPruefen(server, befehl));

        assertNull(kanal.sequenzPruefen(server, Protokoll.hello("survival", "v4.7.0", "bridge")));
        assertNull(kanal.sequenzPruefen(server, befehl));
    }

    @Test
    void ungueltigerVelocityNameBleibtAuchBeiPassenderMeldungGesperrt() throws Exception {
        var kanal = kanal();
        var server = server("global");
        kanal.beantworteHello(server, "global", Protokoll.VERSION, "v4.7.0", "bridge");
        assertNull(kanal.sequenzPruefen(server, Protokoll.hello("global", "v4.7.0", "bridge")));
    }

    @Test
    void helloOeffnetTor() throws Exception {
        BrueckenKanal kanal = kanal();
        RegisteredServer server = server("lobby");
        var tunnel = TunnelTestHilfe.verbinde(kanal, server, SECRET);
        byte[] hello = Protokoll.hello("lobby", "1.0", "bridge");
        byte[] klar = kanal.eingehendPruefen(server, signiert(hello));
        assertNotNull(kanal.sequenzPruefen(server, klar));
        kanal.beantworteHello(server, "lobby", Protokoll.VERSION, "1.0", "bridge");
        byte[] befehl = Protokoll.rahmeMitSequenz(
                Protokoll.befehlAusfuehren(null, "ban Notch 7d X"), 1L);
        byte[] klarBefehl = kanal.eingehendPruefen(server, signiert(befehl));
        assertNotNull(kanal.sequenzPruefen(server, klarBefehl),
                "Nach HELLO muss eine sequenzierte Nachricht akzeptiert werden");
    }

    @Test
    void proxySendetSequenziertBeiV7() throws Exception {
        BrueckenKanal kanal = kanal();
        RegisteredServer server = server("lobby");
        var tunnel = TunnelTestHilfe.verbinde(kanal, server, SECRET);
        byte[] hello = Protokoll.hello("lobby", "1.0", "bridge");
        assertNotNull(kanal.sequenzPruefen(server,
                kanal.eingehendPruefen(server, signiert(hello))));
        kanal.beantworteHello(server, "lobby", Protokoll.VERSION, "1.0", "bridge");
        byte[] befehl = Protokoll.befehlAusfuehren(null, "ban Notch 7d X");
        kanal.sendeAn(server, befehl);
        var fang = org.mockito.ArgumentCaptor.forClass(byte[].class);
        org.mockito.Mockito.verify(server, org.mockito.Mockito.atLeastOnce())
                .sendPluginMessage(org.mockito.ArgumentMatchers.any(), fang.capture());
        byte[] versand = fang.getAllValues().get(fang.getAllValues().size() - 1);
        byte[] klar = TunnelSignatur.pruefenUndAbziehen(TunnelTestHilfe.innen(tunnel, versand),
                TunnelSignatur.schluesselAus(SECRET,
                        TunnelSignatur.Richtung.PROXY_ZU_BRIDGE));
        Protokoll.SequenzRahmen rahmen = Protokoll.entrahmeSequenz(klar);
        assertTrue(rahmen.sequenziert(), "Ab v7 muss der Proxy ein Sequenzrahmen senden");
        assertTrue(rahmen.sequenz() > 0L, "Die Sequenznummer muss positiv sein");
        assertEquals(Protokoll.BEFEHL_AUSFUEHREN, Protokoll.paket(rahmen.paket()).typ(),
                "Der Rahmen muss das unveränderte Paket tragen");
        assertNotNull(kanal.sequenzPruefen(server, klar), "Erste sequenzierte Nachricht akzeptiert");
        assertNull(kanal.sequenzPruefen(server, klar.clone()),
                "Wiederholter Empfang derselben Nachricht ist ein Replay (B-003)");

        assertNotNull(kanal.sequenzPruefen(server, Protokoll.hello("lobby", "1.0", "bridge")));
        kanal.sendeAn(server, Protokoll.befehlAusfuehren(null, "mute Notch 10m X"));
        var zweiterFang = org.mockito.ArgumentCaptor.forClass(byte[].class);
        org.mockito.Mockito.verify(server, org.mockito.Mockito.atLeast(2))
                .sendPluginMessage(org.mockito.ArgumentMatchers.any(), zweiterFang.capture());
        var alleVersande = zweiterFang.getAllValues();
        byte[] zweiterVersand = alleVersande.get(alleVersande.size() - 1);
        Protokoll.SequenzRahmen zweiterRahmen = Protokoll.entrahmeSequenz(
                TunnelSignatur.pruefenUndAbziehen(TunnelTestHilfe.innen(tunnel, zweiterVersand),
                        TunnelSignatur.schluesselAus(SECRET,
                                TunnelSignatur.Richtung.PROXY_ZU_BRIDGE)));
        assertTrue(zweiterRahmen.sequenziert(), "Auch die zweite Nachricht ist sequenziert");
        assertTrue(zweiterRahmen.sequenz() > rahmen.sequenz(),
                "Die Sendesequenz muss steigen");
    }

    @Test
    void doppelterEmpfangAbgewiesen() throws Exception {
        BrueckenKanal kanal = kanal();
        RegisteredServer server = server("lobby");
        var tunnel = TunnelTestHilfe.verbinde(kanal, server, SECRET);
        byte[] hello = Protokoll.hello("lobby", "1.0", "bridge");
        kanal.sequenzPruefen(server, kanal.eingehendPruefen(server, signiert(hello)));
        kanal.beantworteHello(server, "lobby", Protokoll.VERSION, "1.0", "bridge");
        byte[] befehl = Protokoll.befehlAusfuehren(null, "mute Notch 10m X");
        byte[] gerahmt = Protokoll.rahmeMitSequenz(befehl, 1L);
        assertNotNull(kanal.sequenzPruefen(server, gerahmt));
        assertNull(kanal.sequenzPruefen(server, gerahmt.clone()),
                "Replay derselben Sequenz muss abgewiesen werden (B-003)");
    }

    @Test
    void normalerHelloRefreshDarfAlteSignierteBefehleNichtErneutFreigeben() throws Exception {
        var kanal = kanal();
        var server = server("lobby");
        var tunnel = TunnelTestHilfe.verbinde(kanal, server, SECRET);
        var hello = Protokoll.hello("lobby", "v4.5.3", "bridge");
        assertNotNull(kanal.sequenzPruefen(server,
                kanal.eingehendPruefen(server, signiert(Protokoll.rahmeMitSequenz(hello, 1)))));
        kanal.beantworteHello(server, "lobby", Protokoll.VERSION, "v4.5.3", "bridge");
        byte[] mitgeschnitten = signiert(Protokoll.rahmeMitSequenz(
                Protokoll.befehlAusfuehren(java.util.UUID.randomUUID(), "ban Ziel 7d Grund"), 2));
        assertNotNull(kanal.sequenzPruefen(server, kanal.eingehendPruefen(server, mitgeschnitten)));

        byte[] refresh = signiert(Protokoll.rahmeMitSequenz(
                Protokoll.hello("lobby", "v4.5.3", "bridge"), 3));
        assertNotNull(kanal.sequenzPruefen(server, kanal.eingehendPruefen(server, refresh)));

        assertNull(kanal.sequenzPruefen(server, kanal.eingehendPruefen(server, mitgeschnitten)),
                "Ein regulärer HELLO-Refresh darf ein bereits ausgeführtes signiertes Kommando nicht wieder freigeben");
    }

    @Test
    void helloSetztSequenzZurueck() throws Exception {
        BrueckenKanal kanal = kanal();
        RegisteredServer server = server("lobby");
        var tunnel = TunnelTestHilfe.verbinde(kanal, server, SECRET);
        byte[] hello = Protokoll.hello("lobby", "1.0", "bridge");
        kanal.sequenzPruefen(server, kanal.eingehendPruefen(server, signiert(hello)));
        kanal.beantworteHello(server, "lobby", Protokoll.VERSION, "1.0", "bridge");
        byte[] befehl = Protokoll.befehlAusfuehren(null, "mute Notch 10m X");
        assertNotNull(kanal.sequenzPruefen(server, Protokoll.rahmeMitSequenz(befehl, 50L)));
        byte[] hello2 = Protokoll.hello("lobby", "1.0", "bridge");
        assertNotNull(kanal.sequenzPruefen(server, hello2));
        assertNotNull(kanal.sequenzPruefen(server, Protokoll.rahmeMitSequenz(befehl, 1L)),
                "Nach HELLO beginnt die Sequenz neu");
    }

    @Test
    void identischeBridgeSecretsWerdenErkannt() {
        java.util.Map<String, String> gleich = new java.util.LinkedHashMap<>();
        gleich.put("lobby", "gleich");
        gleich.put("survival", "gleich");
        assertEquals(List.of("survival"), BrueckenKanal.doppelteSecretNamen(gleich));
        assertTrue(BrueckenKanal.doppelteSecretNamen(
                Map.of("lobby", "eins", "survival", "zwei")).isEmpty());
        assertTrue(BrueckenKanal.doppelteSecretNamen(Map.of("lobby", " ")).isEmpty());
        assertTrue(BrueckenKanal.doppelteSecretNamen(null).isEmpty());
    }

    @Test
    void helloAckEnthaeltDieAngefragteSession() throws Exception {
        var kanal = kanal();
        var server = server("lobby");
        var tunnel = TunnelTestHilfe.verbinde(kanal, server, SECRET);
        String session = java.util.UUID.randomUUID().toString();
        kanal.beantworteHello(server, "lobby", Protokoll.VERSION, "4.0", "bridge", session);
        var fang = org.mockito.ArgumentCaptor.forClass(byte[].class);
        org.mockito.Mockito.verify(server, org.mockito.Mockito.atLeastOnce())
                .sendPluginMessage(org.mockito.ArgumentMatchers.any(), fang.capture());
        var schluessel = TunnelSignatur.schluesselAus(SECRET, TunnelSignatur.Richtung.PROXY_ZU_BRIDGE);
        var ack = fang.getAllValues().stream().map(roh -> {
            try {
                return Protokoll.paket(Protokoll.entrahmeSequenz(
                        TunnelSignatur.pruefenUndAbziehen(TunnelTestHilfe.innen(tunnel, roh), schluessel)).paket());
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        }).filter(p -> p.typ() == Protokoll.HELLO_ACK).findFirst().orElseThrow();
        assertEquals(session, Protokoll.leseHelloAckMitName(ack.nutzdaten()).sessionId());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"lobby", "Lobby"})
    void bridgeNeustartUmgehtDieVollSyncDrosselung(String name) throws Exception {
        var kanal = kanal();
        var server = server(name);
        var tunnel = TunnelTestHilfe.verbinde(kanal, server, SECRET);
        long jetzt = System.currentTimeMillis();
        assertNotNull(kanal.sequenzPruefen(server, Protokoll.rahmeMitSequenz(
                Protokoll.hello("lobby", "4.0", "bridge"), 1L)));
        kanal.merkeVollSync(name, jetzt);
        assertNotNull(kanal.sequenzPruefen(server, Protokoll.rahmeMitSequenz(
                Protokoll.hello("lobby", "4.0", "bridge"), 5L)));
        org.junit.jupiter.api.Assertions.assertFalse(kanal.vollSyncFaellig("lobby", jetzt + 1000L),
                "Ein normaler HELLO-Refresh bleibt leichtgewichtig");
        assertNotNull(kanal.sequenzPruefen(server, Protokoll.rahmeMitSequenz(
                Protokoll.hello("lobby", "4.0", "bridge"), 1L)));
        assertTrue(kanal.vollSyncFaellig("lobby", jetzt + 2000L),
                "Nach Bridge-Neustart sind die Caches leer und brauchen sofort einen Voll-Sync");
    }

    @Test
    void angeforderterVollSyncUmgehtDrosselungAuchBeiHoehererHelloSequenz() throws Exception {
        var kanal = kanal();
        var server = server("Lobby");
        var tunnel = TunnelTestHilfe.verbinde(kanal, server, SECRET);
        long jetzt = System.currentTimeMillis();
        assertNotNull(kanal.sequenzPruefen(server, Protokoll.rahmeMitSequenz(
                Protokoll.hello("lobby", "4.0", "bridge"), 1L)));
        kanal.merkeVollSync("Lobby", jetzt);
        var arten = new java.util.ArrayList<Integer>();
        var schluessel = TunnelSignatur.schluesselAus(SECRET, TunnelSignatur.Richtung.PROXY_ZU_BRIDGE);
        when(server.sendPluginMessage(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(byte[].class)))
                .thenAnswer(inv -> {
                    byte[] klar = TunnelSignatur.pruefenUndAbziehen(TunnelTestHilfe.innen(tunnel, inv.getArgument(1)), schluessel);
                    arten.add(Protokoll.paket(Protokoll.entrahmeSequenz(klar).paket()).typ());
                    return true;
                });

        kanal.beantworteHello(server, "lobby", Protokoll.VERSION, "4.0", "bridge", "refresh");
        assertEquals(List.of(Protokoll.HELLO_ACK), arten);
        arten.clear();

        byte[] paket = kanal.sequenzPruefen(server, Protokoll.rahmeMitSequenz(
                Protokoll.hello("lobby", "4.0", "bridge", true), 5L));
        assertNotNull(paket);
        assertFalse(kanal.vollSyncFaellig("Lobby", jetzt + 1000L));
        var hello = Protokoll.leseHello(Protokoll.paket(paket).nutzdaten());
        kanal.beantworteHello(server, hello.serverName(), hello.protokollVersion(),
                hello.pluginVersion(), hello.variante(), hello.sessionId(), hello.vollSyncAngefordert());

        assertEquals(List.of(Protokoll.HELLO_ACK, Protokoll.SYNC_BEGIN, Protokoll.SYNC_END), arten,
                "Auch ein leerer Vollabgleich muss beim Altpartner alle fünf Caches gemeinsam ersetzen");
    }

    @Test
    void parallelerVersandHaeltDieSequenzreihenfolge() throws Exception {
        var kanal = kanal();
        var server = server("lobby");
        var tunnel = TunnelTestHilfe.verbinde(kanal, server, SECRET);
        kanal.beantworteHello(server, "lobby", Protokoll.VERSION, "1.0", "bridge");
        var ersterVersand = new java.util.concurrent.CountDownLatch(1);
        var zweiterVersand = new java.util.concurrent.CountDownLatch(1);
        var nummer = new java.util.concurrent.atomic.AtomicInteger();
        var reihenfolge = new java.util.concurrent.CopyOnWriteArrayList<Long>();
        byte[] schluessel = TunnelSignatur.schluesselAus(SECRET, TunnelSignatur.Richtung.PROXY_ZU_BRIDGE);
        when(server.sendPluginMessage(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(byte[].class)))
                .thenAnswer(inv -> {
                    int nr = nummer.incrementAndGet();
                    if (nr == 1) {
                        ersterVersand.countDown();
                        zweiterVersand.await(200, java.util.concurrent.TimeUnit.MILLISECONDS);
                    }
                    byte[] klar = TunnelSignatur.pruefenUndAbziehen(TunnelTestHilfe.innen(tunnel, inv.getArgument(1)), schluessel);
                    reihenfolge.add(Protokoll.entrahmeSequenz(klar).sequenz());
                    if (nr == 2) {
                        zweiterVersand.countDown();
                    }
                    return true;
                });
        byte[] paket = Protokoll.configReload();
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var erster = pool.submit(() -> kanal.sendeAn(server, paket));
            assertTrue(ersterVersand.await(5, java.util.concurrent.TimeUnit.SECONDS));
            var zweiter = pool.submit(() -> kanal.sendeAn(server, paket));
            erster.get(5, java.util.concurrent.TimeUnit.SECONDS);
            zweiter.get(5, java.util.concurrent.TimeUnit.SECONDS);
        }
        assertEquals(2, reihenfolge.size());
        assertTrue(reihenfolge.get(0) < reihenfolge.get(1),
                "Parallelversand darf eine ältere Sequenz nicht hinter einer neueren zustellen: " + reihenfolge);
    }
}
