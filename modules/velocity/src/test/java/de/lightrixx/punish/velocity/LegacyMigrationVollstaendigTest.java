package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.ProxyServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.yaml.snakeyaml.Yaml;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

class LegacyMigrationVollstaendigTest {

    @TempDir
    Path temp;

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"config.yml", "config/messages.yml"})
    void lesefehlerErhaeltLegacyUndBeschaedigteDatei(String ziel) throws Exception {
        var legacy = Files.writeString(temp.resolve("config.yml"), "prefix: Eigen\nmessages:\n  test: Alt\n");
        Files.createDirectories(temp.resolve("config"));
        var beschaedigt = Files.writeString(temp.resolve(ziel), "messages: [\n");
        var config = new VelocityKonfiguration(mock(ProxyServer.class), temp.toFile());
        assertThrows(IllegalStateException.class, config::laden);
        assertTrue(Files.isRegularFile(legacy));
        assertEquals("messages: [\n", Files.readString(beschaedigt));
    }

    @Test
    void blockierterConfigOrdnerErhaeltLegacyAuchOhneBekannteSchluessel() throws Exception {
        var legacy = Files.writeString(temp.resolve("config.yml"), "eigen: Wert\n");
        var blocker = Files.writeString(temp.resolve("config"), "blockiert");
        var config = new VelocityKonfiguration(mock(ProxyServer.class), temp.toFile());

        assertThrows(IllegalStateException.class, config::laden);

        assertEquals("eigen: Wert\n", Files.readString(legacy));
        assertEquals("blockiert", Files.readString(blocker));
    }

    @Test
    void schreibfehlerErhaeltLegacyUndErlaubtWiederanlauf() throws Exception {
        var legacy = Files.writeString(temp.resolve("config.yml"),
                "prefix: 'Eigen'\nmessages:\n  test: 'Eigener Text'\nscreens:\n  test: 'Bild'\nbroadcasts:\n  test: 'Meldung'\n");
        var blocker = Files.createDirectories(temp.resolve("config/messages.yml"));
        var kind = Files.writeString(blocker.resolve("blockiert"), "Test");
        var config = new VelocityKonfiguration(mock(ProxyServer.class), temp.toFile());

        assertThrows(IllegalStateException.class, config::laden);
        assertTrue(Files.isRegularFile(legacy));
        Files.delete(kind);
        Files.delete(blocker);
        config.laden();
        assertEquals("Eigen", config.praefix());
        assertEquals("Eigener Text", config.nachricht("test"));
        assertTrue(Files.isRegularFile(temp.resolve("config.yml.vor-config-split.bak")));
    }

    @Test
    void migrationErhaeltStrafkatalogUndDiscord() throws Exception {
        String legacy = """
                strafkatalog:
                  regeln:
                    spam:
                      grund: Wiederholter Spam
                      stufen:
                        - befehl: warn
                discord:
                  aktiv: true
                  ereignisse: [report]
                """;
        Files.writeString(temp.resolve("config.yml"), legacy, StandardCharsets.UTF_8);
        var config = new VelocityKonfiguration(mock(ProxyServer.class), temp.toFile());

        config.migriereLegacyFallsNoetig();

        Map<?, ?> erwartet = new Yaml().load(legacy);
        Map<?, ?> migriert = new Yaml().load(Files.readString(temp.resolve("config/general.yml"), StandardCharsets.UTF_8));
        assertEquals(erwartet.get("strafkatalog"), migriert.get("strafkatalog"));
        assertEquals(erwartet.get("discord"), migriert.get("discord"));
        assertTrue(Files.isRegularFile(temp.resolve("config.yml.vor-config-split.bak")));
    }

    @Test
    void migrationErhaeltDatenschutzUndRangGewicht() throws Exception {
        Path daten = temp.resolve("daten");
        Files.createDirectories(daten);
        Files.writeString(daten.resolve("config.yml"), """
                datenschutz:
                  ip-aufbewahrung-tage: 7
                rang-gewicht:
                  vip: 50
                limits:
                  max-ban: 30d
                """, StandardCharsets.UTF_8);

        VelocityKonfiguration konfiguration = new VelocityKonfiguration(mock(ProxyServer.class), daten.toFile());
        konfiguration.migriereLegacyFallsNoetig();

        Path general = daten.resolve("config/general.yml");
        assertTrue(Files.isRegularFile(general), "general.yml muss angelegt werden");
        Object geladen = new Yaml().load(Files.readString(general, StandardCharsets.UTF_8));
        Map<?, ?> karte = assertInstanceOf(Map.class, geladen);
        assertEquals(Map.of("ip-aufbewahrung-tage", 7), karte.get("datenschutz"));
        assertEquals(Map.of("vip", 50), karte.get("rang-gewicht"));
        assertEquals(Map.of("max-ban", "30d"), karte.get("limits"));
    }
}
