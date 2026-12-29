package de.lightrixx.punish.storage;

import de.lightrixx.punish.model.HistoryType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogWriterTest {
    @Test
    void einzeiligesAuditLogKuerztNurVollstaendigeCodepunkte(@TempDir Path ordner) throws IOException {
        var io = new IoExecutor();
        var log = new LogWriter(ordner.toFile(), io);
        String grenze = "x".repeat(499) + "🔒";
        try {
            log.schreiben(HistoryType.BAN, "Admin\r\nName", "Ziel", grenze);
            log.schreiben(HistoryType.BAN, "Admin", "Ziel", grenze + "mehr");
        } finally {
            log.schliessen();
            assertTrue(io.herunterfahren(10, TimeUnit.SECONDS));
        }

        var zeilen = Files.readAllLines(ordner.resolve("punish_log.txt"));
        assertEquals(2, zeilen.size());
        assertTrue(zeilen.getFirst().contains("Admin  Name"));
        assertTrue(zeilen.getFirst().endsWith(grenze));
        assertTrue(zeilen.getLast().endsWith(grenze + "…"));
    }
}
