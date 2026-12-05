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
