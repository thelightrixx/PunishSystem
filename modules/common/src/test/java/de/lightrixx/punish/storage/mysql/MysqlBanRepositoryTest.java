package de.lightrixx.punish.storage.mysql;

import de.lightrixx.punish.model.BanRecord;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.storage.BanRepository;
import de.lightrixx.punish.storage.IoExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.endsWith;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MysqlBanRepositoryTest {

    private IoExecutor io;
    private MysqlVerbindung mysql;
    private Connection verbindung;
    private Statement statement;
    private PreparedStatement prepared;
    private ResultSet ergebnis;

    @BeforeEach
    void setup() throws Exception {
        io = new IoExecutor();
        mysql = mock(MysqlVerbindung.class);
        verbindung = mock(Connection.class);
        statement = mock(Statement.class);
        prepared = mock(PreparedStatement.class);
        ergebnis = mock(ResultSet.class);
        when(mysql.verbindung()).thenReturn(verbindung);
        when(verbindung.createStatement()).thenReturn(statement);
        when(statement.executeQuery(anyString())).thenReturn(ergebnis);
        when(verbindung.prepareStatement(anyString())).thenReturn(prepared);
        when(verbindung.getAutoCommit()).thenReturn(true);
    }

    @AfterEach
    void teardown() {
        io.herunterfahren(5, TimeUnit.SECONDS);
    }

    @Test
    void ladenLiestBannsAusMysql() throws Exception {
        UUID uuid = UUID.randomUUID();
        when(statement.executeQuery(anyString())).thenReturn(ergebnis);
        when(ergebnis.next()).thenReturn(true, false);
        when(ergebnis.getString("uuid")).thenReturn(uuid.toString());
        when(ergebnis.getString("scope")).thenReturn("global");
        when(ergebnis.getString("spieler_name")).thenReturn("Steve");
        when(ergebnis.getString("grund")).thenReturn("Cheating");
        when(ergebnis.getString("ausfuehrer")).thenReturn("Konsole");
        when(ergebnis.getLong("erstellt_am")).thenReturn(1000L);
        when(ergebnis.getObject("ablauf_am")).thenReturn(null);
        when(ergebnis.getBoolean("auto_bann")).thenReturn(false);

        BanRepository repository = new BanRepository(mysql, io);
        assertTrue(repository.istMysql());
        repository.laden();

        assertEquals(1, repository.alle().size());
        assertTrue(repository.finden(uuid, ServerScope.global()).isPresent());
    }

    @Test
    void bannenSchreibtNachMysql() throws Exception {
        when(statement.executeQuery(anyString())).thenReturn(ergebnis);
        when(ergebnis.next()).thenReturn(false);

        BanRepository repository = new BanRepository(mysql, io);
        repository.laden();
        boolean gesetzt = repository.bannenWennFrei(new BanRecord(UUID.randomUUID(), "Alex",
                "Hacking", "Konsole", System.currentTimeMillis(), null, false, ServerScope.global()));

        assertTrue(gesetzt);
        assertTrue(io.warteAufIdle(5, TimeUnit.SECONDS));
        verify(prepared).executeUpdate();
        verify(verbindung).commit();
    }

    @Test
    void einzelAenderungSchreibtNurEineZeile() throws Exception {
        when(statement.executeQuery(anyString())).thenReturn(ergebnis);
        when(ergebnis.next()).thenReturn(false);

        BanRepository repository = new BanRepository(mysql, io);
        repository.laden();
        UUID uuid = UUID.randomUUID();
        repository.bannenWennFrei(new BanRecord(uuid, "Alex",
                "Hacking", "Konsole", System.currentTimeMillis(), null, false, ServerScope.global()));

        assertTrue(io.warteAufIdle(5, TimeUnit.SECONDS));
        verify(prepared).executeUpdate();
        org.mockito.Mockito.verify(statement, org.mockito.Mockito.never())
                .execute("DELETE FROM " + MysqlSchema.T_BANS);
        org.mockito.Mockito.verify(prepared, org.mockito.Mockito.never()).executeBatch();
    }

    @Test
    void schreibfehlerWirdDirektGemeldetUndNichtAlsBannBestaetigt() throws Exception {
        when(statement.executeQuery(anyString())).thenReturn(ergebnis);
        when(ergebnis.next()).thenReturn(false);
        when(prepared.executeUpdate()).thenThrow(new java.sql.SQLException("DB weg"));

        BanRepository repository = new BanRepository(mysql, io);
        repository.laden();
        assertThrows(IllegalStateException.class, () -> repository.bannenWennFrei(new BanRecord(UUID.randomUUID(), "Alex",
                "Hacking", "Konsole", System.currentTimeMillis(), null, false, ServerScope.global())));

        assertTrue(repository.alle().isEmpty());
        assertFalse(io.warteAufIdle(200, TimeUnit.MILLISECONDS), "Auch die simulierte Rollback-Löschung schlägt fehl");
        assertTrue(io.anzahlFehler() >= 1);
        org.junit.jupiter.api.Assertions.assertFalse(io.istGesund());
        assertFalse(io.herunterfahren(5, TimeUnit.SECONDS));
    }

    @Test
    void migrationImportBrauchtMysqlModus() {
        BanRepository repository = new BanRepository(mysql, io);
        assertThrows(NullPointerException.class, () -> repository.migrationImport(null));
        List<BanRecord> leer = List.of();
        assertEquals(0, repository.migrationImport(leer));
    }

    @Test
    void migrationsSnapshotSchreibtNurNeueUndGeaenderteZeilen() throws Exception {
        UUID uuid = UUID.randomUUID();
        UUID neuUuid = UUID.randomUUID();
        var lobby = new BanRecord(uuid, "Steve", "Gleich", "Konsole", 1L, 10L, true, ServerScope.server("lobby"));
        var global = new BanRecord(uuid, "Steve", "Neu", "Konsole", 1L, null, false, ServerScope.global());
        var neu = new BanRecord(neuUuid, "Alex", "Erstimport", "Konsole", 2L, null, false, ServerScope.global());
        when(ergebnis.next()).thenReturn(true, true, true, false);
        when(ergebnis.getString("uuid")).thenReturn(uuid.toString());
        when(ergebnis.getString("scope")).thenReturn("lobby", "global", "server:alt");
        when(ergebnis.getString("spieler_name")).thenReturn("Steve");
        when(ergebnis.getString("grund")).thenReturn("Gleich", "Alt");
        when(ergebnis.getString("ausfuehrer")).thenReturn("Konsole");
        when(ergebnis.getLong("erstellt_am")).thenReturn(1L);
        when(ergebnis.getObject("ablauf_am")).thenReturn(10L);
        when(ergebnis.getBoolean("auto_bann")).thenReturn(true);
        var loeschen = mock(PreparedStatement.class);
        when(verbindung.prepareStatement(startsWith("DELETE"))).thenReturn(loeschen);

        var repository = new BanRepository(mysql, io);
        assertEquals(3, repository.migrationImport(List.of(lobby, global, neu)));
        assertTrue(io.warteAufIdle(5, TimeUnit.SECONDS));

        var reihenfolge = inOrder(verbindung, statement, loeschen, prepared);
        reihenfolge.verify(verbindung).setAutoCommit(false);
        reihenfolge.verify(statement).executeQuery(endsWith(" FOR UPDATE"));
        reihenfolge.verify(verbindung).prepareStatement("DELETE FROM " + MysqlSchema.T_BANS + " WHERE uuid = ? AND scope = ?");
        reihenfolge.verify(loeschen).setString(1, uuid.toString());
        reihenfolge.verify(loeschen).setString(2, "server:alt");
        reihenfolge.verify(loeschen).executeBatch();
        reihenfolge.verify(prepared).executeBatch();
        reihenfolge.verify(verbindung).commit();
        verify(statement, never()).execute(anyString());
        verify(loeschen).addBatch();
        verify(prepared).setString(4, "Neu");
        verify(prepared).setString(4, "Erstimport");
        verify(prepared, times(2)).setNull(7, Types.BIGINT);
        verify(prepared, times(2)).addBatch();
    }

    @Test
    void leererMigrationsSnapshotEntferntVorhandeneZeile() throws Exception {
        UUID uuid = UUID.randomUUID();
        when(ergebnis.next()).thenReturn(true, false);
        when(ergebnis.getString("uuid")).thenReturn(uuid.toString());
        when(ergebnis.getString("scope")).thenReturn("global");
        var repository = new BanRepository(mysql, io);

        assertEquals(0, repository.migrationImport(List.of()));
        assertTrue(io.warteAufIdle(5, TimeUnit.SECONDS));
        verify(verbindung).prepareStatement("DELETE FROM " + MysqlSchema.T_BANS + " WHERE uuid = ? AND scope = ?");
        verify(verbindung, never()).prepareStatement(startsWith("INSERT"));
        verify(prepared).setString(1, uuid.toString());
        verify(prepared).setString(2, "global");
        verify(prepared).executeBatch();
        verify(verbindung).commit();
    }

    @Test
    void fehlerNachMigrationsLoeschungRolltGesamtenSnapshotZurueck() throws Exception {
        UUID uuid = UUID.randomUUID();
        when(ergebnis.next()).thenReturn(true, false);
        when(ergebnis.getString("uuid")).thenReturn(uuid.toString());
        when(ergebnis.getString("scope")).thenReturn("global");
        var loeschen = mock(PreparedStatement.class);
        when(verbindung.prepareStatement(startsWith("DELETE"))).thenReturn(loeschen);
        when(prepared.executeBatch()).thenThrow(new SQLException("Daten zu lang", "22001"));
        var repository = new BanRepository(mysql, io);
        var bann = new BanRecord(uuid, "Steve", "Neu", "Konsole", 1L, null, false, ServerScope.server("lobby"));

        assertEquals(1, repository.migrationImport(List.of(bann)));
        var abgearbeitet = new CountDownLatch(1);
        io.ausfuehren(abgearbeitet::countDown);
        assertTrue(abgearbeitet.await(5, TimeUnit.SECONDS));
        assertFalse(io.istGesund());
        var reihenfolge = inOrder(loeschen, prepared, verbindung);
        reihenfolge.verify(loeschen).executeBatch();
        reihenfolge.verify(prepared).executeBatch();
        reihenfolge.verify(verbindung).rollback();
        reihenfolge.verify(verbindung).close();
        verify(verbindung, never()).commit();
    }

    @Test
    void permanenterSqlFehlerBlockiertKeineNachfolgendenSchreibauftraege() throws Exception {
        var geschrieben = new java.util.concurrent.CountDownLatch(1);
        io.ausfuehren(() -> {
            throw new IllegalStateException("Konflikt", new java.sql.SQLIntegrityConstraintViolationException(
                    "Eindeutiger Schlüssel verletzt", "23000"));
        });
        io.ausfuehren(geschrieben::countDown);

        assertTrue(geschrieben.await(5, TimeUnit.SECONDS));
        assertEquals(1, io.anzahlFehler());
        assertFalse(io.istGesund());
    }

    @Test
    void dauerhafterBannUeberholtKeinenVorherigenPardon() throws Exception {
        var loeschen = mock(PreparedStatement.class);
        when(loeschen.executeUpdate()).thenReturn(1);
        when(verbindung.prepareStatement(anyString())).thenAnswer(inv ->
                inv.<String>getArgument(0).startsWith("DELETE") ? loeschen : prepared);
        var repository = new BanRepository(mysql, io);
        var uuid = UUID.randomUUID();
        var scope = ServerScope.global();
        var alt = new BanRecord(uuid, "Steve", "Alt", "Mod", 1L, null, false, scope);
        var neu = new BanRecord(uuid, "Steve", "Neu", "Mod", 2L, null, false, scope);
        assertTrue(repository.bannenWennFrei(alt));
        assertTrue(io.warteAufIdle(5, TimeUnit.SECONDS));
        org.mockito.Mockito.clearInvocations(prepared);

        var schreibeWeiter = new java.util.concurrent.CountDownLatch(1);
        io.ausfuehren(() -> {
            try {
                if (!schreibeWeiter.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Testschranke nicht freigegeben");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Testschranke unterbrochen", e);
            }
        });
        try {
            var pardon = java.util.concurrent.CompletableFuture.supplyAsync(() -> repository.entbannen(uuid, scope));
            var vorgang = pardon.thenApply(entfernt -> {
                assertTrue(entfernt.isPresent());
                return repository.bannenWennFreiDauerhaft(neu);
            });
            assertThrows(java.util.concurrent.TimeoutException.class,
                    () -> vorgang.get(200, TimeUnit.MILLISECONDS));
            schreibeWeiter.countDown();
            assertEquals(BanRepository.BannPersistenz.ERFOLG, vorgang.get(5, TimeUnit.SECONDS));
            var reihenfolge = org.mockito.Mockito.inOrder(loeschen, prepared);
            reihenfolge.verify(loeschen).executeUpdate();
            reihenfolge.verify(prepared).executeUpdate();
        } finally {
            schreibeWeiter.countDown();
        }
    }

    @Test
    void commitAbbruchWirdZurueckgerolltUndVorAufhebungWiederholt() throws Exception {
        when(prepared.executeUpdate()).thenReturn(1);
        var commits = new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.doAnswer(inv -> {
            if (commits.incrementAndGet() == 1) {
                throw new java.sql.SQLException("Verbindung beim Commit getrennt", "08006");
            }
            return null;
        }).when(verbindung).commit();
        var repository = new BanRepository(mysql, io);
        var uuid = UUID.randomUUID();
        assertTrue(repository.bannenWennFrei(new BanRecord(uuid, "Spieler", "Grund", "Mod",
                1L, null, false, ServerScope.global())));
        assertTrue(repository.entbannen(uuid, ServerScope.global()).isPresent());
        assertTrue(io.warteAufIdle(5, TimeUnit.SECONDS));
        var reihenfolge = org.mockito.Mockito.inOrder(verbindung, prepared);
        reihenfolge.verify(prepared).executeUpdate();
        reihenfolge.verify(verbindung).commit();
        reihenfolge.verify(verbindung).rollback();
        reihenfolge.verify(verbindung).close();
        reihenfolge.verify(prepared).executeUpdate();
        reihenfolge.verify(verbindung).commit();
        reihenfolge.verify(prepared).executeUpdate();
        assertEquals(2, commits.get());
        assertEquals(1, io.anzahlFehler());
    }
    @Test
    void voruebergehenderSqlFehlerWirdVorSpaetererAufhebungWiederholt() throws Exception {
        var loeschen = mock(PreparedStatement.class);
        when(verbindung.prepareStatement(anyString())).thenAnswer(inv ->
                inv.<String>getArgument(0).startsWith("DELETE") ? loeschen : prepared);
        var reihenfolge = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var versuche = new java.util.concurrent.atomic.AtomicInteger();
        when(prepared.executeUpdate()).thenAnswer(inv -> {
            if (versuche.incrementAndGet() == 1) {
                throw new java.sql.SQLException("Vorübergehend nicht erreichbar", "08006");
            }
            reihenfolge.add("bannen");
            return 1;
        });
        when(loeschen.executeUpdate()).thenAnswer(inv -> {
            reihenfolge.add("entbannen");
            return 1;
        });
        var repository = new BanRepository(mysql, io);
        var uuid = UUID.randomUUID();
        assertTrue(repository.bannenWennFrei(new BanRecord(uuid, "Steve", "Test", "Mod",
                1L, null, false, ServerScope.global())));
        assertTrue(repository.entbannen(uuid, ServerScope.global()).isPresent());
        assertTrue(io.warteAufIdle(5, TimeUnit.SECONDS));
        assertEquals(List.of("bannen", "entbannen"), reihenfolge);
        verify(loeschen).close();
        assertEquals(2, versuche.get());
        assertEquals(1, io.anzahlFehler());
        assertTrue(repository.finden(uuid, ServerScope.global()).isEmpty());
    }
}
