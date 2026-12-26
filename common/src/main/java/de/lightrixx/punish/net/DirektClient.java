package de.lightrixx.punish.net;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Die Bridge baut ausgehend auf; Wiederverbindungen benötigen keine Spieler. */
public final class DirektClient implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(DirektClient.class);
    private final AtomicBoolean geschlossen = new AtomicBoolean();
    private volatile DirektVerbindung verbindung;
    private volatile Socket socket;
    private final Thread worker;

    public DirektClient(String host, int port, Supplier<TunnelSitzung> sitzungen,
                        Consumer<byte[]> empfang, Runnable anmeldung) {
        worker = Thread.ofVirtual().name("punish-tunnel-verbinden").unstarted(() -> {
            var warnungGemeldet = new AtomicBoolean();
            int pause = 1;
            while (!geschlossen.get()) {
                try (var neu = new Socket()) {
                    socket = neu;
                    if (geschlossen.get()) { return; }
                    neu.connect(new InetSocketAddress(host, port), 5000);
                    var kanal = new DirektVerbindung(neu, sitzungen.get());
                    verbindung = kanal;
                    try {
                        kanal.laufen(null, true, () -> {
                            warnungGemeldet.set(false);
                            LOG.info("Direkttunnel zum Proxy verbunden.");
                            anmeldung.run();
                        }, empfang);
                    } finally { kanal.close(); }
                    pause = 1;
                } catch (IOException | RuntimeException e) {
                    if (!geschlossen.get()) {
                        if (warnungGemeldet.compareAndSet(false, true)) {
                            LOG.warn("Direkttunnel zum Proxy nicht verbunden; Wiederverbindung läuft, Plugin-Kanal bleibt verfügbar.");
                        }
                        LOG.debug("Direkttunnel-Verbindungsdetails.", e);
                    }
                } finally { verbindung = null; socket = null; }
                if (!geschlossen.get()) {
                    try { Thread.sleep(pause * 1000L); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                    pause = Math.min(30, pause * 2);
                }
            }
        });
        worker.start();
    }

    public boolean istVerbunden() { var kanal = verbindung; return kanal != null && kanal.bereit(); }
    public boolean senden(byte[] paket) { var kanal = verbindung; return kanal != null && kanal.senden(paket); }
    public Object bindung() {
        var kanal = verbindung;
        return kanal != null && kanal.bereit() ? kanal : null;
    }

    public boolean sendeGebunden(Object bindung, byte[] paket) {
        var kanal = verbindung;
        return kanal != null && kanal == bindung && kanal.senden(paket);
    }

    @Override public void close() {
        if (!geschlossen.compareAndSet(false, true)) { return; }
        var kanal = verbindung;
        if (kanal != null) { kanal.close(); }
        var aktuell = socket;
        if (aktuell != null) {
            try { aktuell.close(); }
            catch (IOException e) { LOG.debug("Direkttunnel-Socket schließen fehlgeschlagen.", e); }
        }
        worker.interrupt();
    }
}
