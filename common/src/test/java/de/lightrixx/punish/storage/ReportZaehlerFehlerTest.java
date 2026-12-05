package de.lightrixx.punish.storage;

import de.lightrixx.punish.storage.mysql.MysqlSchema;
import de.lightrixx.punish.storage.mysql.MysqlVerbindung;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ReportZaehlerFehlerTest {

    @ParameterizedTest
    @ValueSource(strings = {"sql", "ungueltig", "negativ"})
    void fehlenderOderUngueltigerZaehlerBestaetigtKeinenTeilweisenReload(String fehler) throws Exception {
        var mysql = mock(MysqlVerbindung.class);
        var verbindung = mock(Connection.class);
        var statement = mock(Statement.class);
        when(mysql.verbindung()).thenReturn(verbindung);
        when(verbindung.createStatement()).thenReturn(statement);
        var ersteZeile = zeile(5L, "Alt");
        var zweiteZeile = zeile(6L, "Neu");
        when(statement.executeQuery(anyString())).thenReturn(ersteZeile, zweiteZeile);
        try (var schema = mockStatic(MysqlSchema.class)) {
            var meta = schema.when(() -> MysqlSchema.metaLesen(verbindung, "report_zaehler"));
            if (fehler.equals("sql")) { meta.thenReturn("9").thenThrow(new SQLException("Metadaten nicht lesbar")); }
            else { meta.thenReturn("9", fehler.equals("negativ") ? "-1" : "kein-Zaehler"); }
            var io = new IoExecutor();
            try {
                var repo = new ReportRepository(mysql, io);
                repo.laden();
                var vorher = repo.alle();
                assertEquals(1, vorher.size());
                assertEquals("Alt", vorher.getFirst().zielName());

                assertThrows(IllegalStateException.class, repo::laden);

                assertEquals(vorher, repo.alle(), "Fehlgeschlagener Reload muss den bisherigen Bestand erhalten");
                assertEquals(9L, repo.zaehlerStand());
                var neuerStart = new ReportRepository(mysql, io);
                assertThrows(IllegalStateException.class, neuerStart::laden);
                assertTrue(neuerStart.alle().isEmpty());
            } finally { io.herunterfahren(5, TimeUnit.SECONDS); }
        }
    }

    private static ResultSet zeile(long id, String name) throws SQLException {
        var rs = mock(ResultSet.class);
        when(rs.next()).thenReturn(true, false);
        when(rs.getLong("id")).thenReturn(id);
        when(rs.getString(anyString())).thenReturn("");
        when(rs.getString("ziel_uuid")).thenReturn(UUID.randomUUID().toString());
        when(rs.getString("ziel_name")).thenReturn(name);
        when(rs.getString("reporter_name")).thenReturn("Team");
        when(rs.getString("grund")).thenReturn("Grund");
        when(rs.getString("status")).thenReturn("OFFEN");
        when(rs.getLong("erstellt_am")).thenReturn(1L);
        return rs;
    }
}
