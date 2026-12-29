package de.lightrixx.punish.storage;

import java.sql.Connection;
import java.sql.SQLException;

/** Repositories schließen ihre JDBC-Verbindung. Der gemeinsame Pool gehört der Plattform. */
@FunctionalInterface
interface SqlZugang {
    Connection verbindung() throws SQLException;
}
