package de.lightrixx.punish.bridge;

import de.lightrixx.punish.model.VerstossStufe;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BridgeKonfigurationsGrenzenTest {

    @TempDir
    Path temp;

    private BridgeKonfiguration laden(String text) throws Exception {
        Files.createDirectories(temp.resolve("config"));
        Files.writeString(temp.resolve("config/general.yml"), text);
        var plugin = mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(temp.toFile());
        var config = new BridgeKonfiguration(plugin);
        config.laden();
        return config;
    }

    @Test
    void fehlerhafteHauptdateiErsetztDieLokaleKonfigurationNicht() throws Exception {
        var config = laden("netzwerk:\n  server-name: lobby\n");
        assertEquals("lobby", config.serverName());
        Files.writeString(temp.resolve("config/general.yml"), "netzwerk: [");
        assertThrows(IllegalStateException.class, config::laden);
        assertEquals("lobby", config.serverName());
    }

    @Test
    void uebergrossePunktgrenzenWerdenNichtZuEins() throws Exception {
        var config = laden("""
                verstoesse:
                  max-punkte: 4294967297
                  stufen:
                    medium:
                      punkte: 4294967297
                """);
        assertEquals(6, config.verstoesseMaxPunkte());
        assertEquals(6, config.limitSnapshot().maxPunkte());
        assertEquals(VerstossStufe.MEDIUM.standardPunkte(), config.verstossStufenPunkte(VerstossStufe.MEDIUM));
    }

    @Test
    void bisherigeSpeichereinstellungenBleibenLesbar() throws Exception {
        var config = laden("""
                speicher:
                  typ: mysql
                  migration-beim-start: false
                  mysql:
                    port: 3307
                    pool-max: 8
                """);
        assertEquals(de.lightrixx.punish.storage.mysql.SpeicherTyp.MYSQL, config.speicherTyp());
        assertFalse(config.speicherMigration());
        var mysql = config.mysqlKonfiguration();
        assertEquals(3307, mysql.port());
        assertEquals(8, mysql.poolMax());
    }

    @Test
    void uebergrosserDirektPortWirdAbgelehnt() throws Exception {
        var config = laden("netzwerk:\n  direkt:\n    port: 4294993250\n");
        assertEquals(-1, config.direktPort());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"port: 4294970602", "pool-max: 4294967306"})
    void uebergrosseMysqlZahlenWerdenAbgelehnt(String einstellung) throws Exception {
        var config = laden("speicher:\n  mysql:\n    " + einstellung + "\n");
        assertThrows(IllegalArgumentException.class, config::mysqlKonfiguration);
    }
}
