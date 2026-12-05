package de.lightrixx.punish.velocity;

import de.lightrixx.punish.storage.IoExecutor;
import de.lightrixx.punish.storage.YamlSpeicher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ModerationsPersistenzTest {
    @TempDir File ordner;

    @Test
    void frischePruefungenBleibenBeiBelegtemSpeicherLesbar() throws Exception {
        try (var f = new Ablauf(); var leser = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var p = f.dienst.treffer(f.uuid, "Ziel", f.treffer());
            var sperre = de.lightrixx.punish.storage.StoreLock.LOCK.writeLock();
            sperre.lock();
            try {
                assertEquals(p, leser.submit(() -> f.dienst.pruefung(p.id())).get(2, TimeUnit.SECONDS));
            } finally {
                sperre.unlock();
            }
        }
    }

    @Test
    void gemeinsameAktionErfasstHistoryVorCommitUndMeldetSieErstDanach() {
        try (var f = new Ablauf()) {
            var extern = new java.util.concurrent.atomic.AtomicInteger();
            f.history.beobachterHinzufuegen((uuid, eintrag) -> extern.incrementAndGet());
            var regel = new Strafkatalog.Regel("spam", "Filter", 3_600_000L,
                    List.of(new Strafkatalog.Stufe("warn", "", 0)));

            var fall = f.dienst.bestaetigt(() -> {
                var ereignisse = f.dienst.erfasse(() -> f.warn.hinzufuegen(f.uuid, "Ziel", "Filter", "Chatfilter"));
                assertEquals(1, ereignisse.size());
                assertEquals(0, extern.get(), "Externe Beobachter dürfen keine unbestätigte Strafe sehen.");
                return f.dienst.katalogAngewendet(f.uuid, "Ziel", regel, 1, 0, "Team", ereignisse);
            });

            assertEquals(1, extern.get());
            assertEquals(1, f.warns.finden(f.uuid).size());
            assertEquals(2, f.dienst.fall(fall.id()).eintraege().size());
            assertEquals("HISTORY", f.dienst.fall(fall.id()).eintraege().getLast().typ());
        }
    }

    @Test
    void chatfilterFolgeaktionWirdBeiFehlenderFalldokumentationZurueckgenommenUndErneutVersucht() {
        try (var f = new Ablauf()) {
            var staffel = new ChatfilterStaffelService(f.config, f.warn,
                    mock(de.lightrixx.punish.service.MuteService.class), mock(de.lightrixx.punish.service.BroadcastService.class));
            staffel.mitPruefung(f.dienst);
            f.fallFehler.set(true);

            staffel.melde(f.uuid, "Ziel", f.treffer());

            assertTrue(f.warns.finden(f.uuid).isEmpty());
            assertTrue(f.history.findeSpielerHistory(f.uuid, 100).isEmpty());
            assertTrue(f.dienst.faelle(f.uuid).isEmpty());
            assertTrue(f.dienst.pruefungen(f.uuid).getFirst().aktionen().isEmpty());
            staffel.melde(f.uuid, "Ziel", f.treffer());
            assertEquals(1, f.warns.finden(f.uuid).size());
            assertEquals(1, f.dienst.faelle(f.uuid).size());
            assertEquals(1, f.dienst.pruefungen(f.uuid).getFirst().aktionen().size());
        }
    }

    @Test
    void fehlgeschlageneKorrekturBehaeltDieUrspruenglicheStrafeUndHistory() {
        try (var f = new Ablauf()) {
            var p = f.dienst.treffer(f.uuid, "Ziel", f.treffer());
            var ereignisse = f.dienst.erfasse(() -> f.warn.hinzufuegen(f.uuid, "Ziel", "Filter", "Chatfilter"));
            var warn = f.warns.finden(f.uuid).getFirst();
            long historyId = ereignisse.getFirst().history().id();
            f.dienst.aktion(p.id(), 1, 3_600_000L, List.of(p.id()),
                    Map.of("warn-nummer", warn.nummer(), "erstellt", warn.erstelltAm()), ereignisse);
            var fall = f.dienst.erstellen(f.uuid, "Ziel", "Prüfung", "Team");
            f.dienst.historyVerknuepfen(fall.id(), ereignisse.getFirst());
            f.dienst.pruefen(p.id(), ModerationsDienst.PruefStatus.FEHLALARM, "Team");
            var sender = mock(de.lightrixx.punish.core.BefehlsSender.class);
            when(sender.hatRecht(any())).thenReturn(true);
            when(sender.abstandsSchluessel()).thenReturn("Team");
            when(sender.name()).thenReturn("Team");
            var befehl = new ModerationsBefehl(ModerationsBefehl.Bereich.PRUEFUNG,
                    mock(de.lightrixx.punish.service.MessageService.class), f.config,
                    mock(de.lightrixx.punish.service.ProtectionService.class), mock(de.lightrixx.punish.storage.PlayerCache.class),
                    null, mock(de.lightrixx.punish.core.SpielerVerzeichnis.class), f.dienst, f.history,
                    mock(de.lightrixx.punish.service.ReportService.class), mock(ChatfilterStaffelService.class),
                    f.warn, mock(de.lightrixx.punish.service.MuteService.class));
            befehl.ausfuehren(sender, new String[]{"korrektur", String.valueOf(p.id()), String.valueOf(historyId)});
            var ausgabe = org.mockito.ArgumentCaptor.forClass(net.kyori.adventure.text.Component.class);
            verify(sender, atLeastOnce()).nachricht(ausgabe.capture());
            String token = ausgabe.getAllValues().stream().filter(c -> c.clickEvent() != null)
                    .map(c -> c.clickEvent().value()).findFirst().orElseThrow().split(" ")[2];
            f.fallFehler.set(true);

            befehl.ausfuehren(sender, new String[]{"confirm", token});

            assertEquals(List.of(warn), f.warns.finden(f.uuid));
            assertEquals(List.of(historyId), f.history.findeSpielerHistory(f.uuid, 100).stream()
                    .map(de.lightrixx.punish.model.HistoryEntry::id).toList());
            assertEquals(2, f.dienst.fall(fall.id()).eintraege().size());
        }
    }

    private final class Ablauf implements AutoCloseable {
        final IoExecutor io = new IoExecutor();
        final java.util.concurrent.atomic.AtomicBoolean fallFehler = new java.util.concurrent.atomic.AtomicBoolean();
        final UUID uuid = UUID.randomUUID();
        final VelocityKonfiguration config = mock(VelocityKonfiguration.class);
        final de.lightrixx.punish.storage.WarnRepository warns;
        final de.lightrixx.punish.service.HistoryService history;
        final de.lightrixx.punish.service.WarnService warn;
        final ModerationsDienst dienst;

        Ablauf() {
            var yaml = spy(new SnakeYamlSpeicher());
            doAnswer(a -> {
                if (a.getArgument(1, File.class).getName().equals("faelle.yml") && fallFehler.getAndSet(false)) {
                    throw new IllegalStateException("Test-Fallspeicherfehler");
                }
                return a.callRealMethod();
            }).when(yaml).speichern(any(), any());
            when(config.chatfilterKlartextUbertragen()).thenReturn(true);
            when(config.chatfilterPruefungAufbewahrungTage()).thenReturn(7);
            when(config.chatfilterAktiv()).thenReturn(true);
            when(config.chatfilterFensterMillis()).thenReturn(3_600_000L);
            when(config.chatfilterStaffel()).thenReturn(List.of(
                    new ChatfilterStaffelService.Stufe(1, ChatfilterStaffelService.Aktion.WARN, 0, "Filter")));
            warns = new de.lightrixx.punish.storage.WarnRepository(ordner, yaml, io);
            history = new de.lightrixx.punish.service.HistoryService(
                    new de.lightrixx.punish.storage.HistoryRepository(ordner, yaml, io));
            warn = new de.lightrixx.punish.service.WarnService(warns, history, null, null, null, null, null);
            dienst = new ModerationsDienst(new ModerationsSpeicher(ordner, yaml, io, null, "faelle"),
                    new ModerationsSpeicher(ordner, yaml, io, null, "chatfilter-pruefung"), config);
            history.aktionsSammlerHinzufuegen(dienst::historyNeu);
        }

        de.lightrixx.punish.net.Protokoll.ChatfilterTreffer treffer() {
            return new de.lightrixx.punish.net.Protokoll.ChatfilterTreffer(uuid, "Ziel", "CHAT", "WORTLISTE", .9,
                    "b".repeat(64), "Text", System.currentTimeMillis());
        }

        @Override public void close() {
            assertTrue(io.herunterfahren(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void fallWirdBeiSchreibfehlerNichtBestaetigtOderImCacheBehalten() {
        var io = new IoExecutor();
        try {
            var yaml = mock(YamlSpeicher.class);
            doThrow(new IllegalStateException("Test-Schreibfehler")).when(yaml).speichern(any(), any());
            var faelle = new ModerationsSpeicher(ordner, yaml, io, null, "faelle");
            var pruefung = new ModerationsSpeicher(ordner, yaml, io, null, "chatfilter-pruefung");
            var dienst = new ModerationsDienst(faelle, pruefung, mock(VelocityKonfiguration.class));

            assertThrows(IllegalStateException.class, () -> dienst.erstellen(UUID.randomUUID(), "Ziel", "Fall", "Team"));
            assertTrue(faelle.alle().isEmpty());
            assertTrue(dienst.faelle(null).isEmpty());
        } finally {
            io.herunterfahren(5, TimeUnit.SECONDS);
        }
    }
}
