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
        var config = laden("chatfilter:\n  staffel:\n    - {anzahl: 4294967297, aktion: warn}\n"
                + "    - {anzahl: 10, aktion: warn}\n");
        assertEquals(List.of(10), config.chatfilterStaffel().stream()
                .map(ChatfilterStaffelService.Stufe::anzahl).toList());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"port: 4294970602", "pool-max: 4294967306"})
    void uebergrosseMysqlZahlenWerdenAbgelehnt(String einstellung) throws Exception {
        var config = laden("speicher:\n  mysql:\n    " + einstellung + "\n");
        assertThrows(IllegalArgumentException.class, config::mysqlKonfiguration);
    }
}
