package de.lightrixx.punish.storage;

import de.lightrixx.punish.model.HistoryType;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class AuditHistoryStatusTest {
    @ParameterizedTest
    @CsvSource({"MUTE_ALL,MUTE_EDIT", "TIMEOUT_ALL,TIMEOUT_EDIT"})
    void bearbeitenErsetztAuchDenAktivenMassenstrafEintrag(HistoryType alt, HistoryType edit, @TempDir File ordner) {
        var io = new IoExecutor();
        try {
            var repo = new HistoryRepository(ordner, mock(YamlSpeicher.class), io);
            var uuid = UUID.randomUUID();
            repo.hinzufuegenNeu(alt, "Team", uuid, "Ziel", "Alt", null, "lobby", "lobby");
            repo.hinzufuegenNeu(edit, "Team", uuid, "Ziel", "Neu", null, "lobby", "lobby");
            var history = repo.finden(uuid, 10);
            assertFalse(history.stream().filter(e -> e.typ() == alt).findFirst().orElseThrow().aktiv());
            assertTrue(history.stream().filter(e -> e.typ() == edit).findFirst().orElseThrow().aktiv());
        } finally {
            io.herunterfahren(5, TimeUnit.SECONDS);
        }
    }
}
