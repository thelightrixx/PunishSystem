package de.lightrixx.punish.velocity;

import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.net.Protokoll;
import org.slf4j.Logger;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** Empfangsstand der Bridges. Bereits bekannte HELLO-IDs überleben einen Verbindungswechsel. */
final class TunnelSequenzen {

    private static final long WARN_INTERVALL_MILLIS = 60_000L;
    private final Logger logger;
    private final Consumer<String> beiNeustart;
    private final ConcurrentHashMap<String, Protokoll.SequenzPruefer> empfangsPruefer =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> letzteHelloSequenzen =
            new ConcurrentHashMap<>();
    private final Set<String> angemeldeteBruecken = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, Long> letzteSeqWarnung =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ArrayDeque<String>>
            helloSessionen = new ConcurrentHashMap<>();
    private static final int MAX_HELLO_SESSIONEN = 128;

    TunnelSequenzen(Logger logger, Consumer<String> beiNeustart) {
        this.logger = logger;
        this.beiNeustart = beiNeustart;
    }

    boolean angemeldet(String name) {
        return angemeldeteBruecken.contains(name);
    }

    boolean anmelden(String name) {
        return angemeldeteBruecken.add(name);
    }

    void trenne(String name) {
        angemeldeteBruecken.remove(name);
        empfangsPruefer.remove(name);
        letzteHelloSequenzen.remove(name);
    }

    boolean helloGueltig(String kanalName, String gemeldet, int version) {
        if (version < Protokoll.MIN_VERSION || version > Protokoll.VERSION) {
            logger.error("Bridge auf '{}' meldet Protokoll v{} (unterstützt v{}-v{}). Update erforderlich, Sync ABGELEHNT.",
                    kanalName, version, Protokoll.MIN_VERSION, Protokoll.VERSION);
            return false;
        }
        // Ohne eigene Konfiguration übernimmt die Bridge den Namen erst aus der Bestätigung.
        String name = gemeldet == null ? "" : gemeldet.trim();
        if (!name.isEmpty() && !ServerScope.UNBEKANNT_WERT.equalsIgnoreCase(name)
                && !kanalName.equals(ServerScope.normalisiereServerName(name))) {
            logger.error("Bridge-HELLO von '{}' abgewiesen. netzwerk.server-name passt nicht zur Velocity-Verbindung.",
                    kanalName);
            return false;
        }
        return true;
    }

    /** Erst ein gültiges HELLO erlaubt Folgenachrichten. Normale Aktualisierungen behalten den Empfangsstand. */
    byte[] pruefen(String schluessel, byte[] klar) {
        if (klar == null || klar.length == 0) {
            return null;
        }
        if ("?".equals(schluessel)) {
            logger.warn("Tunnel-Nachricht ohne gültigen Velocity-Servernamen verworfen.");
            return null;
        }
        Protokoll.SequenzRahmen rahmen;
        try {
            rahmen = Protokoll.entrahmeSequenz(klar);
        } catch (IOException | RuntimeException e) {
            logger.debug("Tunnel-Sequenzrahmen ungültig, verworfen.", e);
            return null;
        }
        byte[] paket = rahmen.paket();
        if (paket.length < 1) {
            return null;
        }
        int typ = paket[0] & 0xFF;
        if (typ == Protokoll.HELLO) {
            String session;
            try {
                var hello = Protokoll.leseHello(Protokoll.paket(paket).nutzdaten());
                // Ein abgewiesenes HELLO darf auch die Empfangssequenz nicht zurücksetzen.
                if (!helloGueltig(schluessel, hello.serverName(), hello.protokollVersion())) {
                    return null;
                }
                session = hello.sessionId();
            } catch (IOException | RuntimeException e) {
                logger.debug("HELLO ohne lesbare Session-ID verworfen.", e);
                return null;
            }
            if (session == null || session.isBlank()) {
                logger.warn("HELLO von '{}' ohne Session-ID verworfen (Protokoll v{}).",
                        schluessel, Protokoll.VERSION);
                return null;
            }
            if (!helloSessionNeu(schluessel, session)) {
                logger.warn("HELLO-Replay von '{}' verworfen (Session bereits gesehen).", schluessel);
                return null;
            }
            boolean neustart = !rahmen.sequenziert();
            if (rahmen.sequenziert()) {
                Long vorher = letzteHelloSequenzen.put(schluessel, rahmen.sequenz());
                if (vorher != null && rahmen.sequenz() <= vorher) {
                    neustart = true;
                    beiNeustart.accept(schluessel);
                }
            }
            if (neustart) {
                empfangsPruefer.computeIfAbsent(schluessel,
                        k -> new Protokoll.SequenzPruefer()).zuruecksetzen();
            }
            return paket;
        }
        if (!angemeldet(schluessel)) {
            logger.debug("Tunnel-Nachricht von '{}' vor HELLO verworfen (Hello-Gating).", schluessel);
            return null;
        }
        if (!rahmen.sequenziert()) {
            seqWarnung(schluessel);
            return null;
        }
        var pruefer = empfangsPruefer.computeIfAbsent(schluessel,
                k -> new Protokoll.SequenzPruefer());
        if (pruefer.akzeptiere(rahmen.sequenz())) {
            return paket;
        }
        if (pruefer.brauchtResync(rahmen.sequenz())) {
            logger.warn("Tunnel-Replay-Fenster für '{}' verlassen (seq {}), "
                    + "warte auf Re-HELLO (Join-/Refresh-Heilung der Bridge).",
                    schluessel, rahmen.sequenz());
        } else {
            logger.debug("Tunnel-Replay für '{}' verworfen (seq {}).", schluessel, rahmen.sequenz());
        }
        return null;
    }

    private boolean helloSessionNeu(String server, String session) {
        ArrayDeque<String> liste = helloSessionen.computeIfAbsent(
                server, k -> new ArrayDeque<>());
        synchronized (liste) {
            if (liste.contains(session)) {
                return false;
            }
            liste.addLast(session);
            while (liste.size() > MAX_HELLO_SESSIONEN) {
                liste.removeFirst();
            }
            return true;
        }
    }

    private void seqWarnung(String schluessel) {
        long jetzt = System.currentTimeMillis();
        Long letzte = letzteSeqWarnung.get(schluessel);
        if (letzte == null || jetzt - letzte > WARN_INTERVALL_MILLIS) {
            letzteSeqWarnung.put(schluessel, jetzt);
            logger.warn("Tunnel-Nachricht von '{}' ohne gültigen Sequenzrahmen/Protokoll verworfen "
                    + "(erwartet v{}).", schluessel, Protokoll.VERSION);
        } else {
            logger.debug("Tunnel-Nachricht von '{}' ohne gültigen Sequenzrahmen verworfen.", schluessel);
        }
    }
}
