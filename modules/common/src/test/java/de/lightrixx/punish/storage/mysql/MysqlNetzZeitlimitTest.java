package de.lightrixx.punish.storage.mysql;

import org.junit.jupiter.api.Test;

import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MysqlNetzZeitlimitTest {
    @Test
    void angenommeneAberNichtAntwortendeVerbindungHatEinEndlichesZeitlimit() throws Exception {
        try (var server = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"));
             var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            server.setSoTimeout(5000);
            var config = new MysqlKonfiguration("127.0.0.1", server.getLocalPort(), "nur_test", "test", "", false, 1);
            var verbindungsversuch = pool.submit(() -> assertThrows(SQLException.class, () -> {
                try (var verbindung = DriverManager.getConnection(config.jdbcUrl(), "test", "")) {
                    verbindung.isValid(1);
                }
            }));
            try (var socket = server.accept()) {
                socket.setSoTimeout(2000);
                Throwable ursache = verbindungsversuch.get(14, TimeUnit.SECONDS);
                while (ursache.getCause() != null) {
                    ursache = ursache.getCause();
                }
                assertInstanceOf(SocketTimeoutException.class, ursache);
                assertEquals(-1, socket.getInputStream().read(), "Der Treiber muss die Verbindung schließen");
            }
        }
    }
}
