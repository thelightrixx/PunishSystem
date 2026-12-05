package de.lightrixx.punish.storage.mysql;

import org.junit.jupiter.api.Test;

import java.net.ServerSocket;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class MysqlNetzZeitlimitTest {
    @Test
    void angenommeneAberNichtAntwortendeVerbindungHatEinEndlichesZeitlimit() throws Exception {
        try (var server = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            var fertig = new CountDownLatch(1);
            var worker = Thread.ofVirtual().start(() -> {
                try (var socket = server.accept()) {
                    fertig.await(20, TimeUnit.SECONDS);
                } catch (java.io.IOException e) {
                    if (!server.isClosed()) { throw new IllegalStateException(e); }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            try {
                var config = new MysqlKonfiguration("127.0.0.1", server.getLocalPort(), "nur_test", "test", "", false, 1);
                assertTimeoutPreemptively(Duration.ofSeconds(14), () ->
                        assertThrows(SQLException.class, () -> {
                            try (var verbindung = DriverManager.getConnection(config.jdbcUrl(), "test", "")) {
                                verbindung.isValid(1);
                            }
                        }));
            } finally {
                fertig.countDown();
                server.close();
                worker.join(2000);
            }
        }
    }
}
