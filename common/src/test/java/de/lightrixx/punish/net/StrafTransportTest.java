package de.lightrixx.punish.net;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class StrafTransportTest {
    @ParameterizedTest
    @ValueSource(ints = {31_500, 31_999, 32_000, 32_001})
    void pluginBudgetGiltAuchNachAllenRahmen(int laenge) throws Exception {
        var proxy = TunnelSitzungTest.sitzung(true);
        var bridge = TunnelSitzungTest.sitzung(false);
        TunnelSitzungTest.verbinden(proxy, bridge);
        var liste = new ArrayList<Protokoll.MuteEintrag>();
        for (int i = 0; i < 32; i++) {
            liste.add(new Protokoll.MuteEintrag(UUID.randomUUID(), "Ziel", "", "Mod", 1L, Long.MAX_VALUE, "global"));
        }
        int rest = laenge - Protokoll.muteSync(liste).length;
        for (int i = 0; i < liste.size(); i++) {
            int anzahl = Math.min(1024, rest);
            liste.set(i, new Protokoll.MuteEintrag(liste.get(i).uuid(), "Ziel", "a".repeat(anzahl),
                    "Mod", 1L, Long.MAX_VALUE, "global"));
            rest -= anzahl;
        }
        assertEquals(laenge, Protokoll.muteSync(liste).length);
        var bestand = new StrafSyncProtokoll.Bestaende(liste, List.of(), List.of(), List.of(), List.of());
        var schluessel = TunnelSignatur.schluesselAus(TunnelSitzungTest.SECRET,
                TunnelSignatur.Richtung.PROXY_ZU_BRIDGE);
        long seq = 0;
        for (boolean modern : List.of(true, false)) {
            var pakete = StrafSyncProtokoll.pakete(2L, bestand, modern);
            if (modern && laenge >= 31_999) { assertTrue(pakete.size() > 7); }
            for (var paket : pakete) {
                var signiert = TunnelSignatur.signieren(Protokoll.rahmeMitSequenz(paket, ++seq), schluessel);
                var aussen = proxy.senden(signiert);
                assertTrue(aussen.length <= 32_000, "Rahmen hat " + aussen.length + " Bytes");
                assertArrayEquals(signiert, bridge.empfangen(aussen).paket());
            }
        }
    }

    @Test
    void beideTransportvariantenBegrenzenDieGesamtmengeVorDerUebergabe() {
        var mute = new Protokoll.MuteEintrag(UUID.randomUUID(), "Ziel", "a".repeat(1024), "Mod",
                1L, Long.MAX_VALUE, "global");
        var bestand = new StrafSyncProtokoll.Bestaende(java.util.Collections.nCopies(64_000, mute),
                List.of(), List.of(), List.of(), List.of());
        for (boolean modern : List.of(true, false)) {
            assertThrows(java.io.IOException.class, () -> StrafSyncProtokoll.pakete(2L, bestand, modern));
        }
    }

    @Test
    void angehaltenerSchreiberNimmtNurEineSerieUndVerwirftKeinenTeil() throws Exception {
        var proxy = TunnelSitzungTest.sitzung(true);
        TunnelSitzungTest.verbinden(proxy, TunnelSitzungTest.sitzung(false));
        // laufen() wird absichtlich nicht aufgerufen. Kein Verbraucher leert die 64 Plätze.
        try (var kanal = new DirektVerbindung(new Socket(), proxy)) {
            var serie = java.util.Collections.nCopies(300, new byte[31_500]);
            assertTrue(kanal.sendeSnapshot(serie));
            assertFalse(kanal.sendeSnapshot(serie));
            for (int i = 0; i < 63; i++) { assertTrue(kanal.senden(new byte[]{1})); }
            assertFalse(kanal.senden(new byte[]{2}));
            assertFalse(kanal.bereit());
        }
        try (var kanal = new DirektVerbindung(new Socket(), proxy)) {
            for (int i = 0; i < 64; i++) { assertTrue(kanal.senden(new byte[]{1})); }
            assertFalse(kanal.sendeSnapshot(List.of(new byte[]{2})));
            assertTrue(kanal.bereit());
        }
    }

    @Test
    void direkteSerieJenseitsBeiderQueueGrenzenKommtVorNaechstemPaketAn() throws Exception {
        var eingang = new LinkedBlockingQueue<byte[]>();
        var bereit = new LinkedBlockingQueue<String>();
        try (var server = new DirektServer("127.0.0.1", 0, 2, name -> TunnelSitzungTest.sitzung(true),
                (name, daten) -> fail(), bereit::add);
             var client = new DirektClient("127.0.0.1", server.port(), () -> TunnelSitzungTest.sitzung(false),
                     eingang::add, () -> { })) {
            assertEquals("lobby", bereit.poll(10, TimeUnit.SECONDS));
            var serie = new ArrayList<byte[]>();
            for (int i = 0; i < 300; i++) {
                byte[] paket = new byte[31_500];
                java.nio.ByteBuffer.wrap(paket).putInt(i);
                serie.add(paket);
            }
            assertFalse(server.sendeSnapshot("lobby", new Object(), serie));
            assertTrue(server.sendeSnapshot("lobby", server.bindung("lobby"), serie));
            assertTrue(server.senden("lobby", new byte[]{9}));
            for (int i = 0; i < serie.size(); i++) {
                assertArrayEquals(serie.get(i), eingang.poll(5, TimeUnit.SECONDS), "Paket " + i);
            }
            assertArrayEquals(new byte[]{9}, eingang.poll(5, TimeUnit.SECONDS));
            assertTrue(client.istVerbunden());
        }
    }
}
