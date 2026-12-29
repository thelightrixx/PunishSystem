package de.lightrixx.punish.update;

import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.concurrent.TimeoutException;
import static org.junit.jupiter.api.Assertions.*;

class BegrenzterDownloadTest {
    @Test void stummerAntwortkoerperEndetMitFristUndSchliesstDenSocket() throws Exception {
        try (var listener = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"));
             var client = new Socket("127.0.0.1", listener.getLocalPort());
             var server = listener.accept()) {
            assertTimeoutPreemptively(Duration.ofSeconds(2), () -> assertThrows(TimeoutException.class,
                    () -> BegrenzterDownload.lesen(client.getInputStream(), 1024, Duration.ofMillis(100))));
            assertTrue(client.isClosed());
            server.setSoTimeout(2000);
            assertEquals(-1, server.getInputStream().read(), "Auch die Gegenstelle muss das Ende sehen");
        }
    }
    @Test void groessenlimitUndVollstaendigerAntwortkoerperWerdenGeprueft() throws Exception {
        byte[] daten = new byte[]{1, 2, 3};
        assertArrayEquals(daten, BegrenzterDownload.lesen(new ByteArrayInputStream(daten), 3, Duration.ofSeconds(1)));
        assertThrows(IllegalStateException.class, () -> BegrenzterDownload.lesen(
                new ByteArrayInputStream(daten), 2, Duration.ofSeconds(1)));
    }
}
