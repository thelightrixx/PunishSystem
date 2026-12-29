package de.lightrixx.punish.storage.mysql;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MysqlSchemaTest {

    @Test
    void alleTabellenSindRegistriert() {
        assertEquals(18, MysqlSchema.ALLE_TABELLEN.size());
        for (String tabelle : List.of("punish_bans", "punish_mutes", "punish_timeouts", "punish_freezes",
                "punish_ipbans", "punish_ipmutes", "punish_iptimeouts",
                "punish_warns", "punish_verstoesse", "punish_notizen",
                "punish_reports", "punish_history", "punish_history_archiv", "punish_spieler",
                "punish_ip_historie", "punish_missed_broadcasts", "punish_missed_cursor", "punish_moderation")) {
            assertTrue(MysqlSchema.ALLE_TABELLEN.contains(tabelle), "Fehlt: " + tabelle);
        }
        assertFalse(MysqlSchema.ALLE_TABELLEN.contains(MysqlSchema.T_META),
                "Meta-Tabelle darf nicht in der Leerstands-Prüfung enthalten sein.");
    }

    @Test
    void initialisierenErstelltAlleTabellen() throws Exception {
        var schema = mitMetaTabelle(null);

        MysqlSchema.initialisieren(schema.mysql());
        verify(schema.select()).close();
        verify(schema.upsert()).executeUpdate();
        verify(schema.upsert()).close();

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(schema.statement(), org.mockito.Mockito.times(19)).execute(sql.capture());
        List<String> alle = sql.getAllValues();
        for (String tabelle : MysqlSchema.ALLE_TABELLEN) {
            boolean gefunden = alle.stream().anyMatch(s -> s.contains("CREATE TABLE IF NOT EXISTS " + tabelle));
            assertTrue(gefunden, "Kein CREATE für: " + tabelle);
        }
        assertTrue(alle.stream().anyMatch(s -> s.contains("CREATE TABLE IF NOT EXISTS " + MysqlSchema.T_META)),
                "Kein CREATE für Meta-Tabelle");
        for (String ddl : alle) {
            assertTrue(ddl.contains("utf8mb4"), () -> "Kein utf8mb4 in: " + ddl);
        }
    }

    @Test
    void migrationVonVersionEinsFuelltIpHistorie() throws Exception {
        var schema = mitMetaTabelle("1");

        MysqlSchema.initialisieren(schema.mysql());
        verify(schema.select()).close();
        verify(schema.upsert()).executeUpdate();
        verify(schema.upsert()).close();

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(schema.statement()).executeUpdate(sql.capture());
        assertTrue(sql.getValue().contains("INSERT INTO " + MysqlSchema.T_IP_HISTORIE),
                "Migration füllt die IP-Historie: " + sql.getValue());
        assertTrue(sql.getValue().contains(MysqlSchema.T_SPIELER),
                "Migration liest den bestehenden Spieler-Cache: " + sql.getValue());
    }

    @Test
    void abweichendeSchemaVersionVerweigertStart() throws Exception {
        var schema = mitMetaTabelle("99");

        IllegalStateException fehler = assertThrows(IllegalStateException.class,
                () -> MysqlSchema.initialisieren(schema.mysql()));
        verify(schema.select()).close();
        verify(schema.upsert(), never()).executeUpdate();
        verify(schema.statement()).close();
        verify(schema.verbindung()).close();
        assertTrue(fehler.getMessage().contains("99"), "Meldung nennt vorhandene Version: " + fehler.getMessage());
    }

    @Test
    void migrationsStatusWirdGelesenUndGesetzt() throws Exception {
        var schema = mitMetaTabelle(MysqlSchema.MIGRATION_LAEUFT);
        assertTrue(MysqlSchema.migrationOffen(schema.mysql()), "Status 'running' gilt als offene Migration");

        MysqlSchema.markiereMigration(schema.mysql(), MysqlSchema.MIGRATION_FERTIG);
        verify(schema.upsert()).setString(2, MysqlSchema.MIGRATION_FERTIG);
        verify(schema.upsert()).executeUpdate();
    }

    private record Schema(MysqlVerbindung mysql, Connection verbindung, Statement statement,
                          PreparedStatement select, PreparedStatement upsert) {}

    /** Ein fehlender Meta-Wert entspricht einer Neuinstallation ohne Versionszeile. */
    private static Schema mitMetaTabelle(String metaWert) throws Exception {
        MysqlVerbindung mysql = mock(MysqlVerbindung.class);
        Connection verbindung = mock(Connection.class);
        Statement statement = mock(Statement.class);
        when(mysql.verbindung()).thenReturn(verbindung);
        when(verbindung.createStatement()).thenReturn(statement);
        ResultSet spalten = mock(ResultSet.class);
        when(statement.executeQuery(anyString())).thenReturn(spalten);
        when(spalten.next()).thenReturn(true);
        PreparedStatement select = mock(PreparedStatement.class);
        ResultSet ergebnis = mock(ResultSet.class);
        PreparedStatement upsert = mock(PreparedStatement.class);
        when(verbindung.prepareStatement(startsWith("SELECT"))).thenReturn(select);
        when(verbindung.prepareStatement(startsWith("INSERT"))).thenReturn(upsert);
        when(select.executeQuery()).thenReturn(ergebnis);
        if (metaWert == null) {
            when(ergebnis.next()).thenReturn(false);
        } else {
            when(ergebnis.next()).thenReturn(true, false);
            when(ergebnis.getString(1)).thenReturn(metaWert);
        }
        return new Schema(mysql, verbindung, statement, select, upsert);
    }
}
