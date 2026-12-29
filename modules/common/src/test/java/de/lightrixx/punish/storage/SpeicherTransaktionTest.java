package de.lightrixx.punish.storage;

import de.lightrixx.punish.core.AuftragsPlaner;
import de.lightrixx.punish.core.SpielerVerzeichnis;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.service.BroadcastService;
import de.lightrixx.punish.service.HistoryService;
import de.lightrixx.punish.service.MessageService;
import de.lightrixx.punish.service.MuteService;
import de.lightrixx.punish.service.ProtectionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class SpeicherTransaktionTest {
    @TempDir File ordner;
    private final IoExecutor io = new IoExecutor();
    private final UUID uuid = UUID.randomUUID();
    private final ServerScope scope = ServerScope.global();

    private static class Speicher implements YamlSpeicher {
        final Map<String, Map<String, Object>> dateien = new ConcurrentHashMap<>();
        @Override public Map<String, Object> laden(File datei) {
            return dateien.getOrDefault(datei.getPath(), Map.of());
        }
        @Override public void speichern(Map<String, Object> daten, File datei) {
            dateien.put(datei.getPath(), Map.copyOf(daten));
        }
    }

    private MuteService dienst(MuteRepository mutes, HistoryRepository history) {
        return new MuteService(mutes, new HistoryService(history), mock(BroadcastService.class),
                mock(LogWriter.class), mock(MessageService.class), mock(AuftragsPlaner.class),
                mock(ProtectionService.class), mock(SpielerVerzeichnis.class));
    }

    @AfterEach void schliessen() { io.herunterfahren(5, TimeUnit.SECONDS); }

    private HistoryRepository historyMitSchreibfehler(AtomicBoolean fehler) {
        var yaml = new Speicher() {
            @Override public void speichern(Map<String, Object> daten, File datei) {
                if (datei.getParentFile().getName().equals("history") && fehler.compareAndSet(true, false)) {
                    throw new IllegalStateException("Hauptakte nicht schreibbar");
                }
                try {
                    Files.createDirectories(datei.toPath().getParent());
                    Files.writeString(datei.toPath(), "Testbestand");
                } catch (java.io.IOException e) { throw new UncheckedIOException(e); }
                super.speichern(daten, datei);
            }
        };
        return new HistoryRepository(ordner, yaml, io);
    }

    @Test
    void fehlgeschlageneHistoryDarfKeineArchiveRotierenOderDoppeltHinterlassen() throws Exception {
        var fehler = new AtomicBoolean();
        var history = historyMitSchreibfehler(fehler);
        history.dauerhaft(() -> {
            for (int i = 1; i <= 1000; i++) {
                history.hinzufuegenNeu(de.lightrixx.punish.model.HistoryType.WARN_ADD,
                        "Team", uuid, "Ziel", "Alt", null);
            }
            return null;
        });
        var archiv = Files.createDirectories(ordner.toPath().resolve("history/archive"));
        for (int i = 0; i < 200; i++) {
            var datei = archiv.resolve("alt-" + i + ".yml");
            Files.writeString(datei, "Aufbewahren-" + i);
            Files.setLastModifiedTime(datei, java.nio.file.attribute.FileTime.fromMillis(1000L + i));
        }
        fehler.set(true);

        assertThrows(IllegalStateException.class, () -> history.hinzufuegenNeu(
                de.lightrixx.punish.model.HistoryType.WARN_ADD, "Team", uuid, "Ziel", "Neu", null));

        assertEquals(1000, history.finden(uuid, 5000).size());
        for (int i = 0; i < 200; i++) {
            assertEquals("Aufbewahren-" + i, Files.readString(archiv.resolve("alt-" + i + ".yml")));
        }
        try (var dateien = Files.list(archiv)) {
            assertEquals(200L, dateien.count(), "Rollback darf kein zusätzliches Archiv hinterlassen");
        }
    }

    @Test
    void fehlgeschlageneHistoryNimmtBereitsGeschriebeneStrafeZurueckUndMeldetKeinenErfolg() {
        var yaml = new Speicher() {
            @Override public void speichern(Map<String, Object> daten, File datei) {
                if (datei.getParentFile().getName().equals("history")) {
                    throw new IllegalStateException("History nicht schreibbar");
                }
                super.speichern(daten, datei);
            }
        };
        var mutes = new MuteRepository(ordner, yaml, io);
        var history = new HistoryRepository(ordner, yaml, io);
        var dienst = dienst(mutes, history);
        var effekte = new ArrayList<String>();
        dienst.beobachterHinzufuegen(id -> effekte.add("cache"));
        history.beobachterHinzufuegen((id, eintrag) -> effekte.add("history"));

        assertThrows(IllegalStateException.class, () -> dienst.muten(uuid, "Ziel", 600_000, "Alt", "Team", scope, "lobby"));

        assertTrue(mutes.alle().isEmpty());
        assertTrue(history.alleSchluessel().isEmpty());
        assertTrue(yaml.laden(new File(ordner, "mutes.yml")).isEmpty());
        assertTrue(effekte.isEmpty(), "Rollback darf weder History-Ereignis noch Cache-Sync auslösen");
    }

    @Test
    void rueckmeldungenSehenErstDenVollstaendigGespeichertenStand() {
        var yaml = new Speicher();
        var mutes = new MuteRepository(ordner, yaml, io);
        var history = new HistoryRepository(ordner, yaml, io);
        var dienst = dienst(mutes, history);
        var effekte = new ArrayList<String>();
        dienst.beobachterHinzufuegen(id -> {
            assertFalse(yaml.laden(new File(ordner, "mutes.yml")).isEmpty());
            assertFalse(yaml.laden(new File(new File(ordner, "history"), uuid + ".yml")).isEmpty());
            effekte.add("cache");
        });
        history.beobachterHinzufuegen((id, eintrag) -> effekte.add("history"));

        assertTrue(dienst.muten(uuid, "Ziel", 600_000, "Grund", "Team", scope, "lobby"));

        assertEquals(2, effekte.size());
        assertTrue(io.warteAufIdle(1, TimeUnit.SECONDS));
    }

    @Test
    void rollbackKannEineNeuereParalleleStrafeNichtUeberschreiben() throws Exception {
        var angefangen = new CountDownLatch(1);
        var freigabe = new CountDownLatch(1);
        var ersterFehler = new AtomicBoolean(true);
        var yaml = new Speicher() {
            @Override public void speichern(Map<String, Object> daten, File datei) {
                if (datei.getParentFile().getName().equals("history") && ersterFehler.compareAndSet(true, false)) {
                    angefangen.countDown();
                    try {
                        if (!freigabe.await(5, TimeUnit.SECONDS)) { throw new IllegalStateException("Testfreigabe fehlt"); }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(e);
                    }
                    throw new IllegalStateException("Erster History-Schreibversuch fehlgeschlagen");
                }
                super.speichern(daten, datei);
            }
        };
        var mutes = new MuteRepository(ordner, yaml, io);
        var history = new HistoryRepository(ordner, yaml, io);
        var dienst = dienst(mutes, history);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var erster = pool.submit(() -> dienst.muten(uuid, "Ziel", 600_000, "Alt", "Team", scope, "lobby"));
            try {
                assertTrue(angefangen.await(5, TimeUnit.SECONDS));
                var zweiter = pool.submit(() -> dienst.muten(uuid, "Ziel", 600_000, "Neu", "Team", scope, "lobby"));
                assertThrows(TimeoutException.class, () -> zweiter.get(100, TimeUnit.MILLISECONDS));
                freigabe.countDown();
                assertThrows(ExecutionException.class, () -> erster.get(5, TimeUnit.SECONDS));
                assertTrue(zweiter.get(5, TimeUnit.SECONDS));
            } finally {
                freigabe.countDown();
            }
        }
        assertEquals("Neu", mutes.finden(uuid, scope).orElseThrow().grund());
        assertEquals(1, history.finden(uuid, 10).size());
        assertEquals("Neu", history.finden(uuid, 10).getFirst().grund());
    }

    @Test
    void leserSehenBisZurSchreibbestaetigungDenAltenStandOhneAufIoZuWarten() throws Exception {
        var begonnen = new CountDownLatch(1);
        var freigabe = new CountDownLatch(1);
        var yaml = new Speicher() {
            @Override public void speichern(Map<String, Object> daten, File datei) {
                if (datei.getName().equals("mutes.yml")) {
                    begonnen.countDown();
                    try {
                        if (!freigabe.await(5, TimeUnit.SECONDS)) { throw new IllegalStateException("Testfreigabe fehlt"); }
                    } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
                }
                super.speichern(daten, datei);
            }
        };
        var mutes = new MuteRepository(ordner, yaml, io);
        var history = new HistoryRepository(ordner, yaml, io);
        var dienst = dienst(mutes, history);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var aktion = pool.submit(() -> dienst.muten(uuid, "Ziel", 600_000, "Neu", "Mod", scope, "lobby"));
            try {
                assertTrue(begonnen.await(5, TimeUnit.SECONDS));
                assertTimeoutPreemptively(java.time.Duration.ofMillis(250), () -> {
                    assertTrue(mutes.finden(uuid, scope).isEmpty(), "Unbestätigte Strafe darf für fremde Leser nicht wirksam sein");
                    assertTrue(history.alleSchluessel().isEmpty());
                });
            } finally { freigabe.countDown(); }
            assertTrue(aktion.get(5, TimeUnit.SECONDS));
        }
        assertTrue(mutes.finden(uuid, scope).isPresent());
        assertEquals(1, history.finden(uuid, 10).size());
    }

    @Test
    void nachCommitVerspaeteterBannKickDarfEineInzwischenErfolgteAufhebungNichtUeberholen() throws Exception {
        var yaml = new Speicher();
        var banns = new BanRepository(ordner, yaml, io);
        var history = new HistoryRepository(ordner, yaml, io);
        var verzeichnis = mock(SpielerVerzeichnis.class);
        org.mockito.Mockito.when(verzeichnis.darfDirektAusfuehren()).thenReturn(true);
        org.mockito.Mockito.when(verzeichnis.onlineSpieler(uuid)).thenReturn(java.util.Optional.of(mock(de.lightrixx.punish.core.OnlineSpieler.class)));
        org.mockito.Mockito.when(verzeichnis.serverName(uuid)).thenReturn("lobby");
        var config = mock(de.lightrixx.punish.core.Konfiguration.class);
        org.mockito.Mockito.when(config.screen(org.mockito.ArgumentMatchers.anyString())).thenReturn("<red>Bann");
        var schutz = mock(ProtectionService.class);
        var helper = new de.lightrixx.punish.service.BanKickHelper(mock(AuftragsPlaner.class), config, schutz, verzeichnis);
        var dienst = new de.lightrixx.punish.service.BanService(banns, new HistoryService(history),
                mock(BroadcastService.class), mock(LogWriter.class), schutz, helper, verzeichnis);
        var nachCommit = new CountDownLatch(1); var freigabe = new CountDownLatch(1);
        history.beobachterHinzufuegen((id, eintrag) -> {
            if (eintrag.typ() == de.lightrixx.punish.model.HistoryType.BAN) {
                nachCommit.countDown();
                try { assertTrue(freigabe.await(5, TimeUnit.SECONDS)); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
            }
        });
        try (var pool = Executors.newSingleThreadExecutor()) {
            var gesetzt = pool.submit(() -> dienst.bannen(uuid, "Ziel", 600_000, "Alt", "Mod", scope, "lobby"));
            try {
                assertTrue(nachCommit.await(5, TimeUnit.SECONDS));
                assertTrue(dienst.entbannen(uuid, "Ziel", "AndereMod", scope, "lobby"));
            } finally { freigabe.countDown(); }
            assertTrue(gesetzt.get(5, TimeUnit.SECONDS));
        }
        assertTrue(banns.finden(uuid, scope).isEmpty());
        org.mockito.Mockito.verify(verzeichnis, org.mockito.Mockito.never()).trennen(
                org.mockito.ArgumentMatchers.eq(uuid), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void timeoutHistoryWirdAuchMitGepufferterServerAufgabeVorErfolgGeschrieben() {
        var yaml = new Speicher() {
            @Override public void speichern(Map<String, Object> daten, File datei) {
                if (datei.getParentFile().getName().equals("history")) { throw new IllegalStateException("History defekt"); }
                super.speichern(daten, datei);
            }
        };
        var timeouts = new TimeoutRepository(ordner, yaml, io);
        var history = new HistoryRepository(ordner, yaml, io);
        var planer = mock(AuftragsPlaner.class);
        var config = mock(de.lightrixx.punish.core.Konfiguration.class);
        org.mockito.Mockito.when(config.screen(org.mockito.ArgumentMatchers.anyString())).thenReturn("<red>Timeout");
        var dienst = new de.lightrixx.punish.service.TimeoutService(timeouts, config, new HistoryService(history),
                mock(BroadcastService.class), mock(LogWriter.class),
                planer, mock(ProtectionService.class), mock(SpielerVerzeichnis.class));
        assertThrows(IllegalStateException.class,
                () -> dienst.timeoutVerhaengen(uuid, "Ziel", 600_000, "Test", "Mod", scope, "lobby"));
        assertTrue(timeouts.alle().isEmpty());
        org.mockito.Mockito.verify(planer, org.mockito.Mockito.never()).aufgabe(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void bearbeitenEinesServerTimeoutsDarfSpielerAufAnderemServerNichtTrennen() {
        var yaml = new Speicher();
        var timeouts = new TimeoutRepository(ordner, yaml, io);
        var history = new HistoryRepository(ordner, yaml, io);
        var config = mock(de.lightrixx.punish.core.Konfiguration.class);
        org.mockito.Mockito.when(config.screen(org.mockito.ArgumentMatchers.anyString())).thenReturn("<red>Timeout");
        var verzeichnis = mock(SpielerVerzeichnis.class);
        org.mockito.Mockito.when(verzeichnis.darfDirektAusfuehren()).thenReturn(true);
        org.mockito.Mockito.when(verzeichnis.onlineSpieler(uuid)).thenReturn(java.util.Optional.of(mock(de.lightrixx.punish.core.OnlineSpieler.class)));
        org.mockito.Mockito.when(verzeichnis.serverName(uuid)).thenReturn("survival");
        var lokal = ServerScope.server("lobby");
        long jetzt = System.currentTimeMillis();
        timeouts.timeoutVerhaengenWennFrei(new de.lightrixx.punish.model.TimeoutRecord(
                uuid, "Ziel", "Alt", "Mod", jetzt, jetzt + 600_000, lokal));
        var dienst = new de.lightrixx.punish.service.TimeoutService(timeouts, config, new HistoryService(history),
                mock(BroadcastService.class), mock(LogWriter.class), mock(AuftragsPlaner.class),
                mock(ProtectionService.class), verzeichnis);
        assertTrue(dienst.bearbeiten(uuid, "Ziel", 1_200_000, "Neu", "Mod", lokal, "lobby").isPresent());
        org.mockito.Mockito.verify(verzeichnis, org.mockito.Mockito.never()).trennen(
                org.mockito.ArgumentMatchers.eq(uuid), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void synchronGemeldeterHistoryFehlerVerhindertDenCommit() {
        var mutes = new MuteRepository(ordner, new Speicher(), io);
        long jetzt = System.currentTimeMillis();
        var record = new de.lightrixx.punish.model.MuteRecord(uuid, "Ziel", "Alt", "Team",
                jetzt, jetzt + 600_000, scope);

        assertThrows(IllegalStateException.class, () -> SpeicherTransaktion.ausfuehren(io, () -> {
            assertTrue(mutes.mutenWennFrei(record));
            // Entspricht dem bisherigen catch in den Diensten: Der Fehler wird nur
            // gemeldet, der Commit darf ihn dennoch nicht als Erfolg übernehmen.
            SpeicherTransaktion.markiereFehler(
                    new IllegalStateException("History synchron abgewiesen"));
            return null;
        }));

        assertTrue(mutes.alle().isEmpty());
        assertTrue(mutes.finden(uuid, scope).isEmpty());
    }

    @Test
    void historyServiceMarkiertSynchronenFehlerUndVerhindertDenCommit() {
        var mutes = new MuteRepository(ordner, new Speicher(), io);
        var history = new HistoryService(new HistoryRepository(ordner, new Speicher(), io));
        long jetzt = System.currentTimeMillis();
        var record = new de.lightrixx.punish.model.MuteRecord(uuid, "Ziel", "Alt", "Team",
                jetzt, jetzt + 600_000, scope);

        assertThrows(IllegalStateException.class, () -> SpeicherTransaktion.ausfuehren(io, () -> {
            assertTrue(mutes.mutenWennFrei(record));
            try {
                history.hinzufuegen(null, "Team", uuid, "Ziel", "Alt", null);
            } catch (NullPointerException erwartet) {
                // Entspricht dem History-Catch der Dienste; der Marker muss bleiben.
            }
            return null;
        }));

        assertTrue(mutes.alle().isEmpty());
    }
}
