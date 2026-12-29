package de.lightrixx.punish.storage;

import de.lightrixx.punish.core.OfflineVerzeichnis;

import java.io.File;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

record TestSpielerCache(PlayerCache cache, IoExecutor io) implements AutoCloseable {
    static TestSpielerCache laden(File ordner) {
        var io = new IoExecutor();
        try {
            var cache = new PlayerCache(ordner, mock(YamlSpeicher.class), io, mock(OfflineVerzeichnis.class));
            cache.laden();
            return new TestSpielerCache(cache, io);
        } catch (RuntimeException | Error fehler) {
            io.herunterfahren(5, TimeUnit.SECONDS);
            throw fehler;
        }
    }

    @Override
    public void close() {
        assertTrue(io.herunterfahren(5, TimeUnit.SECONDS), "I/O-Aufträge wurden nicht vollständig abgeschlossen");
    }
}
