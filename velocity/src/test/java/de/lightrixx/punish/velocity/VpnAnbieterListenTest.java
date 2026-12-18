package de.lightrixx.punish.velocity;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VpnAnbieterListenTest {

    private static final String BASIS_URL = "https://raw.githubusercontent.com/disposable/cloud-ip-ranges/master/csv/";
    private static final URI QUELLE = URI.create(BASIS_URL + "mullvad.csv");
    private static final String KOPFZEILE = "Type,Address,RetiredAt\n";

    @Test
    void registriertDieNeunAnbieterInFesterReihenfolge() {
        var dateien = List.of("expressvpn", "cyberghost", "nordvpn", "surfshark", "protonvpn",
                "mullvad", "private-internet-access", "windscribe", "ipvanish");
        assertEquals(dateien.stream().map(anbieter -> BASIS_URL + anbieter + ".csv").toList(),
                List.copyOf(VpnAnbieterListen.ANBIETER.keySet()));
        assertThrows(UnsupportedOperationException.class, () -> VpnAnbieterListen.ANBIETER.clear());
    }

    @Test
    void uebernimmtAktiveIpv4UndIpv6AdressenUndUeberspringtAusgemusterte() throws IOException {
        byte[] daten = bytes("Type,Address,RetiredAt\r\n"
                + "IPv4,192.0.2.1/32,\r\n"
                + "IPv4,192.0.2.2/32,2026-12-05T06:18:58.563131+00:00\r\n"
                + "\r\n"
                + "IPv6,2001:db8::1/128,");
        assertArrayEquals(bytes("192.0.2.1/32\n2001:db8::1/128\n"),
                VpnAnbieterListen.aktiveAdressen(QUELLE, daten));
    }

    @Test
    void verarbeitetAusschliesslichExaktRegistrierteUrls() throws IOException {
        byte[] daten = bytes("192.0.2.1\n");
        assertSame(daten, VpnAnbieterListen.aktiveAdressen(URI.create(QUELLE + "?test"), daten));
        assertSame(daten, VpnAnbieterListen.aktiveAdressen(URI.create(BASIS_URL + "andere.csv"), daten));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "IPv4,192.0.2.2/24,",
            "IPv6,2001:db8::/64,",
            "IPv4,2001:db8::1/128,",
            "IPv6,192.0.2.2/32,",
            "IPv4,192.0.2.2/32",
            "IPv4,192.0.2.2/32,,",
            "IPv4,192.0.2.2/32,gestern",
            "CIDR,192.0.2.2/32,"
    })
    void verwirftDieGesamteListeBeiFehlerhaftenZeilen(String zeile) {
        byte[] daten = bytes(KOPFZEILE + "IPv4,192.0.2.1/32,\n" + zeile);
        assertThrows(IOException.class, () -> VpnAnbieterListen.aktiveAdressen(QUELLE, daten));
    }

    @Test
    void verlangtEineKopfzeileUndMindestensEineAktiveAdresse() {
        assertThrows(IOException.class,
                () -> VpnAnbieterListen.aktiveAdressen(QUELLE, bytes("IPv4,192.0.2.1/32,\n")));
        assertThrows(IOException.class, () -> VpnAnbieterListen.aktiveAdressen(QUELLE,
                bytes(KOPFZEILE + "IPv4,192.0.2.1/32,2026-12-05T06:18:58Z\n")));
    }

    @Test
    void begrenztBytesZeilenUndZeilenlaenge() {
        var gueltigerAnfang = KOPFZEILE + "IPv4,192.0.2.1/32,\n";
        assertThrows(IOException.class,
                () -> VpnAnbieterListen.aktiveAdressen(QUELLE, new byte[8 * 1024 * 1024 + 1]));
        assertThrows(IOException.class, () -> VpnAnbieterListen.aktiveAdressen(QUELLE,
                bytes(gueltigerAnfang + "\n".repeat(249_999))));
        assertThrows(IOException.class, () -> VpnAnbieterListen.aktiveAdressen(QUELLE,
                bytes(gueltigerAnfang + " ".repeat(513))));
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
