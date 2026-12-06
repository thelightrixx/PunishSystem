package de.lightrixx.punish.bridge;

import de.lightrixx.punish.storage.BukkitYamlSpeicher;
import de.lightrixx.punish.storage.YamlUtil;
import org.bukkit.Bukkit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mockStatic;

class BukkitYamlLadeFehlerTest {

    @Test
    void nichtLesbarerCacheWirdAlsFehlerGemeldet(@TempDir Path ordner) throws Exception {
        // Ein Verzeichnis an der Dateistelle erzeugt auf allen Plattformen
        // einen Lesefehler, auch bei weitreichenden Rechten des Testprozesses.
        var datei = Files.createDirectory(ordner.resolve("cache.yml"));
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getLogger).thenReturn(java.util.logging.Logger.getAnonymousLogger());

            var status = new BukkitYamlSpeicher(new YamlUtil()).ladenMitStatus(datei.toFile());

            assertTrue(status.dateiVorhanden());
            assertTrue(status.fehler());
            assertTrue(Files.isDirectory(datei));
        }
    }

    @Test
    void unlesbarerCacheBleibtAuchMitGueltigemBackupAlsFehlerMarkiert(@TempDir Path ordner) throws Exception {
        var datei = Files.writeString(ordner.resolve("cache.yml"), "spieler: [kaputt\n");
        Files.writeString(ordner.resolve("cache.yml.bak.1"), "spieler: Max\n");

        var status = new YamlUtil().ladenMitStatus(datei.toFile());

        assertTrue(status.fehler());
        assertEquals("Max", status.konfiguration().getString("spieler"));
        assertEquals("spieler: Max\n", Files.readString(datei));
    }

    @Test
    void defektesBackupUeberschreibtDenOriginalbestandNicht(@TempDir Path ordner) throws Exception {
        String original = "spieler: [kaputt\n";
        var datei = Files.writeString(ordner.resolve("cache.yml"), original);
        Files.writeString(ordner.resolve("cache.yml.bak.1"), "spieler: [ebenfalls-kaputt\n");

        var status = new YamlUtil().ladenMitStatus(datei.toFile());

        assertTrue(status.fehler());
        assertEquals(original, Files.readString(datei));
    }
}
