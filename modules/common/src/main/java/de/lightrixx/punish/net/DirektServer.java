package de.lightrixx.punish.net;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/** Optionaler Proxy-Listener. Unbekannte Backends erhalten keine authentifizierte Sitzung. */
public final class DirektServer implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(DirektServer.class);
    private final ServerSocket listener;
    private final Thread annahme;
    private final ConcurrentHashMap<String, DirektVerbindung> verbunden = new ConcurrentHashMap<>();
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<Socket, Long> anmeldeFristen = new ConcurrentHashMap<>();
    private final AtomicBoolean geschlossen = new AtomicBoolean();
    private final Semaphore plaetze;

    public DirektServer(String host, int port, int maximum, Function<String, TunnelSitzung> sitzungen,
                        BiConsumer<String, byte[]> empfang, Consumer<String> anmeldung) throws IOException {
        plaetze = new Semaphore(Math.clamp(maximum, 1, 256));
        listener = new ServerSocket();
        try {
            listener.setReuseAddress(true);
            listener.bind(new InetSocketAddress(host, port), 32);
            listener.setSoTimeout(1000);
        } catch (IOException | RuntimeException e) {
            listener.close();
            throw e;
        }
        annahme = Thread.ofVirtual().name("punish-tunnel-annehmen").start(() -> {
            while (!geschlossen.get()) {
                long jetzt = System.nanoTime();
                anmeldeFristen.forEach((socket, frist) -> {
                    if (jetzt - frist >= 0) {
                        try { socket.close(); }
                        catch (IOException e) { LOG.debug("Abgelaufene Tunnel-Anmeldung schließen fehlgeschlagen.", e); }
                    }
                });
                try {
                    Socket socket = warteAufVerbindung();
                    if (socket == null) { continue; }
                    if (!plaetze.tryAcquire()) { socket.close(); continue; }
                    sockets.add(socket);
                    anmeldeFristen.put(socket, System.nanoTime() + TimeUnit.SECONDS.toNanos(10));
                    Thread.ofVirtual().name("punish-tunnel-lesen").start(() -> {
                        String name = null;
                        DirektVerbindung verbindung = null;
                        try (socket) {
                            if (geschlossen.get()) { return; }
                            socket.setSoTimeout(5000);
                            byte[] erstes = DirektVerbindung.lesen(new DataInputStream(socket.getInputStream()), 256);
                            name = TunnelSitzung.anmeldeName(erstes);
                            TunnelSitzung sitzung = sitzungen.apply(name);
                            if (sitzung == null) { throw new IOException("Unbekannte Bridge."); }
                            verbindung = new DirektVerbindung(socket, sitzung);
                            var kanal = verbindung;
                            String backend = name;
                            verbindung.laufen(erstes, false, () -> {
                                anmeldeFristen.remove(socket);
                                var alt = verbunden.put(backend, kanal);
                                if (alt != null) { alt.close(); }
                                anmeldung.accept(backend);
                                LOG.info("Direkttunnel zu '{}' verbunden.", backend);
                            }, paket -> empfang.accept(backend, paket));
                        } catch (IOException | RuntimeException e) {
                            if (!geschlossen.get()) { LOG.debug("Direkttunnel-Verbindung beendet.", e); }
                        } finally {
                            if (verbindung != null) {
                                verbindung.close();
                                if (verbunden.remove(name, verbindung) && !geschlossen.get()) {
                                    LOG.info("Direkttunnel zu '{}' getrennt; Plugin-Kanal bleibt verfügbar.", name);
                                }
                            }
                            sockets.remove(socket);
                            anmeldeFristen.remove(socket);
                            plaetze.release();
                        }
                    });
                } catch (IOException e) {
                    if (!geschlossen.get()) { LOG.warn("Direkttunnel kann keine Verbindung annehmen.", e); }
                }
            }
        });
    }

    private Socket warteAufVerbindung() throws IOException {
        try {
            return listener.accept();
        } catch (SocketTimeoutException e) {
            // Auch ohne neue Verbindung muss die Schleife die Anmeldefristen prüfen.
            return null;
        }
    }

    public int port() { return listener.getLocalPort(); }
    public boolean istVerbunden(String name) { var kanal = verbunden.get(name); return kanal != null && kanal.bereit(); }
    public boolean senden(String name, byte[] paket) { var kanal = verbunden.get(name); return kanal != null && kanal.senden(paket); }
    public Object bindung(String name) {
        var kanal = verbunden.get(name);
        return kanal != null && kanal.bereit() ? kanal : null;
    }

    public boolean sendeGebunden(String name, Object bindung, byte[] paket) {
        var kanal = verbunden.get(name);
        return kanal != null && kanal == bindung && kanal.senden(paket);
    }

    public boolean sendeSnapshot(String name, Object bindung, List<byte[]> pakete) {
        var kanal = verbunden.get(name);
        return kanal != null && kanal == bindung && kanal.sendeSnapshot(pakete);
    }
    public void trennen(String name) { var kanal = verbunden.remove(name); if (kanal != null) { kanal.close(); } }

    @Override public void close() {
        if (!geschlossen.compareAndSet(false, true)) { return; }
        try { listener.close(); }
        catch (IOException e) { LOG.debug("Direkttunnel-Listener schließen fehlgeschlagen.", e); }
        // Ein blockierendes accept kann den Port bis zur Rückkehr aus dem Systemaufruf
        // belegen. Erst danach ist auch die Menge angenommener Sockets vollständig.
        try {
            annahme.join(TimeUnit.SECONDS.toMillis(2));
            if (annahme.isAlive()) {
                LOG.warn("Die Annahme von Direkttunneln ist nach zwei Sekunden noch nicht beendet.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.warn("Warten auf das Ende des Direkttunnel-Listeners unterbrochen.", e);
        }
        verbunden.values().forEach(DirektVerbindung::close);
        verbunden.clear();
        for (Socket socket : sockets) {
            try { socket.close(); }
            catch (IOException e) { LOG.debug("Direkttunnel-Socket schließen fehlgeschlagen.", e); }
        }
    }
}
