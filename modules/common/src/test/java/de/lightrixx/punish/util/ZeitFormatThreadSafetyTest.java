package de.lightrixx.punish.util;

import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class ZeitFormatThreadSafetyTest {

    @Test
    void gleichzeitigeZonenwechselUndFormatierungBleibtKonsistent() throws Exception {
        ZoneId berlin = ZoneId.of("Europe/Berlin");
        ZoneId utc = ZoneId.of("UTC");
        long probe = 1700000000000L;

        ZoneId vorher = ZeitFormat.anzeigeZone();
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            ZeitFormat.setAnzeigeZone(berlin);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < 200; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    assertTrue(start.await(5, TimeUnit.SECONDS), "Teststart fehlt");
                    if (idx % 10 == 0) {
                        ZeitFormat.setAnzeigeZone(idx % 20 == 0 ? berlin : utc);
                    }
                    return ZeitFormat.formatZeitpunkt(probe);
                }));
            }
            start.countDown();
            for (Future<String> f : futures) {
                String ergebnis = f.get(10, TimeUnit.SECONDS);
                assertTrue("14.11.2023 23:13".equals(ergebnis) || "14.11.2023 22:13".equals(ergebnis),
                        "Zeitpunkt muss zu Berlin oder UTC passen: " + ergebnis);
            }
        } finally {
            ZeitFormat.setAnzeigeZone(vorher);
        }
    }

    @Test
    void nullZoneWirdIgnoriert() {
        ZoneId vorher = ZeitFormat.anzeigeZone();
        ZeitFormat.setAnzeigeZone(null);
        assertEquals(vorher, ZeitFormat.anzeigeZone());
    }
}
