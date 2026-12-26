package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.ProxyServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;

class VpnQuellenMigrationTest {

    @TempDir Path ordner;

    @ParameterizedTest
    @ValueSource(ints = {3, 4, 14})
    void ergaenztHistorischeStandardlistenBeimLadenUndSpeichertDasErgebnis(int anzahl) throws IOException {
        var alt = VpnBlocklistenDienst.BISHERIGE_QUELLEN.subList(0, anzahl);
        Path datei = schreibeGeneral("""
                vpn-schutz:
                  aktiv: false
                  modus: ausgewogen
                """ + "  quellen: " + yamlListe(alt) + "\n" + """
                  routing-quellen: ['https://example.test/routing.txt']
                  freigaben: ['192.0.2.1/32']
                  eigener-wert: beibehalten
                """);

        var konfiguration = new VelocityKonfiguration(mock(ProxyServer.class), ordner.toFile());
        konfiguration.laden();

        assertEquals(VpnBlocklistenDienst.STANDARD_QUELLEN, konfiguration.vpnSchutzQuellen());
        assertEquals(List.of("https://example.test/routing.txt"), konfiguration.vpnSchutzRoutingQuellen());
        assertEquals(List.of("192.0.2.1/32"), konfiguration.vpnSchutzFreigaben());
        assertEquals("ausgewogen", konfiguration.vpnSchutzModus());
        assertFalse(konfiguration.vpnSchutzAktiv());
        var gespeichert = leseVpnAbschnitt(datei);
        assertEquals(VpnBlocklistenDienst.STANDARD_QUELLEN, gespeichert.get("quellen"));
        assertEquals("beibehalten", gespeichert.get("eigener-wert"));

        String stand = Files.readString(datei);
        konfiguration.laden();
        assertEquals(stand, Files.readString(datei));
        assertEquals(VpnBlocklistenDienst.STANDARD_QUELLEN, konfiguration.vpnSchutzQuellen());
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "'false'"})
    void respektiertOptOutAlsBooleanOderText(String option) throws IOException {
        var alt = VpnBlocklistenDienst.BISHERIGE_QUELLEN;
        Path datei = schreibeGeneral("vpn-schutz:\n  standardquellen-ergaenzen: " + option
                + "\n  quellen: " + yamlListe(alt) + "\n");

        var konfiguration = new VelocityKonfiguration(mock(ProxyServer.class), ordner.toFile());
        konfiguration.laden();
        assertEquals(alt, konfiguration.vpnSchutzQuellen());
        assertEquals(alt, leseVpnAbschnitt(datei).get("quellen"));
    }

    @Test
    void laesstEigeneUmgeordneteUndLeereListenUnveraendert() throws IOException {
        var alt = VpnBlocklistenDienst.BISHERIGE_QUELLEN;
        var umgeordnet = new ArrayList<>(alt);
        Collections.swap(umgeordnet, 0, 1);
        var eigene = new ArrayList<>(alt);
        eigene.set(0, "https://raw.githubusercontent.com/test/eigene/main/vpn.txt");

        var konfiguration = new VelocityKonfiguration(mock(ProxyServer.class), ordner.toFile());
        for (List<String> quellen : List.of(umgeordnet, eigene, List.<String>of())) {
            Path datei = schreibeGeneral("vpn-schutz:\n  quellen: " + yamlListe(quellen) + "\n");
            konfiguration.laden();
            assertEquals(quellen, konfiguration.vpnSchutzQuellen());
            assertEquals(quellen, leseVpnAbschnitt(datei).get("quellen"));
        }
    }

    @Test
    void ergaenztKeineRoutingQuellenBeiGemeinsamerYamlListe() throws IOException {
        var alt = VpnBlocklistenDienst.BISHERIGE_QUELLEN.subList(0, 3);
        schreibeGeneral("vpn-schutz:\n  quellen: &quellen " + yamlListe(alt) + "\n  routing-quellen: *quellen\n");

        var konfiguration = new VelocityKonfiguration(mock(ProxyServer.class), ordner.toFile());
        konfiguration.laden();
        assertEquals(VpnBlocklistenDienst.STANDARD_QUELLEN, konfiguration.vpnSchutzQuellen());
        assertEquals(alt, konfiguration.vpnSchutzRoutingQuellen());
    }

    private Path schreibeGeneral(String inhalt) throws IOException {
        Path configOrdner = Files.createDirectories(ordner.resolve("config"));
        return Files.writeString(configOrdner.resolve("general.yml"), inhalt);
    }

    private static Map<?, ?> leseVpnAbschnitt(Path datei) throws IOException {
        var wurzel = (Map<?, ?>) KonfigurationsDateien.safeYaml().load(Files.readString(datei));
        return (Map<?, ?>) wurzel.get("vpn-schutz");
    }

    private static String yamlListe(List<String> quellen) {
        return "[" + String.join(", ", quellen) + "]";
    }
}
