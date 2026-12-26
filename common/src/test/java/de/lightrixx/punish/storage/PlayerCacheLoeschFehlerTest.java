package de.lightrixx.punish.storage;

import de.lightrixx.punish.command.DeleteIpCommand;
import de.lightrixx.punish.core.*;
import de.lightrixx.punish.model.CachedPlayer;
import de.lightrixx.punish.service.MessageService;
import de.lightrixx.punish.service.ProtectionService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PlayerCacheLoeschFehlerTest {
    @Test
    void fehlgeschlageneSqlHistorienLoeschungErhaeltHistorischenTreffer() throws Exception {
        var mysql = mock(de.lightrixx.punish.storage.mysql.MysqlVerbindung.class);
        var verbindung = mock(java.sql.Connection.class);
        var fehler = new AtomicBoolean();
        when(mysql.verbindung()).thenReturn(verbindung);
        when(verbindung.prepareStatement(anyString())).thenAnswer(a -> {
            String sql = a.getArgument(0);
            var statement = mock(java.sql.PreparedStatement.class);
            when(statement.executeUpdate()).thenAnswer(b -> {
                if (sql.startsWith("DELETE") && fehler.getAndSet(false)) {
                    throw new java.sql.SQLException("Test-Löschfehler");
                }
                return 1;
            });
            return statement;
        });
        var io = new IoExecutor();
        try {
            var cache = new PlayerCache(mysql, io, mock(OfflineVerzeichnis.class));
            UUID uuid = UUID.randomUUID();
            cache.aktualisieren(new CachedPlayer(uuid, "Steve", "192.0.2.1", 1000L));
            cache.aktualisieren(new CachedPlayer(uuid, "Steve", "192.0.2.2", 2000L));
            assertTrue(io.warteAufIdle(5, TimeUnit.SECONDS));
            fehler.set(true);

            assertThrows(IllegalStateException.class, () -> cache.loescheIpHistorie("192.0.2.1"));

            assertEquals(1, cache.findeNachIpMitHistorie("192.0.2.1").size());
            assertTrue(cache.historischeIpsFuer(uuid).contains("192.0.2.1"));
        } finally { io.herunterfahren(2, TimeUnit.SECONDS); }
    }

    @Test
    void bestaetigteLoeschungErfasstAuchDenGeladenenVerlauf(@TempDir File ordner) {
        var io = new IoExecutor();
        try {
            var yaml = mock(YamlSpeicher.class);
            var cache = new PlayerCache(ordner, yaml, io, mock(OfflineVerzeichnis.class));
            var history = new HistoryRepository(ordner, yaml, io);
            var art = de.lightrixx.punish.model.HistoryType.BAN_IP;
            history.hinzufuegenNeu(art, "Team", "2001:0db8:0:0:0:0:0:1", "Test", null);
            history.hinzufuegenNeu(art, "Team", "192.0.2.2", "Test", null);
            var messages = mock(MessageService.class);
            var sender = mock(BefehlsSender.class);
            var befehl = new DeleteIpCommand(messages, mock(Konfiguration.class), mock(ProtectionService.class),
                    cache, new IpBanRepository(ordner, yaml, io), new IpMuteRepository(ordner, yaml, io),
                    new IpTimeoutRepository(ordner, yaml, io), mock(SpielerVerzeichnis.class));
            befehl.mitHistoryRepository(history);
            befehl.ausfuehren(sender, new String[]{"2001:db8::1", "confirm"});
            assertEquals(2, history.findeAlle(20).size());
            befehl.ausfuehren(sender, new String[]{"2001:db8::1"});
            history.hinzufuegenNeu(art, "Team", "2001:db8::1", "Neu", null);
            befehl.ausfuehren(sender, new String[]{"2001:db8::1", "confirm"});
            assertEquals(3, history.findeAlle(20).size());
            befehl.ausfuehren(sender, new String[]{"2001:db8::1"});
            befehl.ausfuehren(sender, new String[]{"2001:db8::1", "confirm"});
            verify(messages).senden(eq(sender), eq(MessageKeys.DELETE_IP_ERFOLG), anyMap());
            assertEquals(1, history.findeAlle(20).size());
            assertEquals("192.0.2.2", history.findeAlle(20).getFirst().ziel());
        } finally { io.herunterfahren(2, TimeUnit.SECONDS); }
    }

    @Test
    void fehlgeschlageneAnonymisierungMeldetFehlerUndErhaeltIp(@TempDir File ordner) {
        var fehler = new AtomicBoolean();
        var yaml = new YamlSpeicher() {
            @Override public Map<String, Object> laden(File datei) { return Map.of(); }
            @Override public void speichern(Map<String, Object> daten, File datei) {
                if (fehler.get()) { throw new IllegalStateException("Test-Schreibfehler"); }
            }
        };
        var io = new IoExecutor();
        try {
            var cache = new PlayerCache(ordner, yaml, io, mock(OfflineVerzeichnis.class));
            UUID uuid = UUID.randomUUID();
            cache.aktualisieren(new CachedPlayer(uuid, "Steve", "192.0.2.1", 12345L));
            assertTrue(io.warteAufIdle(5, TimeUnit.SECONDS));
            fehler.set(true);
            var messages = mock(MessageService.class);
            var sender = mock(BefehlsSender.class);
            var befehl = new DeleteIpCommand(messages, mock(Konfiguration.class), mock(ProtectionService.class),
                    cache, mock(IpBanRepository.class), mock(IpMuteRepository.class),
                    mock(IpTimeoutRepository.class), mock(SpielerVerzeichnis.class));

            befehl.mitHistoryRepository(new HistoryRepository(ordner, yaml, io));
            befehl.ausfuehren(sender, new String[]{"192.0.2.1"});
            befehl.ausfuehren(sender, new String[]{"192.0.2.1", "confirm"});

            verify(messages).senden(sender, MessageKeys.AKTION_FEHLGESCHLAGEN);
            verify(messages, never()).senden(eq(sender), eq(MessageKeys.DELETE_IP_ERFOLG), anyMap());
            assertEquals("192.0.2.1", cache.finden(uuid).orElseThrow().letzteIp());
            assertEquals(12345L, cache.finden(uuid).orElseThrow().zuletztGesehen());
            assertEquals(1, cache.findeNachIp("192.0.2.1").size());
        } finally { io.herunterfahren(2, TimeUnit.SECONDS); }
    }

    @Test
    void ipWechselUndRetentionGebenNichtMehrBenoetigteIndexeintraegeFrei(@TempDir File ordner) throws Exception {
        var io = new IoExecutor();
        try {
            var cache = new PlayerCache(ordner, mock(YamlSpeicher.class), io, mock(OfflineVerzeichnis.class));
            UUID uuid = UUID.randomUUID();
            for (int i = 1; i < 200; i++) {
                cache.aktualisieren(new CachedPlayer(uuid, "Steve", "192.0.2." + i, 1000L));
            }
            var feld = PlayerCache.class.getDeclaredField("ipIndex");
            feld.setAccessible(true);
            assertEquals(1, ((Map<?, ?>) feld.get(cache)).size(), "Index darf nur noch zugeordnete IPs halten.");
            cache.sweepAbgelaufeneIps(10000L, 1000L);
            assertTrue(((Map<?, ?>) feld.get(cache)).isEmpty());
        } finally { io.herunterfahren(2, TimeUnit.SECONDS); }
    }
}
