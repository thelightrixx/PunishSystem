package de.lightrixx.punish.storage;

import de.lightrixx.punish.core.OfflineVerzeichnis;
import de.lightrixx.punish.model.CachedPlayer;
import de.lightrixx.punish.model.HistoryEntry;
import de.lightrixx.punish.model.HistoryType;
import de.lightrixx.punish.storage.mysql.MysqlVerbindung;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SpeicherGrenzenTest {
    private final IoExecutor io = new IoExecutor();

    @AfterEach
    void schliessen() {
        io.herunterfahren(5, TimeUnit.SECONDS);
    }

    @Test
    void sqlLesefehlerLaesstDenBisherigenSpielerbestandIntakt() throws SQLException {
        var mysql = mock(MysqlVerbindung.class);
        var verbindung = mock(Connection.class);
        var sql = mock(Statement.class);
        var zeilen = mock(ResultSet.class);
        var leer = mock(ResultSet.class);
        var uuid = UUID.randomUUID();
        when(mysql.verbindung()).thenReturn(verbindung);
        when(verbindung.createStatement()).thenReturn(sql);
        when(sql.executeQuery(anyString())).thenReturn(zeilen, leer, zeilen);
        when(zeilen.next()).thenReturn(true, false, true, false);
        when(zeilen.getString("uuid")).thenReturn(uuid.toString());
        when(zeilen.getString("name")).thenReturn("Alex").thenThrow(new SQLException("Verbindung unterbrochen"));
        when(zeilen.getLong("zuletzt_gesehen")).thenReturn(123L);

        var cache = new PlayerCache(mysql, io, mock(OfflineVerzeichnis.class));
        cache.ladeFuerMigration();
        assertThrows(IllegalStateException.class, cache::ladeFuerMigration);
        assertEquals(uuid, cache.findenNachName("Alex").orElseThrow().uuid());
    }

    @Test
    void sqlLesefehlerImVerlaufVerhindertUnvollstaendigenReload() throws SQLException {
        var mysql = mock(MysqlVerbindung.class);
        var verbindung = mock(Connection.class);
        var sql = mock(Statement.class);
        var zeilen = mock(ResultSet.class);
        when(mysql.verbindung()).thenReturn(verbindung);
        when(verbindung.createStatement()).thenReturn(sql);
        when(sql.executeQuery(anyString())).thenReturn(zeilen);
        when(zeilen.next()).thenReturn(true, false);
        when(zeilen.getString("typ")).thenThrow(new SQLException("Verbindung unterbrochen"));
        var repository = new HistoryRepository(mysql, io);
        assertThrows(IllegalStateException.class, repository::laden);
        verify(zeilen).close();
        verify(sql).close();
        verify(verbindung).close();
    }

    @Test
    void fehlgeschlageneRuecknahmeBestaetigtKeineTeilaktion() throws SQLException {
        var mysql = mock(MysqlVerbindung.class);
        var verbindung = mock(Connection.class);
        var schreiben = mock(PreparedStatement.class);
        when(mysql.verbindung()).thenReturn(verbindung);
        when(verbindung.prepareStatement(anyString())).thenReturn(schreiben);
        var fehler = new SQLException("Schreiben fehlgeschlagen");
        var rollback = new SQLException("Verbindung unterbrochen");
        when(schreiben.executeUpdate()).thenThrow(fehler);
        doThrow(rollback).when(verbindung).rollback();
        var eintrag = new HistoryEntry(1, HistoryType.PARDON, "Mod", "Alex", "Erledigt", 42, null, false);
        var verlauf = new VerlaufMysql(mysql);
        var ausnahme = assertThrows(IllegalStateException.class,
                () -> verlauf.fuegeHinzu(UUID.randomUUID(), eintrag, List.of(7L)));
        assertSame(fehler, ausnahme.getCause());
        assertArrayEquals(new Throwable[]{rollback}, fehler.getSuppressed());
        verify(verbindung, never()).commit();
        verify(verbindung, never()).setAutoCommit(true);
        verify(verbindung).close();
    }

    @Test
    void unklarerThreadVerhindertSynchroneNamensabfrage(@TempDir File ordner) {
        var verzeichnis = mock(OfflineVerzeichnis.class);
        when(verzeichnis.istMainThread()).thenThrow(new IllegalStateException("Server beendet"));
        when(verzeichnis.findeNachName("Alex")).thenReturn(Optional.of(
                new OfflineVerzeichnis.ExternSpieler(UUID.randomUUID(), "Alex", false, false, 0, false)));
        var cache = new PlayerCache(ordner, mock(YamlSpeicher.class), io, verzeichnis);
        var aufrufe = new AtomicInteger();
        PlayerCache.setMojangStubForTests(name -> {
            aufrufe.incrementAndGet();
            return Optional.of(UUID.randomUUID());
        });
        try {
            assertTrue(cache.findeExternOffline("Alex").isEmpty());
            assertEquals(0, aufrufe.get());
        } finally {
            PlayerCache.setMojangStubForTests(null);
        }
    }

    @Test
    void yamlErhaeltUnbekannteEintraegeBeiKorrekturen() {
        var id = UUID.randomUUID();
        var fremd = Map.of("alter-name", "Steve", "kontakt", 5);
        var daten = SpielerYaml.lesen(Map.of("alt", fremd, id.toString(), Map.of("name", "Alex")), false);
        assertTrue(daten.spieler().isEmpty());
        assertEquals(2, daten.quarantaene().size());
        var spieler = new CachedPlayer(id, "Alex", "unbekannt", 80);
        var gespeichert = SpielerYaml.schreiben(List.of(spieler), daten.quarantaene());
        assertEquals(fremd, gespeichert.get("alt"));
        assertEquals(spieler, SpielerYaml.lesen(gespeichert, false).spieler().get(id));
    }

    @Test
    void mojangLiefertNurVollstaendigeProfilKennungen() {
        UUID id = UUID.randomUUID();
        String profil = "{\"name\":\"Alex\",\"id\":\"" + id.toString().replace("-", "") + "\"}";
        assertEquals(Optional.of(id), MojangProfile.ausAntwort(profil));
        assertTrue(MojangProfile.ausAntwort("{\"name\":\"Alex\"}").isEmpty());
        assertTrue(MojangProfile.ausAntwort("{\"id\":\"zzzz\"}").isEmpty());
        assertTrue(MojangProfile.ausAntwort("{\"id\"").isEmpty());
    }
}
