package de.lightrixx.punish.update;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.time.Duration;

/** Gemeinsame Größen- und Zeitbegrenzung für HTTP-Antwortkörper. */
public final class BegrenzterDownload {
    private BegrenzterDownload() { }

    public static byte[] lesen(InputStream in, long maxBytes, Duration restzeit) throws Exception {
        try (in) {
            if (maxBytes < 1) { throw new IllegalArgumentException("Download-Limit muss positiv sein."); }
            if (restzeit.isNegative() || restzeit.isZero()) {
                throw new java.util.concurrent.TimeoutException("HTTP-Download-Zeitlimit überschritten.");
            }
            var ergebnis = new java.util.concurrent.CompletableFuture<byte[]>();
            Thread leser = Thread.ofVirtual().name("punish-http-download").start(() -> {
                try { ergebnis.complete(leseSynchron(in, maxBytes)); }
                catch (Throwable e) { ergebnis.completeExceptionally(e); }
            });
            try {
                return ergebnis.get(restzeit.toNanos(), java.util.concurrent.TimeUnit.NANOSECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw e;
            } catch (java.util.concurrent.ExecutionException e) {
                if (e.getCause() instanceof Exception fehler) { throw fehler; }
                if (e.getCause() instanceof Error fehler) { throw fehler; }
                throw new IllegalStateException("HTTP-Antwort konnte nicht gelesen werden.", e.getCause());
            } finally {
                // Das Schließen des Antwortstroms beendet auch einen blockierenden Body-Read.
                leser.interrupt();
            }
        }
    }

    private static byte[] leseSynchron(InputStream in, long maxBytes) throws Exception {
        var puff = new ByteArrayOutputStream();
        byte[] block = new byte[8192];
        long gesamt = 0;
        int gelesen;
        while ((gelesen = in.read(block)) > 0) {
            gesamt += gelesen;
            if (gesamt > maxBytes) { throw new IllegalStateException("Unerwartete Download-Größe."); }
            puff.write(block, 0, gelesen);
        }
        return puff.toByteArray();
    }
}
