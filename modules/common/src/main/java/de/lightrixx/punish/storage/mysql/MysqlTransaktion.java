package de.lightrixx.punish.storage.mysql;

import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;

/** Eine physische Verbindung je fachlicher Speicheraktion, erst bei der ersten SQL-Anweisung belegt. */
public final class MysqlTransaktion implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(MysqlTransaktion.class);
    private HikariDataSource pool;
    private Connection verbindung;
    private Connection teilnehmer;
    private boolean abgebrochen;
    private boolean bestaetigt;

    public boolean aktiv() {
        return verbindung != null;
    }

    Connection teilnahme(HikariDataSource quelle) throws SQLException {
        if (abgebrochen || bestaetigt) {
            throw new SQLException("Die gemeinsame SQL-Transaktion ist bereits beendet.");
        }
        if (verbindung == null) {
            pool = quelle;
            verbindung = quelle.getConnection();
            try {
                verbindung.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
                verbindung.setAutoCommit(false);
                teilnehmer = erstelleTeilnehmer();
            } catch (SQLException | RuntimeException | Error fehler) {
                // Kein zweiter Zugriff und kein Commit auf einer nur teilweise initialisierten Verbindung.
                abgebrochen = true;
                throw fehler;
            }
        } else if (pool != quelle) {
            throw new SQLException("Eine Speicheraktion darf nur einen MySQL-Pool verwenden.");
        }
        return teilnehmer;
    }

    private Connection erstelleTeilnehmer() {
        // Die Repositories können auch einzeln mit eigener Verbindung arbeiten. Bei
        // Teilnahme schließt nur der äußere Auftrag die Verbindung und bestätigt sie.
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class}, (proxy, methode, args) -> {
                    switch (methode.getName()) {
                        case "close", "commit", "setAutoCommit" -> { return null; }
                        case "setTransactionIsolation" -> {
                            if ((int) args[0] != Connection.TRANSACTION_REPEATABLE_READ) {
                                throw new SQLException("Abweichende Isolation innerhalb der Speicheraktion.");
                            }
                            return null;
                        }
                        case "rollback" -> {
                            if (methode.getParameterCount() == 0) {
                                abgebrochen = true;
                                return null;
                            }
                        }
                        case "equals" -> { return proxy == args[0]; }
                        case "hashCode" -> { return System.identityHashCode(proxy); }
                    }
                    try {
                        return methode.invoke(verbindung, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    public void bestaetigen() {
        if (abgebrochen) {
            throw new IllegalStateException("Ein SQL-Teilauftrag wurde abgebrochen.");
        }
        if (verbindung != null) {
            try {
                verbindung.commit();
                bestaetigt = true;
            } catch (SQLException e) {
                throw new IllegalStateException("Gemeinsamer MySQL-Commit fehlgeschlagen. Datenstand prüfen.", e);
            }
        }
    }

    @Override
    public void close() {
        if (verbindung == null) { return; }
        try {
            if (!bestaetigt) { verbindung.rollback(); }
        } catch (SQLException e) {
            LOG.error("SQL-Rücknahme fehlgeschlagen. Vor weiteren Änderungen den Bestand prüfen.", e);
        } finally {
            try {
                verbindung.close();
            } catch (SQLException e) {
                LOG.warn("MySQL-Verbindung konnte nach der Speicheraktion nicht geschlossen werden.", e);
            }
        }
    }
}
