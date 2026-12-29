package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.ProxyServer;
import de.lightrixx.punish.model.VerstossStufe;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class KonfigurationsGrenzenTest {

    @TempDir
    Path temp;

    private VelocityKonfiguration laden(String text) throws Exception {
        Files.createDirectories(temp.resolve("config"));
        Files.writeString(temp.resolve("config/general.yml"), text);
        var config = new VelocityKonfiguration(mock(ProxyServer.class), temp.toFile());
        config.laden();
        return config;
    }

    @Test
    void uebergrossePunktgrenzeIstImSnapshotNichtPloetzlichEins() throws Exception {
        var config = laden("verstoesse:\n  max-punkte: 4294967297\n");
        assertEquals(6, config.verstoesseMaxPunkte());
        assertEquals(6, config.limitSnapshot().maxPunkte());
    }

    @Test
    void uebergrosseStufenpunkteVerwendenDenStandard() throws Exception {
        var config = laden("verstoesse:\n  stufen:\n    medium:\n      punkte: 4294967297\n");
        assertEquals(VerstossStufe.MEDIUM.standardPunkte(), config.verstossStufenPunkte(VerstossStufe.MEDIUM));
    }

    @Test
    void uebergrosseChatfilterSchwelleWirdNichtZuEinemTreffer() throws Exception {
        var config = laden("""
            chatfilter:
              staffel:
                - {anzahl: 4294967297, aktion: warn}
                - {anzahl: 10, aktion: warn}
            """);
        assertTrue(config.chatfilterStaffel().isEmpty(),
                "Eine ungültige Staffel darf beim Erststart auch nicht teilweise sanktionieren.");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"", ", dauer: null", ", dauer: falsch", ", dauer: 0s"})
    void muteOhneGueltigeDauerBleibtBeimErststartAus(String dauer) throws Exception {
        var config = laden("chatfilter:\n  staffel:\n    - {anzahl: 1, aktion: mute" + dauer + "}\n");
        assertTrue(config.chatfilterStaffel().isEmpty());
    }

    @Test
    void staffelBehaeltLetztenGueltigenStandUndErlaubtExplizitesAbschalten() throws Exception {
        var config = laden("""
            limits:
              mute-max-minuten: 5
            chatfilter:
              staffel:
                - {anzahl: 2, aktion: mute, dauer: 10m}
            """);
        var gueltig = config.chatfilterStaffel();
        assertEquals(1, gueltig.size());
        assertEquals(300_000L, gueltig.getFirst().dauerMillis());

        Files.writeString(temp.resolve("config/general.yml"),
                "chatfilter:\n  staffel:\n    - {anzahl: 1, aktion: mute}\n");
        config.laden();
        assertEquals(gueltig, config.chatfilterStaffel());

        Files.writeString(temp.resolve("config/general.yml"), "chatfilter:\n  staffel: []\n");
        config.laden();
        assertTrue(config.chatfilterStaffel().isEmpty());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"port: 4294970602", "pool-max: 4294967306"})
    void uebergrosseMysqlZahlenWerdenAbgelehnt(String einstellung) throws Exception {
        var config = laden("speicher:\n  mysql:\n    " + einstellung + "\n");
        assertThrows(IllegalArgumentException.class, config::mysqlKonfiguration);
    }

    @Test
    void leereVpnListeneintraegeDeaktivierenDenSchutzNicht() throws Exception {
        var config = laden("""
            vpn-schutz:
              quellen:
                -
                - "https://raw.githubusercontent.com/test/list/main/ips.txt"
              routing-quellen:
                -
              freigaben:
                -
                - "203.0.113.7/32"
            """);
        assertEquals(List.of("https://raw.githubusercontent.com/test/list/main/ips.txt"),
                config.vpnSchutzQuellen());
        assertEquals(List.of(), config.vpnSchutzRoutingQuellen());
        assertEquals(List.of("203.0.113.7/32"), config.vpnSchutzFreigaben());
    }

    @Test
    void alsTextGeschriebeneSpeicherSchalterWerdenGelesen() throws Exception {
        var config = laden("""
            speicher:
              migration-beim-start: "false"
              mysql:
                use-ssl: "true"
            """);
        assertFalse(config.speicherMigration());
        assertTrue(config.mysqlKonfiguration().useSsl());

        var wahr = laden("speicher:\n  migration-beim-start: \"true\"\n");
        assertTrue(wahr.speicherMigration());

        var ungueltig = laden("speicher:\n  migration-beim-start: \"vielleicht\"\n");
        assertFalse(ungueltig.speicherMigration());
    }

    @Test
    void leereWerteInModerationsabschnittenBleibenLesbar() throws Exception {
        var config = laden("""
            strafkatalog:
              regeln:
                spam:
                  grund:
            discord:
              aktiv:
            """);
        assertDoesNotThrow(() -> { config.strafkatalogRegeln(); });
        var discord = config.moderationsAbschnitt("discord");
        assertTrue(discord.containsKey("aktiv"));
        assertNull(discord.get("aktiv"));
    }
}
