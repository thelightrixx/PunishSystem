package de.lightrixx.punish.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class AuditLoeschungTest {
    @Test
    void fehlgeschlageneSicherungErhaeltOriginalUndMeldetFehler(@TempDir Path ordner) throws Exception {
        Path quelle = ordner.resolve("daten.yml");
        Files.writeString(quelle, "erhalten");
        Path backup = Files.createDirectory(ordner.resolve("daten.deleted.bak"));
        Files.writeString(backup.resolve("belegt"), "anderer Stand");

        assertThrows(IOException.class, () -> DateiSicherung.entferneMitSicherung(quelle, backup));

        assertEquals("erhalten", Files.readString(quelle));
        assertEquals("anderer Stand", Files.readString(backup.resolve("belegt")));
    }

    @Test
    void erfolgreicheEntfernungErhaeltDenLetztenStandAlsSicherung(@TempDir Path ordner) throws Exception {
        Path quelle = ordner.resolve("daten.yml");
        Files.writeString(quelle, "letzter Stand");
        Path backup = ordner.resolve("daten.deleted.bak");

        DateiSicherung.entferneMitSicherung(quelle, backup);

        assertFalse(Files.exists(quelle));
        assertEquals("letzter Stand", Files.readString(backup));
    }
}
