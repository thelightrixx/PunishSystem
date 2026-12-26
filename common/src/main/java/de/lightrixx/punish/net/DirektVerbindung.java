package de.lightrixx.punish.net;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/** Ein Leser, ein geordneter Schreiber und feste Speicher-/Netzwerkgrenzen je Verbindung. */
final class DirektVerbindung implements AutoCloseable {
    private final Socket socket;
    private final TunnelSitzung sitzung;
    private record Sendung(List<byte[]> pakete, boolean roh, int bytes, boolean snapshot) { }

    private final ArrayBlockingQueue<Sendung> ausgang = new ArrayBlockingQueue<>(64);
    private final AtomicBoolean snapshotLaeuft = new AtomicBoolean();
    private final AtomicInteger wartendeBytes = new AtomicInteger();
    private final AtomicBoolean geschlossen = new AtomicBoolean();
    private volatile long schreibBeginn;
    private volatile long leseBeginn;
    private final java.util.concurrent.ScheduledExecutorService waechter =
            Executors.newSingleThreadScheduledExecutor(r -> Thread.ofPlatform().daemon().name("punish-tunnel-frist").unstarted(r));

    DirektVerbindung(Socket socket, TunnelSitzung sitzung) {
        this.socket = socket;
        this.sitzung = sitzung;
    }

    boolean bereit() { return !geschlossen.get() && sitzung.istBereit(); }

    synchronized boolean senden(byte[] paket) {
        if (!bereit()) { return false; }
        try {
            if (paket.length > Protokoll.MAX_NUTZDATEN + 64) {
                throw new IOException("Tunnel-Paket zu groß.");
            }
            einreihen(new Sendung(List.of(paket.clone()), false,
                    paket.length + TunnelSitzung.DATEN_RAHMEN_BYTES, false));
            return true;
        } catch (IOException e) {
            close();
            return false;
        }
    }

    synchronized boolean sendeSnapshot(List<byte[]> pakete) {
        if (!bereit() || !snapshotLaeuft.compareAndSet(false, true)) { return false; }
        long bytes = 0;
        for (byte[] paket : pakete) {
            bytes += (long) paket.length + TunnelSitzung.DATEN_RAHMEN_BYTES;
            if (paket.length > Protokoll.MAX_NUTZDATEN + 64 || bytes > StrafSyncProtokoll.MAX_SNAPSHOT_BYTES) {
                snapshotLaeuft.set(false);
                return false;
            }
        }
        // Der Schreiber übernimmt die geordnete Serie als einen Auftrag. Die Regelqueue
        // bleibt für Deltas verfügbar und wartet ausschließlich auf dem Schreiber.
        if (!ausgang.offer(new Sendung(pakete.stream().map(byte[]::clone).toList(), false, 0, true))) {
            snapshotLaeuft.set(false);
            return false;
        }
        return true;
    }

    private void einreihen(byte[] roh) throws IOException {
        einreihen(new Sendung(List.of(roh), true, roh.length, false));
    }

    private void einreihen(Sendung sendung) throws IOException {
        int bytes = wartendeBytes.addAndGet(sendung.bytes());
        if (geschlossen.get() || bytes > 8 * 1024 * 1024 || !ausgang.offer(sendung)) {
            wartendeBytes.addAndGet(-sendung.bytes());
            close();
            throw new IOException("Direkttunnel-Schreibqueue voll oder Verbindung geschlossen.");
        }
    }

    void laufen(byte[] ersterRahmen, boolean client, Runnable verbunden, Consumer<byte[]> empfang) throws IOException {
        socket.setTcpNoDelay(true);
        socket.setSoTimeout(5000);
        // Unter Windows kann der virtuelle Socket-Schreiber bei großen Serien trotz lesender
        // Gegenstelle bis zur Frist hängen. Pro zugelassener Verbindung gibt es genau einen Schreiber.
        Thread.Builder schreibThread = java.io.File.separatorChar == '\\'
                ? Thread.ofPlatform().daemon() : Thread.ofVirtual();
        Thread schreiber = schreibThread.name("punish-tunnel-schreiben").start(this::schreiben);
        long handshakeBeginn = System.nanoTime();
        waechter.scheduleAtFixedRate(() -> {
            long jetzt = System.nanoTime();
            long beginn = schreibBeginn;
            long lesenSeit = leseBeginn;
            if ((beginn != 0 && jetzt - beginn > TimeUnit.SECONDS.toNanos(5))
                    || (lesenSeit != 0 && jetzt - lesenSeit > TimeUnit.SECONDS.toNanos(30))
                    || (!sitzung.istBereit() && jetzt - handshakeBeginn > TimeUnit.SECONDS.toNanos(10))) {
                close();
            }
        }, 1, 1, TimeUnit.SECONDS);
        try (var in = new DataInputStream(socket.getInputStream())) {
            if (client) { einreihen(sitzung.beginnen()); }
            byte[] roh = ersterRahmen;
            while (!geschlossen.get()) {
                if (roh == null) {
                    leseBeginn = System.nanoTime();
                    try { roh = lesen(in, sitzung.istBereit() ? TunnelSitzung.MAX_RAHMEN : 256); }
                    finally { leseBeginn = 0; }
                }
                TunnelSitzung.Empfang ergebnis;
                synchronized (this) {
                    ergebnis = sitzung.empfangen(roh);
                    if (ergebnis.antwort() != null) { einreihen(ergebnis.antwort()); }
                }
                if (ergebnis.verbunden()) {
                    socket.setSoTimeout(30000);
                    verbunden.run();
                }
                if (ergebnis.paket() != null) { empfang.accept(ergebnis.paket()); }
                roh = null;
            }
        } finally {
            close();
            schreiber.interrupt();
        }
    }

    static byte[] lesen(DataInputStream in, int maximum) throws IOException {
        int laenge = in.readInt();
        if (laenge < 1 || laenge > maximum) { throw new IOException("Ungültige Direkttunnel-Paketgröße."); }
        byte[] daten = new byte[laenge];
        in.readFully(daten);
        return daten;
    }

    private void schreiben() {
        try (var out = new DataOutputStream(socket.getOutputStream())) {
            while (!geschlossen.get()) {
                Sendung sendung = ausgang.poll(10, TimeUnit.SECONDS);
                if (sendung == null) {
                    if (!sitzung.istBereit()) { continue; }
                    // Keepalive erhält auch eine leere Verbindung und erkennt stille Abbrüche.
                    senden(new byte[0]);
                    continue;
                }
                wartendeBytes.addAndGet(-sendung.bytes());
                try {
                    for (byte[] paket : sendung.pakete()) {
                        if (geschlossen.get()) { return; }
                        byte[] roh = sendung.roh() ? paket : sitzung.senden(paket);
                        schreibBeginn = System.nanoTime();
                        try {
                            out.writeInt(roh.length);
                            out.write(roh);
                            out.flush();
                        } finally {
                            schreibBeginn = 0;
                        }
                    }
                } finally {
                    if (sendung.snapshot()) { snapshotLaeuft.set(false); }
                }
            }
        } catch (IOException e) {
            org.slf4j.LoggerFactory.getLogger(DirektVerbindung.class).debug("Direkttunnel-Schreiber beendet.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            close();
        }
    }

    @Override public void close() {
        if (!geschlossen.compareAndSet(false, true)) { return; }
        waechter.shutdownNow();
        ausgang.clear();
        try { socket.close(); }
        catch (IOException e) { org.slf4j.LoggerFactory.getLogger(DirektVerbindung.class).debug("Tunnelsocket schließen fehlgeschlagen.", e); }
    }
}
