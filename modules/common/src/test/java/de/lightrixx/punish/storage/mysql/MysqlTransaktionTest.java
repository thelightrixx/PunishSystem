package de.lightrixx.punish.storage.mysql;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MysqlTransaktionTest {
    @Test
    void fehlgeschlageneInitialisierungVerhindertWeitereTeilnahmeUndCommit() throws SQLException {
        var pool = mock(HikariDataSource.class);
        var verbindung = mock(Connection.class);
        when(pool.getConnection()).thenReturn(verbindung);
        doThrow(new SQLException("Autocommit nicht umstellbar")).when(verbindung).setAutoCommit(false);

        try (var transaktion = new MysqlTransaktion()) {
            assertThrows(SQLException.class, () -> transaktion.teilnahme(pool));
            assertThrows(SQLException.class, () -> transaktion.teilnahme(pool));
            assertThrows(IllegalStateException.class, transaktion::bestaetigen);
        }

        verify(verbindung, never()).commit();
        verify(verbindung).close();
    }
}
