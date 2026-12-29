package de.lightrixx.punish.command;

import de.lightrixx.punish.core.*;
import de.lightrixx.punish.model.*;
import de.lightrixx.punish.service.*;
import de.lightrixx.punish.storage.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import java.io.File;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PunishUndoSicherheitTest {
    @TempDir Path ordner;
    final IoExecutor io = new IoExecutor();
    final UUID uuid = UUID.randomUUID();
    final MessageService nachrichten = mock(MessageService.class);
    final Konfiguration config = mock(Konfiguration.class);
    final ProtectionService schutz = mock(ProtectionService.class);
    final PlayerCache cache = mock(PlayerCache.class);
    final SpielerVerzeichnis spieler = mock(SpielerVerzeichnis.class);
    final WarnService warns = mock(WarnService.class);
    final BefehlsSender sender = mock(BefehlsSender.class);
    HistoryService history;

    private PunishUndoCommand befehl(Map<String, PunishCommand> gegenbefehle) {
        when(sender.name()).thenReturn("Mod");
        when(sender.hatRecht(anyString())).thenReturn(true);
        return new PunishUndoCommand(nachrichten, config, schutz, cache, spieler, history, warns, gegenbefehle);
    }
    private void start(HistoryType typ) {
        var yaml = new YamlSpeicher() {
            @Override public Map<String, Object> laden(File datei) { return Map.of(); }
            @Override public void speichern(Map<String, Object> daten, File datei) { }
        };
        history = new HistoryService(new HistoryRepository(ordner.toFile(), yaml, io));
        history.hinzufuegen(typ, "Mod", uuid, "AlterName", "Grund", null, ServerScope.global(), "lobby");
        var ziel = new CachedPlayer(uuid, "NeuerName", "192.0.2.1", System.currentTimeMillis());
        when(cache.finden(uuid)).thenReturn(Optional.of(ziel));
        when(cache.findenNachName("AlterName")).thenReturn(Optional.of(ziel));
        when(cache.istFrischeNamensZuordnung("AlterName")).thenReturn(true);
    }
    @AfterEach void schliessen() { io.herunterfahren(2, TimeUnit.SECONDS); }

    @ParameterizedTest @EnumSource(value = HistoryType.class, names = {"MUTE_ALL", "TIMEOUT_ALL"})
    void nichtRuecknehmbareLetzteMassenaktionDarfKeineAeltereStrafeAufheben(HistoryType typ) {
        start(HistoryType.BAN);
        history.hinzufuegen(typ, "Mod", UUID.randomUUID(), "Anderer", "Massenaktion", null,
                ServerScope.global(), "lobby");
        var pardon = mock(PunishCommand.class);
        when(pardon.hatRecht(any(), any())).thenReturn(true);
        befehl(Map.of("pardon", pardon)).ausfuehren(sender, new String[0]);
        verify(pardon, never()).ausfuehren(any(), any());
        verify(nachrichten).senden(eq(sender), eq(MessageKeys.PUNISH_UNDO_NICHT), anyMap());
    }

    @Test void neueStrafeZwischenAuswahlUndGegenbefehlBleibtErhalten() {
        start(HistoryType.MUTE);
        var entmuten = mock(PunishCommand.class);
        when(entmuten.hatRecht(any(), any())).thenAnswer(inv -> {
            history.hinzufuegen(HistoryType.UNMUTE, "AndereMod", uuid, "AlterName", "Aufgehoben", null,
                    ServerScope.global(), "lobby");
            history.hinzufuegen(HistoryType.MUTE, "AndereMod", uuid, "AlterName", "Neue Strafe", null,
                    ServerScope.global(), "lobby");
            return true;
        });
        befehl(Map.of("unmute", entmuten)).ausfuehren(sender, new String[0]);
        verify(entmuten, never()).ausfuehren(any(), any());
        verify(nachrichten).senden(eq(sender), eq(MessageKeys.PUNISH_UNDO_KEINE), anyMap());
    }

    @Test void ruecknahmeVerwendetDieHistorischeUuidStattEinerErneutenNamensaufloesung() {
        start(HistoryType.MUTE);
        var entmuten = mock(PunishCommand.class);
        when(entmuten.hatRecht(any(), any())).thenReturn(true);
        befehl(Map.of("unmute", entmuten)).ausfuehren(sender, new String[0]);
        verify(entmuten).ausfuehren(any(), org.mockito.AdditionalMatchers.aryEq(new String[]{uuid.toString(), "--global"}));
    }

    @Test void geloeschterWarnDarfKeinenAelterenGleichlautendenWarnZuruecknehmen() {
        start(HistoryType.WARN_ADD);
        long alteZeit = history.findeAlle().getFirst().zeitstempel();
        history.hinzufuegen(HistoryType.WARN_ADD, "Mod", uuid, "AlterName", "Grund", null);
        history.hinzufuegen(HistoryType.WARN_REMOVE, "AndereMod", uuid, "AlterName", "Entfernt", null);
        when(warns.findeWarns(uuid)).thenReturn(List.of(new WarnRecord(1, "AlterName", "Grund", "Mod", alteZeit)));
        var loeschen = mock(PunishCommand.class);
        when(loeschen.hatRecht(any(), any())).thenReturn(true);

        befehl(Map.of("warn", loeschen)).ausfuehren(sender, new String[0]);

        verify(loeschen, never()).ausfuehren(any(), any());
        verify(nachrichten).senden(eq(sender), eq(MessageKeys.PUNISH_UNDO_NICHT), anyMap());
    }

    @Test void mehrdeutigeWarnZuordnungDarfKeineWarnungLoeschen() {
        start(HistoryType.WARN_ADD);
        long zeit = history.findeAlle().getFirst().zeitstempel();
        when(warns.findeWarns(uuid)).thenReturn(List.of(
                new WarnRecord(1, "AlterName", "Grund", "Mod", zeit),
                new WarnRecord(2, "AlterName", "Grund", "Mod", zeit)));
        var loeschen = mock(PunishCommand.class);
        when(loeschen.hatRecht(any(), any())).thenReturn(true);

        befehl(Map.of("warn", loeschen)).ausfuehren(sender, new String[0]);

        verify(loeschen, never()).ausfuehren(any(), any());
        verify(nachrichten).senden(eq(sender), eq(MessageKeys.PUNISH_UNDO_NICHT), anyMap());
    }

    @Test void verspaeteteSchutzAntwortDarfKeineInzwischenGeaenderteWarnungLoeschen() {
        start(HistoryType.WARN_ADD);
        long zeit = history.findeAlle().getFirst().zeitstempel();
        when(warns.findeWarns(uuid)).thenReturn(List.of(new WarnRecord(1, "AlterName", "Grund", "Mod", zeit)));
        when(schutz.pruefeSchutzSofort(any(), any())).thenReturn(Optional.empty());
        when(schutz.pruefeSchutz(any(), any())).thenReturn(ProtectionService.SchutzErgebnis.NICHT_GESCHUETZT);
        var planer = mock(AuftragsPlaner.class);
        var async = new AtomicReference<Runnable>(); var danach = new AtomicReference<Runnable>();
        when(planer.aufgabeAsync(any())).thenAnswer(inv -> { async.set(inv.getArgument(0)); return mock(GeplanteAufgabe.class); });
        when(planer.aufgabe(any())).thenAnswer(inv -> { danach.set(inv.getArgument(0)); return mock(GeplanteAufgabe.class); });
        var geloescht = new AtomicInteger();
        var loeschen = warnLoeschbefehl(planer, zeit, geloescht);
        befehl(Map.of("warn", loeschen)).ausfuehren(sender, new String[0]);
        assertNotNull(async.get());
        history.hinzufuegen(HistoryType.WARN_REMOVE, "AndereMod", uuid, "AlterName", "Grund", null,
                ServerScope.global(), "lobby");
        async.get().run();
        assertNotNull(danach.get());
        danach.get().run();
        assertEquals(0, geloescht.get());
    }

    private PunishCommand warnLoeschbefehl(AuftragsPlaner planer, long zeit, AtomicInteger geloescht) {
        var ziel = new CachedPlayer(uuid, "NeuerName", "192.0.2.1", zeit);
        return new PunishCommand(nachrichten, config, schutz, cache, planer, spieler) {
            @Override protected String recht() { return "punish.warn"; }
            @Override public List<String> vervollstaendigen(BefehlsSender s, String[] a) { return List.of(); }
            @Override public void ausfuehren(BefehlsSender s, String[] a) {
                mitSchutz(s, a, ziel, ProtectionService.IgnoreTyp.WARN, geloescht::incrementAndGet);
            }
        };
    }
}
