package de.lightrixx.punish.net;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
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
    private final ArrayBlockingQueue<byte[]> ausgang = new ArrayBlockingQueue<>(64);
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
            einreihen(sitzung.senden(paket));
            return true;
        } catch (IOException e) {
            close();
            return false;
        }
    }

    private void einreihen(byte[] roh) throws IOException {
        int bytes = wartendeBytes.addAndGet(roh.length);
        if (geschlossen.get() || bytes > 8 * 1024 * 1024 || !ausgang.offer(roh)) {
            wartendeBytes.addAndGet(-roh.length);
            close();
            throw new IOException("Direkttunnel-Schreibqueue voll oder Verbindung geschlossen.");
        }
    }

    void laufen(byte[] ersterRahmen, boolean client, Runnable verbunden, Consumer<byte[]> empfang) throws IOException {
        socket.setTcpNoDelay(true);
        socket.setSoTimeout(5000);
        Thread schreiber = Thread.ofVirtual().name("punish-tunnel-schreiben").start(this::schreiben);
        long handshakeBeginn = System.nanoTime();
        waechter.scheduleAtFixedRate(() -> {
            long jetzt = System.nanoTime();
            long beginn = schreibBeginn;
            if ((beginn != 0 && jetzt - beginn > TimeUnit.SECONDS.toNanos(5))
                    || (leseBeginn != 0 && jetzt - leseBeginn > TimeUnit.SECONDS.toNanos(30))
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
                byte[] roh = ausgang.poll(10, TimeUnit.SECONDS);
                if (roh == null) {
                    if (!sitzung.istBereit()) { continue; }
                    // Keepalive erhält auch eine leere Verbindung und erkennt stille Abbrüche.
                    senden(new byte[0]);
                    continue;
                }
                wartendeBytes.addAndGet(-roh.length);
                schreibBeginn = System.nanoTime();
                try {
                    out.writeInt(roh.length);
                    out.write(roh);
                    out.flush();
                } finally {
                    schreibBeginn = 0;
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
