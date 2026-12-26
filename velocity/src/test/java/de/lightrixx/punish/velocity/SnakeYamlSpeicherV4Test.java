package de.lightrixx.punish.velocity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SnakeYamlSpeicherV4Test {

    @Test
    @org.junit.jupiter.api.condition.EnabledOnOs(org.junit.jupiter.api.condition.OS.WINDOWS)
    void gesperrtesZielLaesstLetztenStandLesbarUndMeldetSchreibfehler() throws Exception {
        var speicher = new SnakeYamlSpeicher();
        var datei = new File(ordner, "bans.yml");
        speicher.speichern(Map.of("stand", "alt"), datei);
        var pfad = datei.toPath();
        var original = Files.readAllBytes(pfad);
        try (var sperre = java.nio.channels.FileChannel.open(pfad,
                java.nio.file.StandardOpenOption.READ, java.nio.file.StandardOpenOption.WRITE,
                com.sun.nio.file.ExtendedOpenOption.NOSHARE_DELETE);
             var lock = sperre.lock()) {
            assertThrows(IllegalStateException.class, () -> speicher.speichern(Map.of("stand", "neu"), datei));
        }
        assertArrayEquals(original, Files.readAllBytes(pfad));
        assertEquals("alt", speicher.laden(datei).get("stand"));
        try (var dateien = Files.list(ordner.toPath())) {
            assertTrue(dateien.noneMatch(p -> p.getFileName().toString().endsWith(".tmp")));
        }
        speicher.speichern(Map.of("stand", "neu"), datei);
        assertEquals("neu", speicher.laden(datei).get("stand"));
    }

    @TempDir
    File ordner;

    @Test
    void juengsteLeereSicherungVerdraengtAelterenBestand() throws Exception {
        var datei = ordner.toPath().resolve("bans.yml");
        Files.writeString(datei, "kaputt: [");
        Files.writeString(datei.resolveSibling("bans.yml.bak.1"), "{}\n");
        Files.writeString(datei.resolveSibling("bans.yml.bak.2"), "stand: alter-bann\n");

        var status = new SnakeYamlSpeicher().ladenMitStatus(datei.toFile());
        assertFalse(status.fehler());
        assertTrue(status.daten().isEmpty());
        assertEquals("{}\n", Files.readString(datei));
        try (var dateien = Files.list(ordner.toPath())) {
            assertTrue(dateien.anyMatch(pfad -> pfad.getFileName().toString().startsWith("bans.yml.corrupt-")));
        }
    }

    @Test
    void defekteHauptdateiVerdraengtLetzteGueltigeSicherungNicht() throws Exception {
        var datei = ordner.toPath().resolve("bans.yml");
        Files.writeString(datei, "kaputt: [");
        var sicherung = Files.writeString(datei.resolveSibling("bans.yml.bak.1"), "{}\n");
        var speicher = new SnakeYamlSpeicher();
        speicher.speichern(Map.of("stand", "neu"), datei.toFile());
        assertEquals("{}\n", Files.readString(sicherung));
        assertEquals(Map.of("stand", "neu"), speicher.laden(datei.toFile()));
    }

    @Test
    void defekteSicherungWirdZugunstenDerAelterenUebersprungen() throws Exception {
        var datei = ordner.toPath().resolve("bans.yml");
        Files.writeString(datei, "");
        Files.writeString(datei.resolveSibling("bans.yml.bak.1"), "id: 1\nid: 2\n");
        Files.writeString(datei.resolveSibling("bans.yml.bak.2"), "stand: aelter\n");

        assertEquals(Map.of("stand", "aelter"), new SnakeYamlSpeicher().laden(datei.toFile()));
    }

    @Test
    void migrationsLektuereSchreibtNichtsUndUnterscheidetLeerenBestand() throws Exception {
        var datei = ordner.toPath().resolve("bans.yml");
        var backup = Files.writeString(datei.resolveSibling("bans.yml.bak.1"), "stand: alt\n");
        var speicher = new SnakeYamlSpeicher();
        assertFalse(speicher.ladenOhneWiederherstellung(datei.toFile()).dateiVorhanden());
        assertFalse(Files.exists(datei));
        for (String inhalt : java.util.List.of("kaputt: [", "", "  \n", "id: 1\nid: 2\n", "[]\n")) {
            Files.writeString(datei, inhalt);
            assertTrue(speicher.ladenOhneWiederherstellung(datei.toFile()).fehler(), inhalt);
            assertEquals(inhalt, Files.readString(datei));
        }
        Files.writeString(datei, "{}\n");
        var status = speicher.ladenOhneWiederherstellung(datei.toFile());
        assertTrue(status.dateiVorhanden());
        assertFalse(status.fehler());
        assertTrue(status.daten().isEmpty());
        assertEquals("stand: alt\n", Files.readString(backup));
        try (var dateien = Files.list(ordner.toPath())) {
            assertEquals(2, dateien.count());
        }
    }

    @Test
    @DisplayName("V4-12: drei Backup-Generationen überleben (kein Single-bak.1 mehr)")
    void dreiGenerationen() throws Exception {
        SnakeYamlSpeicher speicher = new SnakeYamlSpeicher();
        File datei = new File(ordner, "mutes.yml");
        for (int i = 1; i <= 4; i++) {
            Map<String, Object> daten = new LinkedHashMap<>();
            daten.put("stand", "v" + i);
            speicher.speichern(daten, datei);
        }
        assertTrue(new File(ordner, "mutes.yml.bak.1").exists(), ".bak.1 muss existieren");
        assertTrue(new File(ordner, "mutes.yml.bak.2").exists(), ".bak.2 muss existieren");
        assertTrue(new File(ordner, "mutes.yml.bak.3").exists(), ".bak.3 muss existieren");
        File bak1Datei = new File(ordner, "mutes.yml.bak.1");
        File bak2Datei = new File(ordner, "mutes.yml.bak.2");
        File bak3Datei = new File(ordner, "mutes.yml.bak.3");
        String bak3 = Files.readString(bak3Datei.toPath());
        String bak1 = Files.readString(bak1Datei.toPath());
        assertNotEquals(bak1, bak3, ".bak.1 und .bak.3 müssen verschiedene Generationen halten");
        assertEquals("v3", String.valueOf(speicher.laden(bak1Datei).get("stand")),
                ".bak.1 muss den Stand vor dem letzten Schreibvorgang halten (v3)");
        assertEquals("v2", String.valueOf(speicher.laden(bak2Datei).get("stand")),
                ".bak.2 muss die vorletzte Generation halten (v2)");
        assertEquals("v1", String.valueOf(speicher.laden(bak3Datei).get("stand")),
                ".bak.3 muss die älteste Generation halten (v1)");
    }

    @Test
    @DisplayName("A-016: wiederholtes Überschreiben bei bestehender Datei bleibt lesbar (kein offenes Handle aufs Ziel)")
    void ueberschreibenBeiBestehenderDatei() {
        SnakeYamlSpeicher speicher = new SnakeYamlSpeicher();
        File datei = new File(ordner, "bans.yml");
        for (int i = 1; i <= 3; i++) {
            Map<String, Object> daten = new LinkedHashMap<>();
            daten.put("stand", "v" + i);
            speicher.speichern(daten, datei);
            assertEquals("v" + i, String.valueOf(speicher.laden(datei).get("stand")),
                    "Stand v" + i + " muss nach dem Schreiben lesbar sein");
        }
        assertFalse(new File(ordner, "bans.yml.tmp").exists(), "kein .tmp-Rest");
    }

    @Test
    @DisplayName("V4-12: laden nach Rotation liefert aktuellen Stand")
    void ladenNachRotation() {
        SnakeYamlSpeicher speicher = new SnakeYamlSpeicher();
        File datei = new File(ordner, "bans.yml");
        Map<String, Object> daten = new LinkedHashMap<>();
        daten.put("a", "1");
        speicher.speichern(daten, datei);
        Map<String, Object> daten2 = new LinkedHashMap<>();
        daten2.put("a", "2");
        speicher.speichern(daten2, datei);
        Map<String, Object> geladen = speicher.laden(datei);
        assertEquals("2", String.valueOf(geladen.get("a")));
    }
    @Test
    void frischesRepositoryNutztWiederhergestelltenBann() throws Exception {
        var speicher = new SnakeYamlSpeicher();
        var uuid = java.util.UUID.randomUUID();
        File datei = new File(ordner, "bans.yml");
        Map<String, Object> daten = Map.of(uuid + "|global", Map.of(
                "spieler-name", "Steve", "grund", "Test", "ausfuehrer", "Mod",
                "erstellt-am", 1L, "scope", "global"));
        speicher.speichern(daten, datei);
        speicher.speichern(daten, datei);
        Files.writeString(datei.toPath(), "kaputt: [");
        var io = new de.lightrixx.punish.storage.IoExecutor();
        try {
            var repository = new de.lightrixx.punish.storage.BanRepository(ordner, speicher, io);
            repository.laden();
            assertEquals("Steve", repository.finden(uuid,
                    de.lightrixx.punish.model.ServerScope.global()).orElseThrow().spielerName());
            assertFalse(speicher.ladenMitStatus(datei).fehler());
        } finally {
            io.herunterfahren(5, java.util.concurrent.TimeUnit.SECONDS);
        }
    }
}
