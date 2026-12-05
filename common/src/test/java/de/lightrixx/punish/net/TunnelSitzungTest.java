package de.lightrixx.punish.net;

import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import static org.junit.jupiter.api.Assertions.*;

class TunnelSitzungTest {
    static final String SECRET = "isoliertes-test-secret-256-bit-bitte-zufaellig";
    static TunnelSitzung sitzung(boolean proxy) { return sitzung(proxy, SECRET); }
    static TunnelSitzung sitzung(boolean proxy, String secret) {
        return new TunnelSitzung(proxy, "lobby", TunnelSignatur.schluesselAus(secret,
                TunnelSignatur.Richtung.PROXY_ZU_BRIDGE), TunnelSignatur.schluesselAus(secret,
                TunnelSignatur.Richtung.BRIDGE_ZU_PROXY));
    }
    static byte[][] verbinden(TunnelSitzung p, TunnelSitzung b) throws IOException {
        byte[] an = b.beginnen();
        byte[] challenge = p.empfangen(an).antwort();
        byte[] beweis = b.empfangen(challenge).antwort();
        var angenommen = p.empfangen(beweis);
        assertTrue(angenommen.verbunden());
        byte[] ack = angenommen.antwort();
        assertTrue(b.empfangen(ack).verbunden());
        return new byte[][]{an, challenge, beweis, ack};
    }
    @Test void frischeSitzungIstBeidseitigBestaetigtUndVerschluesselt() throws Exception {
        var p = sitzung(true); var b = sitzung(false);
        assertThrows(IOException.class, () -> b.senden(new byte[]{1}));
        verbinden(p, b);
        byte[] nachricht = "Sensible Moderationsdaten".getBytes(StandardCharsets.UTF_8);
        byte[] geheim = b.senden(nachricht);
        assertFalse(new String(geheim, StandardCharsets.ISO_8859_1).contains("Moderationsdaten"));
        assertArrayEquals(nachricht, p.empfangen(geheim).paket());
        assertArrayEquals(nachricht, b.empfangen(p.senden(nachricht)).paket());
        assertThrows(IOException.class, () -> p.empfangen(geheim));
        assertThrows(IOException.class, () -> b.empfangen(geheim));
    }
    @Test void aufgezeichneterHandshakeUndBefehlFunktionierenNachProxyNeustartNicht() throws Exception {
        var p = sitzung(true); var b = sitzung(false);
        byte[][] alt = verbinden(p, b);
        byte[] befehl = b.senden(Protokoll.befehlAusfuehren(java.util.UUID.randomUUID(), "ban Ziel 7d Grund"));
        assertNotNull(p.empfangen(befehl).paket());
        var neu = sitzung(true);
        assertNotNull(neu.empfangen(alt[0]).antwort());
        assertThrows(IOException.class, () -> neu.empfangen(alt[2]));
        assertFalse(neu.istBereit());
        assertThrows(IOException.class, () -> neu.empfangen(befehl));
        verbinden(neu, b);
        assertThrows(IOException.class, () -> neu.empfangen(befehl));
        assertNotNull(neu.empfangen(b.senden(new byte[]{7})).paket());
    }
    @Test void helloRefreshUndVieleAnmeldungenGebenKeineAltenPaketeFrei() throws Exception {
        var p = sitzung(true); var b = sitzung(false);
        byte[][] alt = verbinden(p, b);
        byte[] befehl = b.senden(new byte[]{9});
        p.empfangen(befehl);
        p.empfangen(b.senden(Protokoll.hello("lobby")));
        assertThrows(IOException.class, () -> p.empfangen(befehl));
        for (int i = 0; i < 140; i++) { p.empfangen(alt[0]); }
        assertThrows(IOException.class, () -> p.empfangen(alt[2]));
        assertThrows(IOException.class, () -> p.empfangen(befehl));
        assertNotNull(p.empfangen(b.senden(new byte[]{10})).paket());
    }
    @Test void alteBestaetigungKannBridgeNichtAufAlteSitzungZuruecksetzen() throws Exception {
        var p = sitzung(true); var b = sitzung(false);
        byte[][] alt = verbinden(p, b);
        b.beginnen();
        assertThrows(IOException.class, () -> b.empfangen(alt[1]));
        assertThrows(IOException.class, () -> b.empfangen(alt[3]));
        verbinden(p, b);
        byte[] geheim = p.senden(new byte[]{4});
        geheim[geheim.length - 1] ^= 1;
        assertThrows(IOException.class, () -> b.empfangen(geheim));
        assertNotNull(b.empfangen(p.senden(new byte[]{5})).paket());
    }
    @Test void falschesBackendSecretUndUnsignierteAnmeldungWerdenAbgewiesen() throws Exception {
        var p = sitzung(true);
        assertThrows(IOException.class, () -> p.empfangen(sitzung(false, "anderes-geheimes-test-secret").beginnen()));
        byte[] roh = sitzung(false).beginnen();
        assertEquals("lobby", TunnelSitzung.anmeldeName(roh));
        roh[roh.length - 1] ^= 1;
        assertThrows(IOException.class, () -> p.empfangen(roh));
        assertFalse(p.istBereit());
    }
    @Test void abgeschnitteneUndZufaelligeRahmenBleibenBegrenzt() throws Exception {
        var p = sitzung(true); var b = sitzung(false);
        byte[][] handshake = verbinden(p, b);
        byte[] daten = b.senden(new byte[]{2, 4, 6});
        for (byte[] rahmen : new byte[][]{handshake[0], handshake[2], daten}) {
            for (int ende = 0; ende < rahmen.length; ende++) {
                byte[] kurz = java.util.Arrays.copyOf(rahmen, ende);
                assertThrows(IOException.class, () -> p.empfangen(kurz));
            }
        }
        var zufall = new Random(847264);
        for (int i = 0; i < 1000; i++) {
            byte[] roh = new byte[zufall.nextInt(512)]; zufall.nextBytes(roh);
            assertThrows(IOException.class, () -> p.empfangen(roh));
        }
        assertNotNull(p.empfangen(daten).paket());
    }
}
