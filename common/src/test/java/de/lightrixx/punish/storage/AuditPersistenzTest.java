package de.lightrixx.punish.storage;

import de.lightrixx.punish.model.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuditPersistenzTest {

    @TempDir Path ordner;
    private final IoExecutor io = new IoExecutor();
    private final UUID uuid = UUID.randomUUID();
    private final ServerScope scope = ServerScope.global();
    private final long jetzt = System.currentTimeMillis();
    private final YamlSpeicher defekt = new YamlSpeicher() {
        @Override public Map<String, Object> laden(File datei) { return Map.of(); }
        @Override public void speichern(Map<String, Object> daten, File datei) {
            throw new IllegalStateException("Simulierter Schreibfehler: " + datei.getName());
        }
    };

    private record Aktion(Runnable schreiben, BooleanSupplier unveraendert) { }

    @AfterEach
    void schliessen() {
        io.herunterfahren(2, TimeUnit.SECONDS);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ban", "mute", "timeout", "freeze", "ip-ban", "ip-mute", "ip-timeout",
            "warn", "verstoss", "note", "report", "history", "missed"})
    void schreibfehlerWirdWeitergegebenUndHinterlaesstKeinenErfolgImCache(String art) {
        Aktion aktion = switch (art) {
            case "ban" -> {
                var repo = new BanRepository(ordner.toFile(), defekt, io);
                yield new Aktion(() -> repo.bannenWennFrei(new BanRecord(uuid, "Ziel", "Grund", "Team",
                        jetzt, jetzt + 600_000, false, scope)), () -> repo.alle().isEmpty());
            }
            case "mute" -> {
                var repo = new MuteRepository(ordner.toFile(), defekt, io);
                yield new Aktion(() -> repo.mutenWennFrei(new MuteRecord(uuid, "Ziel", "Grund", "Team",
                        jetzt, jetzt + 600_000, scope)), () -> repo.alle().isEmpty());
            }
            case "timeout" -> {
                var repo = new TimeoutRepository(ordner.toFile(), defekt, io);
                yield new Aktion(() -> repo.timeoutVerhaengenWennFrei(new TimeoutRecord(uuid, "Ziel", "Grund", "Team",
                        jetzt, jetzt + 600_000, scope)), () -> repo.alle().isEmpty());
            }
            case "freeze" -> {
                var repo = new FreezeRepository(ordner.toFile(), defekt, io);
                yield new Aktion(() -> repo.freezenWennFrei(new FreezeRecord(uuid, "Ziel", "Grund", "Team",
                        jetzt, jetzt + 600_000, scope)), () -> repo.alle().isEmpty());
            }
            case "ip-ban" -> {
                var repo = new IpBanRepository(ordner.toFile(), defekt, io);
                yield new Aktion(() -> repo.bannenWennFrei(new IpBanRecord("192.0.2.1", "Grund", "Team",
                        jetzt, jetzt + 600_000, scope)), () -> repo.alle().isEmpty());
            }
            case "ip-mute" -> {
                var repo = new IpMuteRepository(ordner.toFile(), defekt, io);
                yield new Aktion(() -> repo.mutenWennFrei(new IpMuteRecord("192.0.2.1", "Grund", "Team",
                        jetzt, jetzt + 600_000, scope)), () -> repo.alle().isEmpty());
            }
            case "ip-timeout" -> {
                var repo = new IpTimeoutRepository(ordner.toFile(), defekt, io);
                yield new Aktion(() -> repo.timeoutVerhaengenWennFrei(new IpTimeoutRecord("192.0.2.1", "Grund", "Team",
                        jetzt, jetzt + 600_000, scope)), () -> repo.alle().isEmpty());
            }
            case "warn" -> {
                var repo = new WarnRepository(ordner.toFile(), defekt, io);
                yield new Aktion(() -> repo.hinzufuegen(uuid, "Ziel", "Grund", "Team"), () -> repo.alle().isEmpty());
            }
            case "verstoss" -> {
                var repo = new VerstossRepository(ordner.toFile(), defekt, io);
                yield new Aktion(() -> repo.hinzufuegen(uuid, "Ziel", "Grund", "Team"), () -> repo.alle().isEmpty());
            }
            case "note" -> {
                var repo = new NoteRepository(ordner.toFile(), defekt, io);
                yield new Aktion(() -> repo.hinzufuegen(uuid, "Ziel", "Text", "Team"), () -> repo.alle().isEmpty());
            }
            case "report" -> {
                var repo = new ReportRepository(ordner.toFile(), defekt, io);
                yield new Aktion(() -> repo.hinzufuegen(uuid, "Ziel", UUID.randomUUID(), "Melder", "Grund", "lobby"),
                        () -> repo.alle().isEmpty());
            }
            case "history" -> {
                var repo = new HistoryRepository(ordner.toFile(), defekt, io);
                yield new Aktion(() -> repo.hinzufuegenNeu(HistoryType.MUTE, "Team", uuid, "Ziel", "Grund", null),
                        () -> repo.alleSchluessel().isEmpty());
            }
            case "missed" -> {
                var repo = new VerpassteBroadcastsRepository(ordner.toFile(), defekt, io);
                yield new Aktion(() -> repo.ablegen("mute", "Text"), () -> repo.momentaufnahme().isEmpty());
            }
            default -> throw new IllegalArgumentException(art);
        };

        assertThrows(IllegalStateException.class, aktion.schreiben()::run);
        assertTrue(aktion.unveraendert().getAsBoolean(), "Fehlgeschlagene Änderung blieb im Cache: " + art);
    }
}
