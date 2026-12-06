package de.lightrixx.punish.storage;

import de.lightrixx.punish.model.BanRecord;
import de.lightrixx.punish.model.ServerScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.File;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BanTransaktionsFehlerTest {
    @TempDir File ordner;
    private final IoExecutor io = new IoExecutor();

    @AfterEach
    void schliessen() {
        io.herunterfahren(2, TimeUnit.SECONDS);
    }

    @ParameterizedTest
    @CsvSource({"ban,false", "ban,true", "pardon,false", "pardon,true"})
    void schreibfehlerErhaeltVorherigenBannInSpeicherUndDatei(String aktion, boolean nachSchreiben) {
        var fehler = new AtomicBoolean();
        var dateien = new ConcurrentHashMap<String, Map<String, Object>>();
        var yaml = new YamlSpeicher() {
            @Override
            public Map<String, Object> laden(File datei) {
                return dateien.getOrDefault(datei.getPath(), Map.of());
            }

            @Override
            public void speichern(Map<String, Object> daten, File datei) {
                boolean scheitern = fehler.compareAndSet(true, false);
                if (!scheitern || nachSchreiben) {
                    dateien.put(datei.getPath(), Map.copyOf(daten));
                }
                if (scheitern) { throw new IllegalStateException("Schreibbestätigung fehlgeschlagen"); }
            }
        };
        var repository = new BanRepository(ordner, yaml, io);
        var uuid = UUID.randomUUID();
        var scope = ServerScope.global();
        var alt = new BanRecord(uuid, "Ziel", "Alt", "Mod", 1L,
                aktion.equals("ban") ? 2L : null, false, scope);
        repository.bannenWennFrei(alt);
        fehler.set(true);

        assertThrows(IllegalStateException.class, () -> SpeicherTransaktion.ausfuehren(io, () -> {
            if (aktion.equals("ban")) {
                long jetzt = System.currentTimeMillis();
                return repository.bannenWennFreiDauerhaft(new BanRecord(uuid, "Ziel", "Neu", "Mod",
                        jetzt, jetzt + 600_000L, false, scope));
            }
            return repository.entbannenDauerhaft(uuid, scope, alt);
        }));

        assertEquals(alt, repository.finden(uuid, scope).orElseThrow());
        var geladen = new BanRepository(ordner, yaml, io);
        geladen.laden();
        assertEquals(alt, geladen.finden(uuid, scope).orElseThrow());
    }
}
