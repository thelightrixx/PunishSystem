package de.lightrixx.punish.velocity;

import de.lightrixx.punish.storage.IoExecutor;
import de.lightrixx.punish.storage.mysql.MysqlVerbindung;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ModerationsSpeicherMysqlTest {
    @TempDir File ordner;

    static boolean datenbankKonfiguriert() {
        return sqlWert("db", null) != null && sqlWert("user", null) != null;
    }

    private static String sqlWert(String name, String standard) {
        String wert = System.getProperty("punish.it." + name);
        if (wert == null || wert.isBlank()) wert = System.getenv("PUNISH_IT_" + name.toUpperCase(java.util.Locale.ROOT));
        return wert == null || wert.isBlank() ? standard : wert;
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIf("datenbankKonfiguriert")
    void echteSqlGesamtaktionWirdZurueckgenommenUndErfolgreicherWiederanlaufUeberstehtNeuladen() {
        var mysql = MysqlVerbindung.oeffnen(new de.lightrixx.punish.storage.mysql.MysqlKonfiguration(
                sqlWert("host", "127.0.0.1"), Integer.parseInt(sqlWert("port", "3306")),
                sqlWert("db", null), sqlWert("user", null), sqlWert("password", ""), false, 5));
        var io = new IoExecutor();
        try {
            de.lightrixx.punish.storage.mysql.MysqlSchema.initialisieren(mysql);
            var yaml = new SnakeYamlSpeicher();
            var config = mock(VelocityKonfiguration.class);
            var uuid = java.util.UUID.randomUUID();
            var warns = new de.lightrixx.punish.storage.WarnRepository(mysql, io);
            warns.laden();
            var historyRepo = new de.lightrixx.punish.storage.HistoryRepository(mysql, io);
            historyRepo.laden();
            var history = new de.lightrixx.punish.service.HistoryService(historyRepo);
            var warn = new de.lightrixx.punish.service.WarnService(warns, history, null, null, null, null, null);
            var dienst = new ModerationsDienst(new ModerationsSpeicher(ordner, yaml, io, mysql, "faelle"),
                    new ModerationsSpeicher(ordner, yaml, io, mysql, "chatfilter-pruefung"), config);
            dienst.laden();
            history.aktionsSammlerHinzufuegen(dienst::historyNeu);
            var regel = new Strafkatalog.Regel("spam", "Filter", 3_600_000L,
                    List.of(new Strafkatalog.Stufe("warn", "", 0)));
            java.util.function.Supplier<ModerationsDienst.Fall> aktion = () -> {
                var ereignisse = dienst.erfasse(() -> warn.hinzufuegen(uuid, "Ziel", "Filter", "Team"));
                return dienst.katalogAngewendet(uuid, "Ziel", regel, 1, 0, "Team", ereignisse);
            };

            assertThrows(IllegalStateException.class, () -> dienst.bestaetigt(() -> {
                aktion.get();
                io.ausfuehren(() -> { throw new IllegalStateException("Nachfolgender Test-Schreibfehler"); });
                return null;
            }));
            assertTrue(warns.finden(uuid).isEmpty());
            assertTrue(history.findeSpielerHistory(uuid, 100).isEmpty());
            assertTrue(dienst.faelle(uuid).isEmpty());
            warns.laden();
            historyRepo.laden();
            dienst.laden();
            assertTrue(warns.finden(uuid).isEmpty());
            assertTrue(history.findeSpielerHistory(uuid, 100).isEmpty());
            assertTrue(dienst.faelle(uuid).isEmpty());

            var fall = dienst.bestaetigt(aktion);
            warns.laden();
            historyRepo.laden();
            var neu = new ModerationsDienst(new ModerationsSpeicher(ordner, yaml, io, mysql, "faelle"),
                    new ModerationsSpeicher(ordner, yaml, io, mysql, "chatfilter-pruefung"), config);
            neu.laden();
            assertEquals(1, warns.finden(uuid).size());
            assertEquals(1, history.findeSpielerHistory(uuid, 100).size());
            assertEquals(fall, neu.fall(fall.id()));
            assertEquals(history.findeSpielerHistory(uuid, 100).getFirst().id(), fall.eintraege().getLast().referenz());
        } finally {
            assertTrue(io.herunterfahren(10, TimeUnit.SECONDS));
            mysql.schliessen();
        }
    }

    @Test
    void yamlDatenWerdenNurBeiFehlendemMysqlMetastandTransaktionalImportiert() throws Exception {
        var yaml = new SnakeYamlSpeicher();
        yaml.speichern(Map.of("zaehler", 17L, "eintraege", List.of(Map.of("id", 12L, "name", "Fall"))),
                new File(ordner, "faelle.yml"));
        var mysql = mock(MysqlVerbindung.class);
        var verbindung = mock(Connection.class);
        var lesen = mock(PreparedStatement.class);
        var schreiben = mock(PreparedStatement.class);
        var rs = mock(ResultSet.class);
        when(mysql.verbindung()).thenReturn(verbindung);
        when(verbindung.prepareStatement(startsWith("SELECT"))).thenReturn(lesen);
        when(verbindung.prepareStatement(startsWith("INSERT"))).thenReturn(schreiben);
        when(lesen.executeQuery()).thenReturn(rs);
        var io = new IoExecutor();
        try {
            var speicher = new ModerationsSpeicher(ordner, yaml, io, mysql, "faelle");
            speicher.laden();
            assertEquals(1, speicher.alle().size());
            assertEquals(18L, speicher.naechsteId());
            verify(verbindung).commit();
            verify(schreiben).setLong(2, 12L);
            verify(schreiben).setLong(2, 17L);
            clearInvocations(verbindung, schreiben);
            when(rs.next()).thenReturn(true, false);
            when(rs.getLong(1)).thenReturn(0L);
            when(rs.getLong(3)).thenReturn(17L);
            when(rs.getString(2)).thenReturn("{}");
            var leererBestand = new ModerationsSpeicher(ordner, yaml, io, mysql, "faelle");
            leererBestand.laden();
            assertTrue(leererBestand.alle().isEmpty());
            assertEquals(18, leererBestand.naechsteId());
            verify(verbindung, never()).commit();
        } finally {
            assertTrue(io.herunterfahren(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void defekteYamlStrukturWirdNichtAlsLeererBestandUeberschrieben() {
        var yaml = new SnakeYamlSpeicher();
        yaml.speichern(Map.of("eintraege", "kaputt"), new File(ordner, "faelle.yml"));
        var io = new IoExecutor();
        try {
            assertThrows(IllegalStateException.class, () -> new ModerationsSpeicher(ordner, yaml, io, null, "faelle").laden());
        } finally {
            assertTrue(io.herunterfahren(5, TimeUnit.SECONDS));
        }
    }
}
