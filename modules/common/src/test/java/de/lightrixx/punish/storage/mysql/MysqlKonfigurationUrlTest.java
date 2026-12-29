package de.lightrixx.punish.storage.mysql;

import com.mysql.cj.conf.ConnectionUrl;
import com.mysql.cj.conf.DefaultPropertySet;
import com.mysql.cj.conf.PropertyDefinitions.SslMode;
import com.mysql.cj.conf.PropertyKey;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MysqlKonfigurationUrlTest {

    @Test
    void datenbankNameMitUrlZeichenWirdAbgelehnt() {
        assertThrows(IllegalArgumentException.class, () -> new MysqlKonfiguration(
                "127.0.0.1", 3306, "db?allowMultiQueries=true", "u", "p", false, 5));
        assertThrows(IllegalArgumentException.class, () -> new MysqlKonfiguration(
                "127.0.0.1", 3306, "db&autoDeserialize=true", "u", "p", false, 5));
        assertThrows(IllegalArgumentException.class, () -> new MysqlKonfiguration(
                "127.0.0.1", 3306, "db/../../x", "u", "p", false, 5));
        assertThrows(IllegalArgumentException.class, () -> new MysqlKonfiguration(
                "127.0.0.1", 3306, "db#x", "u", "p", false, 5));
    }

    @Test
    void hostMitUrlZeichenWirdAbgelehnt() {
        assertThrows(IllegalArgumentException.class, () -> new MysqlKonfiguration(
                "evil.example/x?y", 3306, "db", "u", "p", false, 5));
        assertThrows(IllegalArgumentException.class, () -> new MysqlKonfiguration(
                "evil.example&y", 3306, "db", "u", "p", false, 5));
    }

    @Test
    void aktiviertesTlsIstFuerConnectorJVerbindlich() {
        assertEquals(SslMode.REQUIRED, eigenschaften(true).getEnumProperty(PropertyKey.sslMode).getValue());
    }

    @Test
    void publicKeyAbrufNurOhneTls() {
        assertTrue(eigenschaften(false).getBooleanProperty(PropertyKey.allowPublicKeyRetrieval).getValue());
        assertFalse(eigenschaften(true).getBooleanProperty(PropertyKey.allowPublicKeyRetrieval).getValue(),
                "Mit TLS darf der Public-Key-Abruf nicht nötig sein und öffnet nur eine MITM-Fläche.");
    }

    private static DefaultPropertySet eigenschaften(boolean tls) {
        var konfiguration = new MysqlKonfiguration("db.example", 3306, "db", "u", "", tls, 5);
        var url = ConnectionUrl.getConnectionUrlInstance(konfiguration.jdbcUrl(), null);
        var eigenschaften = new DefaultPropertySet();
        eigenschaften.initializeProperties(url.getMainHost().exposeAsProperties());
        return eigenschaften;
    }

    @Test
    void ipv6UndNormaleNamenBleibenGueltig() {
        assertEquals("jdbc:mysql://[::1]:3306/db?sslMode=DISABLED", new MysqlKonfiguration(
                "[::1]", 3306, "db", "u", "p", false, 5).jdbcUrl()
                .split("&")[0]);
        assertEquals("jdbc:mysql://db-host:3306/my_db.1?sslMode=DISABLED", new MysqlKonfiguration(
                "db-host", 3306, "my_db.1", "u", "p", false, 5).jdbcUrl()
                .split("&")[0]);
    }
}
