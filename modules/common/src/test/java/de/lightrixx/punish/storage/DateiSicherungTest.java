package de.lightrixx.punish.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DateiSicherungTest {

    @TempDir
    File temp;

    @Test
    void bootErzeugtKeineKopieVonChatprueftexten() throws Exception {
        var datei = temp.toPath().resolve("chatfilter-pruefung.yml");
        Files.writeString(datei, "text: Testmarker");
        assertEquals(0, DateiSicherung.snapshotOrdnerFuerBoot(temp));
        assertFalse(Files.exists(datei.resolveSibling("chatfilter-pruefung.yml.pre-boot.bak")));
        assertEquals("text: Testmarker", Files.readString(datei));
    }

    @Test
    void abbruchNachJederDateiLaesstQuelleUndErmoeglichtWiederanlauf() throws Exception {
        var quelle = Files.createDirectory(temp.toPath().resolve("alt"));
        var config = Files.createDirectory(quelle.resolve("config"));
        Files.writeString(config.resolve("general.yml"), "einstellung: alt\n");
        Files.writeString(quelle.resolve("bans.yml"), "{}\n");
        Files.createDirectory(quelle.resolve("leerer-ordner"));
        var ziel = Files.createDirectory(temp.toPath().resolve("neu"));
        for (int dateiNummer : new int[]{1, 2}) {
            var kopierteDateien = new AtomicInteger();
            assertThrows(IOException.class, () -> DateiSicherung.uebernehmeLegacyOrdner(quelle, ziel, (von, nach) -> {
                Files.copy(von, nach);
                if (kopierteDateien.incrementAndGet() == dateiNummer) {
                    throw new IOException("Kopierabbruch nach Datei " + dateiNummer);
                }
            }));
            try (var eintraege = Files.list(ziel)) {
                assertEquals(0, eintraege.count());
            }
            assertEquals("einstellung: alt\n", Files.readString(config.resolve("general.yml")));
        }

        assertTrue(DateiSicherung.uebernehmeLegacyOrdner(quelle, ziel));
        assertEquals("einstellung: alt\n", Files.readString(ziel.resolve("config/general.yml")));
        assertEquals("{}\n", Files.readString(ziel.resolve("bans.yml")));
        assertTrue(Files.isDirectory(ziel.resolve("leerer-ordner")));
        assertTrue(Files.isRegularFile(ziel.resolve(".punishsystem-legacy-uebernahme")));
        assertTrue(Files.isRegularFile(quelle.resolve("bans.yml")));
        Files.writeString(ziel.resolve("bans.yml"), "stand: neuer\n");
        assertFalse(DateiSicherung.uebernehmeLegacyOrdner(quelle, ziel));
        assertEquals("stand: neuer\n", Files.readString(ziel.resolve("bans.yml")));
    }

    @Test
    void gesperrteOrdnerkopieKommtNachFreigabeAnAberErsetztKeinNeuesZiel() throws Exception {
        var kopie = Files.createDirectory(temp.toPath().resolve("kopie"));
        Files.writeString(kopie.resolve("daten"), "alt");
        var ziel = temp.toPath().resolve("neu");
        var versuche = new AtomicInteger();
        DateiSicherung.aktiviereOrdner(kopie, ziel, (von, nach) -> {
            if (versuche.incrementAndGet() == 1) {
                throw new java.nio.file.AccessDeniedException(von.toString());
            }
            Files.move(von, nach, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        });
        assertEquals("alt", Files.readString(ziel.resolve("daten")));
        assertFalse(Files.exists(kopie));

        assertThrows(IOException.class, () -> DateiSicherung.aktiviereOrdner(ziel, kopie, (von, nach) -> {
            Files.writeString(nach, "fremd", java.nio.file.StandardOpenOption.CREATE_NEW);
            throw new java.nio.file.AccessDeniedException(von.toString());
        }));
        assertEquals("fremd", Files.readString(kopie));
        assertEquals("alt", Files.readString(ziel.resolve("daten")));
    }

    @Test
    void abweichendeKopieWirdNichtAktiviert() throws Exception {
        var quelle = Files.createDirectory(temp.toPath().resolve("alt"));
        Files.writeString(quelle.resolve("bans.yml"), "{}\n");
        var ziel = temp.toPath().resolve("neu");
        assertThrows(IOException.class, () -> DateiSicherung.uebernehmeLegacyOrdner(quelle, ziel,
                (von, nach) -> Files.writeString(nach, "falscher Inhalt")));
        assertFalse(Files.exists(ziel));
        assertEquals("{}\n", Files.readString(quelle.resolve("bans.yml")));
    }

    @Test
    void kurzzeitigeTextdateisperreErlaubtErneutenAustausch() throws IOException {
        var ziel = Files.writeString(temp.toPath().resolve("wortliste.txt"), "alt");
        var quelle = Files.writeString(temp.toPath().resolve("wortliste.part"), "neu");
        var versuche = new AtomicInteger();
        DateiSicherung.ersetzeTextdatei(quelle, ziel, "alt", (von, nach) -> {
            if (versuche.incrementAndGet() == 1) {
                throw new java.nio.file.AccessDeniedException(nach.toString());
            }
            Files.move(von, nach, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        });
        assertEquals("neu", Files.readString(ziel));
        assertFalse(Files.exists(quelle));
    }

    @Test
    void aenderungWaehrendDateisperreBleibtErhalten() throws IOException {
        String alt = "x".repeat(8192) + "alt";
        var ziel = Files.writeString(temp.toPath().resolve("general.yml"), alt);
        var quelle = Files.writeString(temp.toPath().resolve("general.tmp"), "neu");
        var versuche = new AtomicInteger();
        assertThrows(IOException.class, () -> DateiSicherung.ersetzeTextdatei(quelle, ziel, alt, (von, nach) -> {
            versuche.incrementAndGet();
            Files.writeString(nach, alt + " ergänzt");
            throw new java.nio.file.AccessDeniedException(nach.toString());
        }));
        assertEquals(1, versuche.get());
        assertEquals(alt + " ergänzt", Files.readString(ziel));
    }

    @Test
    void configAbgleichSichertOriginalUndSchreibtNurBeiAenderungen() throws Exception {
        var datei = Files.writeString(temp.toPath().resolve("general.yml"), "alt: true\n");
        assertTrue(DateiSicherung.aktualisiereKonfiguration(datei, "alt: true\n", "alt: true\nneu: 7\n"));
        assertEquals("alt: true\n", Files.readString(temp.toPath().resolve("general.yml.vor-config-update.bak")));
        assertFalse(DateiSicherung.aktualisiereKonfiguration(datei, "alt: true\nneu: 7\n", "alt: true\nneu: 7\n"));
        assertEquals("alt: true\n", Files.readString(temp.toPath().resolve("general.yml.vor-config-update.bak")));
    }

    @Test
    void configAbgleichUeberschreibtKeineZwischenzeitlicheAenderung() throws Exception {
        var datei = Files.writeString(temp.toPath().resolve("general.yml"), "angepasst: true\n");
        assertThrows(java.io.IOException.class,
                () -> DateiSicherung.aktualisiereKonfiguration(datei, "alt: true\n", "neu: true\n"));
        assertEquals("angepasst: true\n", Files.readString(datei));
    }

    @Test
    void configAbgleichBrichtBeiFehlgeschlagenerSicherungOhneDateiaenderungAb() throws Exception {
        var datei = Files.writeString(temp.toPath().resolve("general.yml"), "alt: true\n");
        var backup = Files.createDirectory(temp.toPath().resolve("general.yml.vor-config-update.bak"));
        Files.writeString(backup.resolve("belegt"), "beibehalten");
        assertThrows(java.io.IOException.class,
                () -> DateiSicherung.aktualisiereKonfiguration(datei, "alt: true\n", "neu: true\n"));
        assertEquals("alt: true\n", Files.readString(datei));
        try (var dateien = Files.list(temp.toPath())) {
            assertTrue(dateien.noneMatch(p -> p.getFileName().toString().endsWith(".tmp")));
        }
    }

    @Test
    void bootBackupSichertZweiGenerationenDerSpielerdateien() throws Exception {
        var dateien = new java.util.ArrayList<java.nio.file.Path>();
        for (String name : java.util.List.of("warns", "verstoesse", "notizen")) {
            var ordner = Files.createDirectory(temp.toPath().resolve(name));
            dateien.add(Files.writeString(ordner.resolve(java.util.UUID.randomUUID() + ".yml"), "stand: alt"));
        }
        assertEquals(3, DateiSicherung.snapshotOrdnerFuerBoot(temp));
        for (var datei : dateien) {
            Files.writeString(datei, "stand: neu");
        }
        assertEquals(3, DateiSicherung.snapshotOrdnerFuerBoot(temp));
        for (var datei : dateien) {
            assertEquals("stand: neu", Files.readString(datei.resolveSibling(datei.getFileName() + ".pre-boot.bak")));
            assertEquals("stand: alt", Files.readString(datei.resolveSibling(datei.getFileName() + ".pre-boot.bak.1")));
        }
    }

    @Test
    void bootBackupSichertHistoryUndArchiv() throws Exception {
        File geschichte = new File(temp, "history");
        File archiv = new File(geschichte, "archive");
        assertTrue(archiv.mkdirs(), "Archivordner muss anlegbar sein");
        File shard = new File(geschichte, "123e4567-e89b-12d3-a456-426614174000.yml");
        File archivDatei = new File(archiv, "123e4567-e89b-12d3-a456-426614174000-1-1-abcd1234.yml");
        Files.writeString(shard.toPath(), "eintraege: []\n");
        Files.writeString(archivDatei.toPath(), "eintraege: []\n");

        int anzahl = DateiSicherung.snapshotOrdnerFuerBoot(temp);

        assertEquals(2, anzahl, "Shard und Archivdatei müssen gesichert werden");
        assertTrue(new File(geschichte, shard.getName() + ".pre-boot.bak").isFile());
        assertTrue(new File(archiv, archivDatei.getName() + ".pre-boot.bak").isFile());
    }
}
