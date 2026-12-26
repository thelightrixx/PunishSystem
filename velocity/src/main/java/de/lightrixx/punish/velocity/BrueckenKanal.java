package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.messages.ChannelIdentifier;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.net.DirektServer;
import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.net.StrafSyncProtokoll;
import de.lightrixx.punish.net.TunnelSignatur;
import de.lightrixx.punish.net.TunnelSitzung;
import de.lightrixx.punish.service.MessageService;
import de.lightrixx.punish.storage.IpMuteRepository;
import de.lightrixx.punish.storage.MuteRepository;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class BrueckenKanal {

    private final PunishVelocity plugin;
    private volatile VelocityAuftragsPlaner planer;

    void setPlaner(VelocityAuftragsPlaner planer) {
        this.planer = Objects.requireNonNull(planer);
    }
    private final ProxyServer proxy;
    private final Logger logger;
    private final MuteRepository muteRepository;
    private final IpMuteRepository ipMuteRepository;
    private volatile de.lightrixx.punish.storage.BanRepository banRepository;
    private volatile de.lightrixx.punish.storage.TimeoutRepository timeoutRepository;
    private volatile de.lightrixx.punish.storage.FreezeRepository freezeRepository;
    private volatile MessageService nachrichten;
    private volatile ModellVerteilung modellVerteilung;
    private volatile TextVerteilung textVerteilung;
    private volatile de.lightrixx.punish.service.BroadcastService broadcastService;
    private volatile String pluginVersion = "";
    private record BrueckenSchluessel(byte[] proxyZuBridge, byte[] bridgeZuProxy) {
    }
    private volatile Map<String, BrueckenSchluessel> brueckenSchluessel = Map.of();
    private final java.util.concurrent.ConcurrentHashMap<String, Long> letzteAuthWarnung =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final long AUTH_WARN_INTERVALL_MILLIS = 60L * 1000L;
    private final BridgeMeldungen meldungen = new BridgeMeldungen();
    private final java.util.Set<String> gemeldeteVersionen =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final java.util.concurrent.ConcurrentHashMap<String, Long> letzterVollSync =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Set<String> laufendeVollSyncs =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    static final long VOLL_SYNC_INTERVALL_MILLIS = 30L * 60L * 1000L;
    private final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicLong> sendeSeq =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<String, Protokoll.SequenzPruefer> empfangsPruefer =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<String, Long> letzteHelloSequenzen =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<String, Integer> protokollVersionen =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Set<String> helloBekannt =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final java.util.concurrent.ConcurrentHashMap<String, Long> letzteSeqWarnung =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<String, java.util.ArrayDeque<String>>
            helloSessionen = new java.util.concurrent.ConcurrentHashMap<>();
    private static final int MAX_HELLO_SESSIONEN = 128;
    private final java.util.concurrent.ConcurrentHashMap<String, de.lightrixx.punish.net.TunnelSitzung> pluginSitzungen =
            new java.util.concurrent.ConcurrentHashMap<>();
    private volatile de.lightrixx.punish.net.DirektServer direkt;
    private volatile java.util.function.BiConsumer<RegisteredServer, byte[]> tunnelEmpfang;
    private String direktAdresse = "";

    private final ChannelIdentifier kanalId =
            MinecraftChannelIdentifier.from(Protokoll.KANAL);

    public BrueckenKanal(PunishVelocity plugin, ProxyServer proxy, Logger logger,
                         MuteRepository muteRepository) {
        this(plugin, proxy, logger, muteRepository, null);
    }

    public BrueckenKanal(PunishVelocity plugin, ProxyServer proxy, Logger logger,
                         MuteRepository muteRepository, IpMuteRepository ipMuteRepository) {
        Objects.requireNonNull(plugin, "Das Plugin darf nicht null sein.");
        this.plugin = plugin;
        this.proxy = Objects.requireNonNull(proxy, "Der Proxy darf nicht null sein.");
        this.logger = Objects.requireNonNull(logger, "Der Logger darf nicht null sein.");
        this.muteRepository = Objects.requireNonNull(muteRepository, "Das MuteRepository darf nicht null sein.");
        this.ipMuteRepository = ipMuteRepository;
    }

    public void registrieren() {
        try {
            proxy.getChannelRegistrar().register(kanalId);
            logger.info("Bridge-Kanal '{}' registriert.", Protokoll.KANAL);
        } catch (Exception e) {
            logger.warn("Bridge-Kanal konnte nicht registriert werden.", e);
        }
    }

    public ChannelIdentifier kanalId() {
        return kanalId;
    }

    public void setBanRepository(de.lightrixx.punish.storage.BanRepository banRepository) {
        this.banRepository = banRepository;
    }

    public void setTimeoutRepository(de.lightrixx.punish.storage.TimeoutRepository timeoutRepository) {
        this.timeoutRepository = timeoutRepository;
    }

    public void setFreezeRepository(de.lightrixx.punish.storage.FreezeRepository freezeRepository) {
        this.freezeRepository = freezeRepository;
    }

    public void setMessageService(MessageService nachrichten) {
        this.nachrichten = nachrichten;
    }

    public void setModellVerteilung(ModellVerteilung modellVerteilung) {
        this.modellVerteilung = modellVerteilung;
    }

    public void setTextVerteilung(TextVerteilung textVerteilung) {
        this.textVerteilung = textVerteilung;
    }

    public boolean textSyncAnAlle() {
        TextVerteilung verteilung = textVerteilung;
        if (verteilung == null) {
            logger.debug("Text-Sync ohne Dienst verworfen.");
            return false;
        }
        try {
            if (!verteilung.aktiv()) {
                return false;
            }
            return verteilung.syncAnAlle();
        } catch (Exception e) {
            logger.warn("Text-Sync konnte nicht angestoßen werden.", e);
            return false;
        }
    }

    public boolean textWortHinzufuegen(String wort) {
        TextVerteilung verteilung = textVerteilung;
        if (verteilung == null) {
            logger.debug("Text-Wort ohne Dienst verworfen.");
            return false;
        }
        try {
            return verteilung.wortHinzufuegen(wort);
        } catch (Exception e) {
            logger.warn("Text-Wort konnte nicht übernommen werden.", e);
            return false;
        }
    }

    public List<String> textWoerter() {
        TextVerteilung verteilung = textVerteilung;
        if (verteilung == null) {
            throw new IllegalStateException("Zentrale Wortliste ist nicht verfügbar.");
        }
        return verteilung.woerter();
    }

    public TextVerteilung.WortAenderung textWortBearbeiten(String wort, boolean hinzufuegen) {
        TextVerteilung verteilung = textVerteilung;
        if (verteilung == null) {
            return new TextVerteilung.WortAenderung(TextVerteilung.WortStatus.DATEIFEHLER, 0, false);
        }
        return verteilung.bearbeiteWort(wort, hinzufuegen);
    }

    public boolean textWortEntfernen(String wort) {
        TextVerteilung verteilung = textVerteilung;
        if (verteilung == null) {
            logger.debug("Text-Wort-Entfernen ohne Dienst verworfen.");
            return false;
        }
        try {
            return verteilung.wortEntfernen(wort);
        } catch (Exception e) {
            logger.warn("Wort konnte nicht entfernt werden.", e);
            return false;
        }
    }

    public boolean textNeuLadenAnAlle() {
        TextVerteilung verteilung = textVerteilung;
        return verteilung != null && verteilung.laden() && verteilung.syncAnAlle();
    }

    public void setBroadcastService(de.lightrixx.punish.service.BroadcastService broadcastService) {
        this.broadcastService = broadcastService;
    }

    public void setPluginVersion(String pluginVersion) {
        this.pluginVersion = pluginVersion == null ? "" : pluginVersion.trim();
    }

    static List<String> doppelteSecretNamen(Map<String, String> secrets) {
        List<String> doppelt = new ArrayList<>();
        if (secrets == null) {
            return doppelt;
        }
        Map<String, String> erste = new LinkedHashMap<>();
        for (Map.Entry<String, String> eintrag : secrets.entrySet()) {
            String wert = eintrag.getValue() == null ? "" : eintrag.getValue().trim();
            if (wert.isEmpty()) {
                continue;
            }
            if (erste.putIfAbsent(wert, eintrag.getKey()) != null) {
                doppelt.add(eintrag.getKey());
            }
        }
        return doppelt;
    }

    /**
     * Setzt pro Bridge ein eigenes Secret. Der Servername ist der kanonische
     * Velocity-Name. Fehlt ein Eintrag, wird die Bridge fail-closed abgewiesen.
     */
    public void setBridgeSecrets(Map<String, String> secrets) {
        List<String> doppelte = doppelteSecretNamen(secrets);
        if (!doppelte.isEmpty()) {
            logger.warn("netzwerk.bridge-secrets: identisches Secret für {} – eine "
                    + "kompromittierte Bridge kann damit Pakete der anderen signieren. "
                    + "Pro Bridge ein eigenes Secret setzen.", String.join(", ", doppelte));
        }
        Map<String, BrueckenSchluessel> neu = new LinkedHashMap<>();
        if (secrets != null) {
            for (Map.Entry<String, String> eintrag : secrets.entrySet()) {
                String name = de.lightrixx.punish.model.ServerScope
                        .normalisiereServerName(eintrag.getKey());
                if (name == null) {
                    logger.warn("netzwerk.bridge-secrets: ungültiger Servername '{}' ignoriert.",
                            eintrag.getKey());
                    continue;
                }
                String secret = eintrag.getValue() == null ? "" : eintrag.getValue().trim();
                if (secret.isEmpty()) {
                    continue;
                }
                if (de.lightrixx.punish.net.TunnelSignatur.istSchwach(secret)) {
                    logger.warn("Tunnel-Secret für '{}' ist kürzer als {} Zeichen – "
                            + "Bridge wird fail-closed abgewiesen.",
                            name, de.lightrixx.punish.net.TunnelSignatur.MINDESTLAENGE);
                    continue;
                }
                byte[] hin = de.lightrixx.punish.net.TunnelSignatur.schluesselAus(secret,
                        de.lightrixx.punish.net.TunnelSignatur.Richtung.PROXY_ZU_BRIDGE);
                byte[] zurueck = de.lightrixx.punish.net.TunnelSignatur.schluesselAus(secret,
                        de.lightrixx.punish.net.TunnelSignatur.Richtung.BRIDGE_ZU_PROXY);
                neu.put(name, new BrueckenSchluessel(hin, zurueck));
            }
        }
        var bisher = this.brueckenSchluessel;
        this.brueckenSchluessel = Map.copyOf(neu);
        for (var eintrag : bisher.entrySet()) {
            var aktuell = neu.get(eintrag.getKey());
            if (aktuell == null || !java.util.Arrays.equals(aktuell.proxyZuBridge(), eintrag.getValue().proxyZuBridge())
                    || !java.util.Arrays.equals(aktuell.bridgeZuProxy(), eintrag.getValue().bridgeZuProxy())) {
                pluginSitzungen.remove(eintrag.getKey());
                var server = direkt;
                if (server != null) { server.trennen(eintrag.getKey()); }
                neueTransportSitzung(eintrag.getKey());
            }
        }
        if (neu.isEmpty()) {
            logger.warn("Tunnel-Signatur inaktiv (keine netzwerk.bridge-secrets): "
                    + "Fail-closed – Tunnel-Nachrichten werden abgewiesen, bis pro Bridge ein "
                    + "eigenes Secret gesetzt ist.");
        } else {
            logger.info("Tunnel-Signatur aktiv für {} Bridge(s), richtungsgebunden.", neu.size());
        }
    }

    public boolean tunnelSigniert() {
        return !brueckenSchluessel.isEmpty();
    }

    public void sendeAn(RegisteredServer server, byte[] paket) {
        if (server == null || paket == null) {
            return;
        }
        BrueckenSchluessel paar = signaturSchluessel(server);
        if (paar == null) {
            versandOhneSecretBlockiert();
            throw new IllegalStateException("Tunnel-Versand ohne Bridge-Secret blockiert.");
        }
        var sperre = sendeSeq.computeIfAbsent(schluesselFuer(server),
                k -> new java.util.concurrent.atomic.AtomicLong());
        synchronized (sperre) {
            sendeSigniert(server, paket, paar);
        }
    }

    private record Transport(DirektServer direkt, TunnelSitzung plugin, Object bindung) { }

    private Transport transport(String name) {
        var direktServer = direkt;
        Object bindung = direktServer == null ? null : direktServer.bindung(name);
        if (bindung != null) {
            return new Transport(direktServer, null, bindung);
        }
        var sitzung = pluginSitzungen.get(name);
        bindung = sitzung == null ? null : sitzung.bindung();
        return bindung == null ? null : new Transport(null, sitzung, bindung);
    }

    /** Lokale Sitzungsidentität als Bindung für einen mehrteiligen Versandauftrag. */
    public Object transportSitzung(RegisteredServer server) {
        var transport = transport(schluesselFuer(server));
        return transport == null ? null : transport.bindung();
    }

    /** Für mehrteilige Aufträge. Ein Sitzungswechsel beendet den Auftrag. */
    public void sendeAnInSitzung(RegisteredServer server, Object bindung, byte[] paket) {
        String name = schluesselFuer(server);
        var sperre = sendeSeq.computeIfAbsent(name, k -> new java.util.concurrent.atomic.AtomicLong());
        synchronized (sperre) {
            var transport = transport(name);
            var paar = signaturSchluessel(server);
            if (transport == null || transport.bindung() != bindung || paar == null) {
                throw new IllegalStateException("Transport-Sitzung der Bridge wurde gewechselt.");
            }
            sendeSigniert(server, paket, paar, transport);
        }
    }

    private void sendeSigniert(RegisteredServer server, byte[] paket, BrueckenSchluessel paar) {
        sendeSigniert(server, paket, paar, transport(schluesselFuer(server)));
    }

    private void sendeSigniert(RegisteredServer server, byte[] paket, BrueckenSchluessel paar, Transport transport) {
        String name = schluesselFuer(server);
        try {
            if (transport == null) {
                throw new java.io.IOException("Keine Verbindung zur Bridge verfügbar.");
            }
            if (transport.plugin() != null && paket.length > Protokoll.MAX_PLUGIN_NUTZPAKET) {
                throw new java.io.IOException("Tunnel-Paket übersteigt die Größe des Plugin-Kanals.");
            }
            byte[] versand = signiere(server, paket, paar);
            if (transport.direkt() != null) {
                if (!transport.direkt().sendeGebunden(name, transport.bindung(), versand)) {
                    throw new java.io.IOException("Direkttunnel nicht verfügbar.");
                }
            } else {
                if (transport.plugin() != pluginSitzungen.get(name)
                        || transport.plugin().bindung() != transport.bindung()
                        || !server.sendPluginMessage(kanalId, transport.plugin().senden(versand))) {
                    throw new java.io.IOException("Plugin-Kanal der Bridge nicht verfügbar.");
                }
            }
        } catch (java.io.IOException | RuntimeException e) {
            throw new IllegalStateException("Tunnel-Versand an " + name + " fehlgeschlagen.", e);
        }
    }

    private byte[] signiere(RegisteredServer server, byte[] paket, BrueckenSchluessel paar) throws java.io.IOException {
        return TunnelSignatur.signieren(rahmeFuerVersand(server, paket), paar.proxyZuBridge());
    }

    public void mitTunnelEmpfang(java.util.function.BiConsumer<RegisteredServer, byte[]> empfang) {
        tunnelEmpfang = Objects.requireNonNull(empfang);
    }

    public synchronized void konfiguriereDirekt(boolean aktiv, String host, int port) throws java.io.IOException {
        String adresse = aktiv ? host + ":" + port : "";
        if (adresse.equals(direktAdresse)) { return; }
        if (aktiv && (host == null || host.isBlank() || port < 1 || port > 65535)) {
            throw new IllegalArgumentException("Ungültiger Host/Port für netzwerk.direkt.");
        }
        schliesseDirekt();
        if (!aktiv) { return; }
        if (tunnelEmpfang == null) { throw new IllegalStateException("Tunnel-Empfang noch nicht registriert."); }
        direkt = new de.lightrixx.punish.net.DirektServer(host, port, Math.max(16, brueckenSchluessel.size() * 2), name -> {
            if (proxy.getServer(name).isEmpty()) { return null; }
            var paar = brueckenSchluessel.get(name);
            return paar == null ? null : new de.lightrixx.punish.net.TunnelSitzung(true, name,
                    paar.proxyZuBridge(), paar.bridgeZuProxy());
        }, (name, paket) -> proxy.getServer(name).ifPresent(server -> tunnelEmpfang.accept(server, paket)),
                name -> {
                    pluginSitzungen.remove(name);
                    neueTransportSitzung(name);
                });
        direktAdresse = adresse;
        logger.info("Direkttunnel lauscht auf {}:{} (ohne Spieler nutzbar).", host, port);
    }

    public synchronized void schliesseDirekt() {
        var server = direkt;
        direkt = null;
        direktAdresse = "";
        if (server != null) { server.close(); }
    }

    private void neueTransportSitzung(String name) {
        empfangsPruefer.remove(name);
        letzteHelloSequenzen.remove(name);
        letzterVollSync.remove(syncSchluessel(name));
        helloBekannt.remove(name);
        meldungen.trenne(name);
        protokollVersionen.remove(name);
        snapshotFaehig.remove(name);
        syncVersuche.remove(name);
    }

    public byte[] empfangePlugin(RegisteredServer server, byte[] roh) {
        var paar = signaturSchluessel(server);
        if (paar == null) { return null; }
        String name = schluesselFuer(server);
        var verbindung = direkt;
        if (verbindung != null && verbindung.istVerbunden(name)) { return null; }
        try {
            var sitzung = pluginSitzungen.computeIfAbsent(name, n ->
                    new de.lightrixx.punish.net.TunnelSitzung(true, "plugin", paar.proxyZuBridge(), paar.bridgeZuProxy()));
            var ergebnis = sitzung.empfangen(roh);
            if (ergebnis.antwort() != null && !server.sendPluginMessage(kanalId, ergebnis.antwort())) {
                return null;
            }
            if (ergebnis.verbunden()) { neueTransportSitzung(name); }
            return ergebnis.paket();
        } catch (java.io.IOException e) {
            logger.debug("Ungültiger oder veralteter Plugin-Tunnelrahmen von '{}' verworfen.", name, e);
            return null;
        }
    }

    private void versandOhneSecretBlockiert() {
        long jetzt = System.currentTimeMillis();
        Long letzte = letzteAuthWarnung.get("?");
        if (letzte == null || jetzt - letzte > AUTH_WARN_INTERVALL_MILLIS) {
            letzteAuthWarnung.put("?", jetzt);
            logger.warn("Tunnel-Versand blockiert (kein netzwerk.bridge-secrets-Eintrag): "
                    + "Für jede Bridge ein eigenes Secret setzen.");
        } else {
            logger.debug("Tunnel-Versand ohne Secret blockiert (Fail-closed).");
        }
    }

    public byte[] eingehendPruefen(RegisteredServer server, byte[] roh) {
        if (roh == null || roh.length == 0) {
            return null;
        }
        BrueckenSchluessel paar = signaturSchluessel(server);
        if (paar == null) {
            String name = schluesselFuer(server);
            long jetzt = System.currentTimeMillis();
            Long letzte = letzteAuthWarnung.get(name);
            if (letzte == null || jetzt - letzte > AUTH_WARN_INTERVALL_MILLIS) {
                letzteAuthWarnung.put(name, jetzt);
                logger.warn("Tunnel-Nachricht von '{}' abgewiesen (kein netzwerk.bridge-secrets-Eintrag): "
                        + "Für jede Bridge ein eigenes Secret setzen.", name);
            } else {
                logger.debug("Tunnel-Nachricht von '{}' ohne Secret abgewiesen (Fail-closed).", name);
            }
            return null;
        }
        try {
            return de.lightrixx.punish.net.TunnelSignatur.pruefenUndAbziehen(roh,
                    paar.bridgeZuProxy());
        } catch (Exception e) {
            String name = "?";
            try {
                name = server == null ? "?" : server.getServerInfo().getName();
            } catch (Exception ex) {
                logger.debug("Servername für Abweisungswarnung nicht lesbar.", ex);
            }
            long jetzt = System.currentTimeMillis();
            Long letzte = letzteAuthWarnung.get(name);
            if (letzte == null || jetzt - letzte > AUTH_WARN_INTERVALL_MILLIS) {
                letzteAuthWarnung.put(name, jetzt);
                logger.warn("Tunnel-Nachricht von '{}' abgewiesen (Signatur fehlt/ungültig): "
                        + "netzwerk.bridge-secrets-Eintrag und das Secret der Bridge prüfen, "
                        + "sonst bleibt die Bridge stumm.", name);
            } else {
                logger.debug("Tunnel-Nachricht von '{}' abgewiesen (Signatur fehlt/ungültig).", name);
            }
            return null;
        }
    }

    private byte[] rahmeFuerVersand(RegisteredServer server, byte[] paket) throws java.io.IOException {
        Integer version = protokollVersionen.get(schluesselFuer(server));
        if (version == null || version < Protokoll.MIN_VERSION) {
            return paket;
        }
        var zaehler = sendeSeq.computeIfAbsent(schluesselFuer(server),
                k -> new java.util.concurrent.atomic.AtomicLong());
        long seq = zaehler.incrementAndGet();
        if (seq <= 0) {
            zaehler.set(1L);
            seq = 1L;
        }
        return Protokoll.rahmeMitSequenz(paket, seq);
    }

    private String schluesselFuer(RegisteredServer server) {
        try {
            String name = de.lightrixx.punish.model.ServerScope.normalisiereServerName(
                    server == null ? null : server.getServerInfo().getName());
            if (name != null) {
                return name;
            }
        } catch (Exception e) {
            logger.debug("Servername nicht lesbar (Kanalschlüssel).", e);
        }
        return "?";
    }

    private BrueckenSchluessel signaturSchluessel(RegisteredServer server) {
        return brueckenSchluessel.get(schluesselFuer(server));
    }

    /**
     * B-003/B-012: Replay- und Hello-Gating nach der Signaturprüfung. Gibt das
     * entrahmente Paket oder {@code null} bei Drop zurück. HELLO setzt die
     * Empfangszähler zurück; Nicht-HELLO vor dem ersten HELLO wird
     * verworfen (Re-HELLO kommt via Join-/Refresh-Heilung der Bridge).
     */
    public byte[] sequenzPruefen(RegisteredServer server, byte[] klar) {
        if (klar == null || klar.length == 0) {
            return null;
        }
        String schluessel = schluesselFuer(server);
        Protokoll.SequenzRahmen rahmen;
        try {
            rahmen = Protokoll.entrahmeSequenz(klar);
        } catch (Exception e) {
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
                session = Protokoll.leseHello(Protokoll.paket(paket).nutzdaten()).sessionId();
            } catch (Exception e) {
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
                    letzterVollSync.remove(syncSchluessel(schluessel));
                }
            }
            if (neustart) {
                empfangsPruefer.computeIfAbsent(schluessel,
                        k -> new Protokoll.SequenzPruefer()).zuruecksetzen();
            }
            return paket;
        }
        if (!helloBekannt.contains(schluessel)) {
            logger.debug("Tunnel-Nachricht von '{}' vor HELLO verworfen (Hello-Gating).", schluessel);
            return null;
        }
        if (!rahmen.sequenziert()) {
            seqWarnung(schluessel);
            return null;
        }
        Integer version = protokollVersionen.get(schluessel);
        if (version == null || version < Protokoll.MIN_VERSION) {
            seqWarnung(schluessel);
            return null;
        }
        var pruefer = empfangsPruefer.computeIfAbsent(schluessel,
                k -> new Protokoll.SequenzPruefer());
        if (pruefer.akzeptiere(rahmen.sequenz())) {
            if (typ == StrafSyncProtokoll.QUITTUNG) {
                try {
                    quittiereStrafSync(server, paket);
                } catch (java.io.IOException e) {
                    logger.debug("Ungültige Strafsync-Quittung von '{}'.", schluessel, e);
                }
                return null;
            }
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
        java.util.ArrayDeque<String> liste = helloSessionen.computeIfAbsent(
                server, k -> new java.util.ArrayDeque<>());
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
        if (letzte == null || jetzt - letzte > AUTH_WARN_INTERVALL_MILLIS) {
            letzteSeqWarnung.put(schluessel, jetzt);
            logger.warn("Tunnel-Nachricht von '{}' ohne gültigen Sequenzrahmen/Protokoll verworfen "
                    + "(erwartet v{}).", schluessel, Protokoll.VERSION);
        } else {
            logger.debug("Tunnel-Nachricht von '{}' ohne gültigen Sequenzrahmen verworfen.", schluessel);
        }
    }

    Map<String, BridgeMeldungen.Ansicht> bridgeStaende() {
        var alle = new java.util.TreeMap<String, BridgeMeldungen.Ansicht>(String.CASE_INSENSITIVE_ORDER);
        for (var server : proxy.getAllServers()) {
            String name = schluesselFuer(server);
            alle.put(server.getServerInfo().getName(), meldungen.lies(name, transportSitzung(server), System.nanoTime()));
        }
        return alle;
    }

    public Map<String, String> bridgeVersionen() {
        Map<String, String> versionen = new java.util.LinkedHashMap<>();
        bridgeStaende().forEach((name, stand) -> versionen.put(name, stand.version()));
        return Map.copyOf(versionen);
    }

    void merkeStand(RegisteredServer server, Object bindung, Protokoll.UpdateStand stand) {
        if (bindung == null || transportSitzung(server) != bindung) return;
        meldungen.empfangen(schluesselFuer(server), bindung, stand, System.nanoTime());
        merkeBridgeVersion(server.getServerInfo().getName(), stand.version());
    }

    public void merkeUpdateVersion(String server, String version) {
        proxy.getServer(server).ifPresent(ziel -> merkeStand(ziel, transportSitzung(ziel),
                new Protokoll.UpdateStand(version, bridgeVarianten().get(server))));
    }

    public java.util.Set<String> gemeldeteBridges() {
        var gemeldet = new java.util.HashSet<String>();
        for (var server : proxy.getAllServers()) {
            String name = schluesselFuer(server);
            if (helloBekannt.contains(name) && meldungen.lies(name, transportSitzung(server),
                    System.nanoTime()).verbunden()) gemeldet.add(name);
        }
        return java.util.Set.copyOf(gemeldet);
    }
    private volatile UpdateVerteilung updateVerteilung;

    public void setUpdateVerteilung(UpdateVerteilung verteilung) {
        this.updateVerteilung = verteilung;
    }

    public Map<String, String> bridgeVarianten() {
        Map<String, String> varianten = new java.util.LinkedHashMap<>();
        bridgeStaende().forEach((name, stand) -> varianten.put(name, stand.variante()));
        return Map.copyOf(varianten);
    }

    public void merkeBridgeVariante(String server, String variante) {
        proxy.getServer(server).ifPresent(ziel -> merkeStand(ziel, transportSitzung(ziel),
                new Protokoll.UpdateStand(bridgeVersionen().get(server), variante)));
    }

    void ladeModellAenderung() {
        ModellVerteilung verteilung = modellVerteilung;
        if (verteilung != null && !verteilung.neuVerteilen(true)) {
            throw new IllegalStateException("Modellpaar unvollständig oder Versand nicht gestartet.");
        }
    }


    public boolean modellSyncAnAlle() {
        ModellVerteilung verteilung = modellVerteilung;
        if (verteilung == null) {
            logger.debug("Modell-Sync ohne Dienst verworfen.");
            return false;
        }
        try {
            return verteilung.neuVerteilen(false);
        } catch (Exception e) {
            logger.warn("Modell-Sync konnte nicht angestoßen werden.", e);
            return false;
        }
    }

    private static final int SYNC_VERSUCHE = 3;
    private static final long SYNC_QUITTUNG_SEKUNDEN = 20;
    private final java.util.concurrent.atomic.AtomicLong syncGenerationen = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.ConcurrentHashMap<String, Object> snapshotFaehig =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<String, SyncVersuch> syncVersuche =
            new java.util.concurrent.ConcurrentHashMap<>();

    private record SyncVersuch(long generation, Object bindung, int nummer) { }

    public void mutePushAnAlle() {
        for (RegisteredServer server : proxy.getAllServers()) {
            mutePushAn(server);
        }
    }

    public void reloadAnAlle() {
        byte[] paket;
        try {
            paket = Protokoll.configReload();
        } catch (Exception e) {
            throw new IllegalStateException("Reload-Paket konnte nicht kodiert werden.", e);
        }
        var fehlgeschlagen = new java.util.ArrayList<String>();
        for (RegisteredServer server : proxy.getAllServers()) {
            try {
                sendeAn(server, paket);
            } catch (Exception e) {
                String name = server.getServerInfo().getName();
                fehlgeschlagen.add(name);
                logger.warn("Reload-Push an {} fehlgeschlagen.", name, e);
            }
        }
        if (!fehlgeschlagen.isEmpty()) {
            throw new IllegalStateException("Reload-Versand fehlgeschlagen für " + String.join(", ", fehlgeschlagen));
        }
        logger.info("Reload bei den Bridges angefordert.");
    }

    public void chatfilterSteuerungAnAlle(Boolean filterAn, Boolean kiAn) {
        byte[] paket;
        try {
            paket = Protokoll.chatfilterSteuerung(filterAn, kiAn);
        } catch (Exception e) {
            logger.warn("Chatfilter-Steuerung konnte nicht kodiert werden.", e);
            return;
        }
        for (RegisteredServer server : proxy.getAllServers()) {
            try {
                sendeAn(server, paket);
            } catch (Exception e) {
                logger.debug("Chatfilter-Steuerung an {} fehlgeschlagen.",
                        server.getServerInfo().getName(), e);
            }
        }
        logger.info("Chatfilter-Steuerung gesendet (Filter={}, KI={}).", filterAn, kiAn);
    }

    public void chatfilterWortAn(RegisteredServer server, String wort) {
        if (server == null || wort == null || wort.isBlank()) {
            return;
        }
        try {
            sendeAn(server, Protokoll.chatfilterWort(wort.trim()));
            logger.info("Chatfilter-Wort an '{}' gesendet.", server.getServerInfo().getName());
        } catch (Exception e) {
            logger.warn("Chatfilter-Wort an '{}' fehlgeschlagen.",
                    server.getServerInfo().getName(), e);
        }
    }
    public boolean mutePushAn(RegisteredServer server) {
        return mutePushAn(server, 1, null);
    }

    private boolean mutePushAn(RegisteredServer server, int nummer, SyncVersuch wiederholung) {
        if (server == null) {
            return false;
        }
        String name = schluesselFuer(server);
        String syncName = syncSchluessel(name);
        var sperre = sendeSeq.computeIfAbsent(name, k -> new java.util.concurrent.atomic.AtomicLong());
        synchronized (sperre) {
            var transport = transport(name);
            if (transport == null || wiederholung != null
                    && (syncVersuche.get(name) != wiederholung || transport.bindung() != wiederholung.bindung())) {
                return false;
            }
            var paar = signaturSchluessel(server);
            if (paar == null) {
                return false;
            }
            boolean modern = snapshotFaehig.get(name) == transport.bindung();
            long generation = syncGenerationen.incrementAndGet();
            var versuch = new SyncVersuch(generation, transport.bindung(), nummer);
            letzterVollSync.remove(syncName);
            syncVersuche.put(name, versuch);
            try {
                var stand = strafBestand();
                List<byte[]> pakete = StrafSyncProtokoll.pakete(generation, stand, modern);
                if (transport.direkt() == null) {
                    for (byte[] paket : pakete) {
                        sendeSigniert(server, paket, paar, transport);
                    }
                } else {
                    List<byte[]> signiert = new java.util.ArrayList<>(pakete.size());
                    for (byte[] paket : pakete) {
                        signiert.add(signiere(server, paket, paar));
                    }
                    if (!transport.direkt().sendeSnapshot(name, transport.bindung(), signiert)) {
                        throw new java.io.IOException("Direkttunnel hat den Snapshot nicht angenommen.");
                    }
                }
                if (modern) {
                    planeSyncWiederholung(server, name, versuch, SYNC_QUITTUNG_SEKUNDEN);
                } else {
                    syncVersuche.remove(name, versuch);
                    merkeVollSync(syncName, System.currentTimeMillis());
                }
                return true;
            } catch (java.io.IOException | RuntimeException e) {
                logger.warn("Strafabgleich für '{}' abgebrochen (Versuch {}).", name, nummer, e);
                planeSyncWiederholung(server, name, versuch, 2L * nummer);
                return false;
            }
        }
    }

    private StrafSyncProtokoll.Bestaende strafBestand() {
        // Ein Commit kann mehrere Strafarten ändern. Die Sperre gilt nur für die Kopie.
        var leseSperre = de.lightrixx.punish.storage.StoreLock.LOCK.readLock();
        leseSperre.lock();
        try {
            long jetzt = System.currentTimeMillis();
            return new StrafSyncProtokoll.Bestaende(StrafSync.aktiveMutes(muteRepository, jetzt),
                    StrafSync.aktiveIpMutes(ipMuteRepository, jetzt), StrafSync.aktiveBanns(banRepository, jetzt),
                    StrafSync.aktiveTimeouts(timeoutRepository, jetzt), StrafSync.aktiveFreezes(freezeRepository, jetzt));
        } finally {
            leseSperre.unlock();
        }
    }

    private void planeSyncWiederholung(RegisteredServer server, String name, SyncVersuch versuch, long sekunden) {
        if (syncVersuche.get(name) != versuch) {
            return;
        }
        try {
            Runnable wiederholung = () -> {
                if (versuch.nummer() >= SYNC_VERSUCHE) {
                    if (syncVersuche.remove(name, versuch)) {
                        logger.warn("Strafabgleich für '{}' ohne Abschluss. Neuer Versuch beim nächsten HELLO.", name);
                    }
                } else if (transportSitzung(server) == versuch.bindung()) {
                    mutePushAn(server, versuch.nummer() + 1, versuch);
                } else {
                    syncVersuche.remove(name, versuch);
                }
            };
            if (planer != null) {
                planer.spaeterAsync(wiederholung, sekunden * 20L);
            } else {
                proxy.getScheduler().buildTask(plugin, wiederholung)
                        .delay(sekunden, java.util.concurrent.TimeUnit.SECONDS).schedule();
            }
        } catch (RuntimeException e) {
            if (syncVersuche.remove(name, versuch)) {
                logger.debug("Strafabgleich für '{}' wartet auf den nächsten HELLO.", name, e);
            }
        }
    }

    private void quittiereStrafSync(RegisteredServer server, byte[] paket) throws java.io.IOException {
        String name = schluesselFuer(server);
        var in = Protokoll.paket(paket).nutzdaten();
        long generation = StrafSyncProtokoll.leseMarkierung(in);
        var versuch = syncVersuche.get(name);
        if (in.available() == 0 && versuch != null && versuch.generation() == generation
                && versuch.bindung() == transportSitzung(server) && syncVersuche.remove(name, versuch)) {
            merkeVollSync(name, System.currentTimeMillis());
        }
    }

    public void sendeBanSetzen(Protokoll.BanEintrag eintrag) {
        if (eintrag == null) {
            return;
        }
        try {
            byte[] paket = Protokoll.nachricht(Protokoll.BAN_SETZEN, out -> Protokoll.schreibeBan(out, eintrag));
            for (RegisteredServer server : proxy.getAllServers()) {
                try {
                    sendeAn(server, paket);
                } catch (Exception e) {
                    logger.debug("Ban-Push an {} fehlgeschlagen.", server.getServerInfo().getName(), e);
                }
            }
        } catch (Exception e) {
            logger.warn("Ban-Push konnte nicht kodiert werden.", e);
        }
    }

    public void sendeBanEntfernen(java.util.UUID uuid) {
        if (uuid == null) {
            return;
        }
        try {
            byte[] paket = Protokoll.nachricht(Protokoll.BAN_ENTFERNEN, out -> {
                out.writeInt(1);
                Protokoll.schreibeUuid(out, uuid);
            });
            for (RegisteredServer server : proxy.getAllServers()) {
                try {
                    sendeAn(server, paket);
                } catch (Exception e) {
                    logger.debug("Ban-Remove an {} fehlgeschlagen.", server.getServerInfo().getName(), e);
                }
            }
        } catch (Exception e) {
            logger.warn("Ban-Remove konnte nicht kodiert werden.", e);
        }
    }

    public void sendeTimeoutSetzen(Protokoll.TimeoutEintrag eintrag) {
        if (eintrag == null) {
            return;
        }
        try {
            byte[] paket = Protokoll.nachricht(Protokoll.TIMEOUT_SETZEN, out -> Protokoll.schreibeTimeout(out, eintrag));
            for (RegisteredServer server : proxy.getAllServers()) {
                try {
                    sendeAn(server, paket);
                } catch (Exception e) {
                    logger.debug("Timeout-Push an {} fehlgeschlagen.", server.getServerInfo().getName(), e);
                }
            }
        } catch (Exception e) {
            logger.warn("Timeout-Push konnte nicht kodiert werden.", e);
        }
    }

    public void sendeTimeoutEntfernen(java.util.UUID uuid) {
        if (uuid == null) {
            return;
        }
        try {
            byte[] paket = Protokoll.nachricht(Protokoll.TIMEOUT_ENTFERNEN, out -> {
                out.writeInt(1);
                Protokoll.schreibeUuid(out, uuid);
            });
            for (RegisteredServer server : proxy.getAllServers()) {
                try {
                    sendeAn(server, paket);
                } catch (Exception e) {
                    logger.debug("Timeout-Remove an {} fehlgeschlagen.", server.getServerInfo().getName(), e);
                }
            }
        } catch (Exception e) {
            logger.warn("Timeout-Remove konnte nicht kodiert werden.", e);
        }
    }

    public void sendeFreezeSetzen(Protokoll.FreezeEintrag eintrag) {
        if (eintrag == null) {
            return;
        }
        try {
            byte[] paket = Protokoll.nachricht(Protokoll.FREEZE_SETZEN, out -> Protokoll.schreibeFreeze(out, eintrag));
            for (RegisteredServer server : proxy.getAllServers()) {
                try {
                    sendeAn(server, paket);
                } catch (Exception e) {
                    logger.debug("Freeze-Push an {} fehlgeschlagen.", server.getServerInfo().getName(), e);
                }
            }
        } catch (Exception e) {
            logger.warn("Freeze-Push konnte nicht kodiert werden.", e);
        }
    }

    public void sendeFreezeEntfernen(java.util.UUID uuid) {
        if (uuid == null) {
            return;
        }
        try {
            byte[] paket = Protokoll.nachricht(Protokoll.FREEZE_ENTFERNEN, out -> {
                out.writeInt(1);
                Protokoll.schreibeUuid(out, uuid);
            });
            for (RegisteredServer server : proxy.getAllServers()) {
                try {
                    sendeAn(server, paket);
                } catch (Exception e) {
                    logger.debug("Freeze-Remove an {} fehlgeschlagen.", server.getServerInfo().getName(), e);
                }
            }
        } catch (Exception e) {
            logger.warn("Freeze-Remove konnte nicht kodiert werden.", e);
        }
    }

    public void beantworteHello(RegisteredServer server, String serverName, int version,
                                String bridgePluginVersion) {
        beantworteHello(server, serverName, version, bridgePluginVersion, "");
    }

    public void beantworteHello(RegisteredServer server, String serverName, int version,
                                String bridgePluginVersion, String variante) {
        beantworteHello(server, serverName, version, bridgePluginVersion, variante, "");
    }

    public void beantworteHello(RegisteredServer server, String serverName, int version,
                                String bridgePluginVersion, String variante, String sessionId) {
        beantworteHello(server, serverName, version, bridgePluginVersion, variante, sessionId, false);
    }

    public void beantworteHello(RegisteredServer server, String serverName, int version,
                                String bridgePluginVersion, String variante, String sessionId,
                                boolean vollSyncAngefordert) {
        boolean inkompatibel = version < Protokoll.MIN_VERSION || version > Protokoll.VERSION;
        String sauber = serverName == null ? "unbekannt" : serverName.replace('\r', ' ').replace('\n', ' ').replace('\u001B', ' ').trim();
        if (sauber.isBlank()) {
            sauber = "unbekannt";
        }
        if (sauber.length() > 32) {
            sauber = sauber.substring(0, 32);
        }
        if (inkompatibel) {
            logger.error("Bridge auf '{}' meldet Protokoll v{} (unterstützt v{}-v{}). Update erforderlich, Sync ABGELEHNT.",
                    server == null ? "?" : server.getServerInfo().getName(),
                    version, Protokoll.MIN_VERSION, Protokoll.VERSION);
            return;
        }
        String kanonisch = "?";
        try {
            kanonisch = server == null ? sauber : server.getServerInfo().getName();
        } catch (Exception ignored) {
            kanonisch = sauber;
        }
        if (!"unbekannt".equalsIgnoreCase(sauber) && !sauber.equalsIgnoreCase(kanonisch)) {
            logger.error("Bridge-HELLO von '{}' nennt sich '{}' – Servername passt nicht zur "
                    + "Velocity-Verbindung. Sync ABGELEHNT (netzwerk.server-name prüfen).",
                    kanonisch, sauber);
            return;
        }
        String kanalName = schluesselFuer(server);
        protokollVersionen.put(kanalName, version);
        boolean ersteMeldung = helloBekannt.add(kanalName);
        if (ersteMeldung) {
            logger.info("Bridge '{}' verbunden (Protokoll v{}).", kanonisch, version);
        }
        Object bindung = server == null ? null : transportSitzung(server);
        merkeStand(server, bindung, new Protokoll.UpdateStand(bridgePluginVersion, variante));
        UpdateVerteilung updates = updateVerteilung;
        if (updates != null) {
            try {
                updates.standEmpfangen(server, kanonisch, variante, bridgePluginVersion, bindung);
            } catch (Exception e) {
                logger.debug("Update-Stand nach HELLO fehlgeschlagen.", e);
            }
        }
        if (server != null) {
            try {
                var transport = transport(kanalName);
                boolean modern = sessionId != null && sessionId.startsWith(StrafSyncProtokoll.HELLO_PRAEFIX);
                if (transport != null) {
                    if (modern) {
                        snapshotFaehig.put(kanalName, transport.bindung());
                    }
                    sendeAnInSitzung(server, transport.bindung(),
                            Protokoll.helloAck(Protokoll.VERSION, kanonisch, pluginVersion, sessionId, modern));
                }
            } catch (Exception e) {
                logger.debug("HELLO-ACK konnte nicht gesendet werden.", e);
            }
        }
        String syncName = syncSchluessel(kanonisch);
        if (!vollSyncAngefordert && !vollSyncFaellig(syncName, System.currentTimeMillis())) {
            logger.debug("Bridge-HELLO-Refresh von '{}' (Voll-Sync aktuell).", kanonisch);
            return;
        }
        if (!syncVersuche.containsKey(kanalName) && laufendeVollSyncs.add(syncName)) {
            logger.debug("Bridge-Abgleich für '{}' (Protokoll v{}).", kanonisch, version);
            planeVollSync(server, syncName);
        }
    }

    private void planeVollSync(RegisteredServer server, String syncName) {
        Runnable auftrag = () -> {
            try {
                mutePushAn(server);
            } finally {
                laufendeVollSyncs.remove(syncName);
            }
        };
        try {
            if (planer != null) { planer.aufgabeAsync(auftrag); }
            else { proxy.getScheduler().buildTask(plugin, auftrag).schedule(); }
        } catch (Exception e) {
            if (planer != null && planer.istGeschlossen()) {
                laufendeVollSyncs.remove(syncName);
                return;
            }
            logger.debug("Voll-Sync konnte nicht geplant werden, läuft synchron.", e);
            auftrag.run();
        }
    }

    boolean vollSyncFaellig(String kanonisch, long jetzt) {
        Long letzter = letzterVollSync.get(syncSchluessel(kanonisch));
        return letzter == null || jetzt - letzter > VOLL_SYNC_INTERVALL_MILLIS;
    }

    void merkeVollSync(String kanonisch, long jetzt) {
        letzterVollSync.put(syncSchluessel(kanonisch), jetzt);
    }

    private static String syncSchluessel(String kanonisch) {
        return kanonisch == null || kanonisch.isBlank()
                ? "unbekannt" : kanonisch.trim().toLowerCase(java.util.Locale.ROOT);
    }

    private void merkeBridgeVersion(String kanonisch, String bridgePluginVersion) {
        String bridge = bridgePluginVersion == null ? "" : bridgePluginVersion.trim();
        String server = kanonisch == null || kanonisch.isBlank() ? "unbekannt" : kanonisch.trim();
        String eigen = pluginVersion == null ? "" : pluginVersion.trim();
        if (eigen.isEmpty() || "unbekannt".equalsIgnoreCase(eigen)
                || bridge.isEmpty() || "unbekannt".equalsIgnoreCase(bridge)) {
            return;
        }
        String schluessel = server + "|" + bridge;
        if (eigen.equals(bridge)) {
            if (gemeldeteVersionen.remove(schluessel)) {
                logger.info("Plugin-Version auf '{}' wieder einheitlich ({}).", server, eigen);
            }
            return;
        }
        if (!gemeldeteVersionen.add(schluessel)) {
            return;
        }
        logger.warn("Plugin-Version weicht ab: Proxy={}, Bridge '{}'={} – bitte alle Module auf dieselbe Version bringen (Sync läuft weiter).",
                eigen, server, bridge);
        var broadcast = broadcastService;
        if (broadcast != null) {
            try {
                broadcast.senden(de.lightrixx.punish.core.MessageKeys.BROADCAST_VERSION_MISMATCH,
                        java.util.Map.of("proxy", eigen, "server", server, "bridge", bridge));
            } catch (Exception e) {
                logger.debug("Versions-Broadcast fehlgeschlagen.", e);
            }
        }
    }

    public void sendeGuiAntwort(RegisteredServer server, byte[] paket) {
        sendeAn(server, paket);
    }

    public void sendePlatzhalterAntwort(RegisteredServer server, byte[] paket) {
        sendeAn(server, paket);
    }

    private static final java.util.Map<String, String> ERLAUBTE_BRIDGE_BEFEHLE = java.util.Map.ofEntries(
            java.util.Map.entry("ban", "punish.ban"),
            java.util.Map.entry("permabann", "punish.permabann"),
            java.util.Map.entry("ban-ip", "punish.banip"),
            java.util.Map.entry("unban-ip", "punish.unbanip"),
            java.util.Map.entry("ban-all", "punish.banall"),
            java.util.Map.entry("mute", "punish.mute"),
            java.util.Map.entry("mute-all", "punish.muteall"),
            java.util.Map.entry("unmute", "punish.unmute"),
            java.util.Map.entry("unmute-all", "punish.unmuteall"),
            java.util.Map.entry("mute-ip", "punish.muteip"),
            java.util.Map.entry("unmute-ip", "punish.unmuteip"),
            java.util.Map.entry("timeout", "punish.timeout"),
            java.util.Map.entry("timeout-all", "punish.timeoutall"),
            java.util.Map.entry("untimeout", "punish.untimeout"),
            java.util.Map.entry("untimeout-all", "punish.untimeoutall"),
            java.util.Map.entry("freeze", "punish.freeze"),
            java.util.Map.entry("unfreeze", "punish.unfreeze"),
            java.util.Map.entry("timeout-ip", "punish.timeoutip"),
            java.util.Map.entry("untimeout-ip", "punish.untimeoutip"),
            java.util.Map.entry("kick", "punish.kick"),
            java.util.Map.entry("kick-ip", "punish.kickip"),
            java.util.Map.entry("kick-all", "punish.kickall"),
            java.util.Map.entry("pardon", "punish.pardon"),
            java.util.Map.entry("unban", "punish.pardon"),
            java.util.Map.entry("pardon-all", "punish.pardonall"),
            java.util.Map.entry("unban-all", "punish.pardonall"),
            java.util.Map.entry("warn", "punish.warn"),
            java.util.Map.entry("punish", "punish.templates"),
            java.util.Map.entry("punish-undo", "punish.undo"),
            java.util.Map.entry("punish-stats", "punish.stats"),
            java.util.Map.entry("punish-export", "punish.export"),
            java.util.Map.entry("punish-search", "punish.search"),
            java.util.Map.entry("verstoss", "punish.verstoss"),
            java.util.Map.entry("verstoß", "punish.verstoss"),
            java.util.Map.entry("punish-note", "punish.note"),
            java.util.Map.entry("report", "punish.report"),
            java.util.Map.entry("reports", "punish.reports"),
            java.util.Map.entry("punish-status", "punish.status"),
            java.util.Map.entry("pscheck", "punish.status"),
            java.util.Map.entry("punish-history", "punish.history"),
            java.util.Map.entry("punish-edit", "punish.edit"),
            java.util.Map.entry("alts", "punish.alts"),
            java.util.Map.entry("punish-delete-ip", "punish.deleteip"),
            java.util.Map.entry("punish-version", "punish.version"),
            java.util.Map.entry("psversion", "punish.version"),
            java.util.Map.entry("punish-help", "punish.help"),
            java.util.Map.entry("pshelp", "punish.help"),
            java.util.Map.entry("chatfilter", "punish.chatfilter"),
            java.util.Map.entry("punish-fall", "punish.fall"),
            java.util.Map.entry("punish-katalog", "punish.katalog"),
            java.util.Map.entry("chatfilter-pruefung", "punish.chatfilter.pruefung"));

    static String bridgeErlaubnisFuer(String befehlOhneSlash) {
        if (befehlOhneSlash == null || befehlOhneSlash.isBlank()) {
            return null;
        }
        String roh = befehlOhneSlash.trim();
        while (roh.startsWith("/")) {
            roh = roh.substring(1).trim();
        }
        if (roh.isEmpty()) {
            return null;
        }
        String basis = roh.split("\\s+")[0].toLowerCase(java.util.Locale.ROOT);
        int doppelpunkt = basis.lastIndexOf(':');
        if (doppelpunkt >= 0) {
            basis = basis.substring(doppelpunkt + 1);
        }
        if ("chatfilter".equals(basis)) {
            String[] teile = roh.split("\\s+");
            if (teile.length > 1 && "sync".equalsIgnoreCase(teile[1])) {
                return teile.length == 2 ? "punish.chatfilter.sync" : null;
            }
        }
        return ERLAUBTE_BRIDGE_BEFEHLE.get(basis);
    }

    static String tunnelBasisFuer(String befehlOhneSlash) {
        if (befehlOhneSlash == null || befehlOhneSlash.isBlank()) {
            return "";
        }
        String roh = befehlOhneSlash.trim();
        while (roh.startsWith("/")) {
            roh = roh.substring(1).trim();
        }
        if (roh.isEmpty()) {
            return "";
        }
        String basis = roh.split("\\s+")[0].toLowerCase(java.util.Locale.ROOT);
        int doppelpunkt = basis.lastIndexOf(':');
        if (doppelpunkt >= 0) {
            basis = basis.substring(doppelpunkt + 1);
        }
        return basis;
    }

    static java.util.List<String> tunnelAlternativRechte(String basis) {
        if (basis == null || basis.isBlank()) {
            return List.of();
        }
        return switch (basis.toLowerCase(java.util.Locale.ROOT)) {
            case "verstoss", "verstoß" -> List.of("punish.verstoss",
                    "punish.verstoss.add", "punish.verstoss.remove", "punish.verstoss.clear");
            case "punish-edit", "psedit" -> List.of("punish.edit",
                    "punish.verstoss", "punish.verstoss.edit", "punish.warn", "punish.note",
                    "punish.ban", "punish.mute", "punish.timeout",
                    "punish.banip", "punish.muteip", "punish.timeoutip");
            case "punish-status", "psstatus" -> List.of("punish.status",
                    "punish.own", "punish.status.server");
            case "pscheck" -> List.of("punish.status", "punish.own", "punish.status.server");
            case "punish-history", "pshistory" -> List.of("punish.history",
                    "punish.own", "punish.history.server");
            default -> List.of();
        };
    }

    static boolean tunnelErlaubt(Player ausfuehrer, String basis, String benoetigt) {
        if (ausfuehrer == null || benoetigt == null || benoetigt.isBlank()) {
            return false;
        }
        try {
            if (VelocitySender.hatRecht(ausfuehrer, benoetigt)) {
                return true;
            }
        } catch (Exception e) {
            return false;
        }
        for (String alternative : tunnelAlternativRechte(basis)) {
            try {
                if (VelocitySender.hatRecht(ausfuehrer, alternative)) {
                    return true;
                }
            } catch (Exception e) {
                return false;
            }
        }
        return false;
    }

    public void fuehreAus(UUID alsUuid, String zeile) {
        fuehreAus(alsUuid, zeile, null);
    }

    public void fuehreAus(UUID alsUuid, String zeile, RegisteredServer quelle) {
        String befehl = zeile == null ? "" : zeile.trim();
        while (befehl.startsWith("/")) {
            befehl = befehl.substring(1).trim();
        }
        if (befehl.isEmpty()) {
            logger.warn("Bridge-Aktion abgewiesen (leere Zeile).");
            benachrichtigeBeiAbweisung(alsUuid);
            return;
        }
        if (befehl.length() > 500) {
            logger.warn("Bridge-Aktion abgewiesen (zu lang, {} Zeichen).", befehl.length());
            benachrichtigeBeiAbweisung(alsUuid);
            return;
        }
        String benoetigt = bridgeErlaubnisFuer(befehl);
        if (benoetigt == null) {
            logger.warn("Bridge-Aktion abgewiesen (nicht auf Allowlist): /{}",
                    sanierenFuerLog(befehl.length() > 80 ? befehl.substring(0, 80) + "…" : befehl));
            benachrichtigeBeiAbweisung(alsUuid);
            return;
        }
        final String ausfuehren = befehl;
        try {
            Optional<Player> spieler = alsUuid == null ? Optional.empty() : proxy.getPlayer(alsUuid);
            if (spieler.isPresent()) {
                Player ausfuehrer = spieler.get();
                if (quelle != null) {
                    try {
                        var aktuelleVerbindung = ausfuehrer.getCurrentServer();
                        if (aktuelleVerbindung.isEmpty()) {
                            logger.warn("Bridge-Aktion abgewiesen (kein aktiver Server bekannt, Quelle {}).",
                                    sanierenFuerLog(quelle.getServerInfo().getName()));
                            benachrichtigeBeiAbweisung(alsUuid);
                            return;
                        }
                        RegisteredServer aktuellerServer = aktuelleVerbindung.get().getServer();
                        String erwartet = quelle.getServerInfo().getName();
                        String aktuell = aktuellerServer.getServerInfo().getName();
                        if (!erwartet.equalsIgnoreCase(aktuell)) {
                            logger.warn("Bridge-Aktion abgewiesen (Server-Bindung: {} ist auf {}, Quelle {}).",
                                    sanierenFuerLog(ausfuehrer.getUsername()), sanierenFuerLog(aktuell),
                                    sanierenFuerLog(erwartet));
                            benachrichtigeBeiAbweisung(alsUuid);
                            return;
                        }
                    } catch (Exception e) {
                        logger.warn("Bridge Server-Bindungscheck fehlgeschlagen, Aktion abgewiesen: /{}",
                                sanierenFuerLog(ausfuehren), e);
                        benachrichtigeBeiAbweisung(alsUuid);
                        return;
                    }
                }
                boolean erlaubt;
                try {
                    erlaubt = tunnelErlaubt(ausfuehrer, tunnelBasisFuer(befehl), benoetigt);
                } catch (Exception e) {
                    logger.warn("Bridge-Permission-Re-Check fehlgeschlagen, Aktion abgewiesen: /{}",
                            sanierenFuerLog(ausfuehren), e);
                    return;
                }
                if (!erlaubt) {
                    logger.warn("Bridge-Aktion abgewiesen ({} fehlt {} für /{}).",
                            sanierenFuerLog(ausfuehrer.getUsername()), benoetigt, sanierenFuerLog(ausfuehren));
                    sendeKeinRecht(ausfuehrer);
                    return;
                }
                try {
                    // Direkt auf dem Proxy ausfuehren. NIEMALS spoofChatInput():
                    // Spoofed Input durchlaeuft die Chat-Pipeline und wird - wenn der
                    // Proxy-Befehl z. B. wegen fehlender Rechte nicht greift - ans
                    // Backend zurueckgereicht. Das Backend leitet erneut an den Proxy
                    // weiter -> Endlosschleife bis disconnect.exceeded_packet_rate.
                    proxy.getCommandManager().executeAsync(ausfuehrer, ausfuehren)
                            .whenComplete((angenommen, fehler) -> {
                                if (fehler != null || !Boolean.TRUE.equals(angenommen)) {
                                    meldeBefehlsfehler(ausfuehrer, fehler);
                                } else {
                                    logger.debug("Proxy hat die Bridge-Anfrage von {} angenommen.",
                                            sanierenFuerLog(ausfuehrer.getUsername()));
                                }
                            });
                } catch (Exception e) {
                    meldeBefehlsfehler(ausfuehrer, e);
                }
                return;
            }
            logger.warn("Bridge-Aktion als Konsole abgewiesen (kein Konsolen-Fallback für Bridge): /{}",
                    sanierenFuerLog(ausfuehren));
        } catch (Exception e) {
            logger.warn("Bridge-Aktion fehlgeschlagen: /{}", sanierenFuerLog(ausfuehren), e);
        }
    }

    private void benachrichtigeBeiAbweisung(UUID alsUuid) {
        if (alsUuid == null) {
            return;
        }
        try {
            proxy.getPlayer(alsUuid).ifPresent(this::sendeKeinRecht);
        } catch (Exception e) {
            logger.debug("Abweisungs-Hinweis konnte nicht zugestellt werden.", e);
        }
    }

    private void meldeBefehlsfehler(Player spieler, Throwable fehler) {
        logger.warn("Proxy konnte die Bridge-Anfrage von {} nicht ausführen.",
                sanierenFuerLog(spieler.getUsername()), fehler);
        MessageService dienst = nachrichten;
        if (dienst != null) {
            try {
                dienst.senden(new VelocitySender(spieler), MessageKeys.AKTION_FEHLGESCHLAGEN);
            } catch (RuntimeException e) {
                logger.warn("Fehlermeldung zur Bridge-Anfrage konnte nicht zugestellt werden.", e);
            }
        }
    }

    private void sendeKeinRecht(Player ausfuehrer) {
        MessageService dienst = nachrichten;
        if (dienst == null || ausfuehrer == null) {
            return;
        }
        try {
            dienst.senden(new VelocitySender(ausfuehrer), MessageKeys.KEIN_RECHT);
        } catch (Exception e) {
            logger.debug("Kein-Recht-Hinweis konnte nicht gesendet werden.", e);
        }
    }

    private static String sanierenFuerLog(String wert) {
        if (wert == null) {
            return "";
        }
        StringBuilder bereinigt = new StringBuilder(Math.min(wert.length(), 128));
        for (int i = 0; i < wert.length() && bereinigt.length() < 80; i++) {
            char c = wert.charAt(i);
            if (c == '\r' || c == '\n' || c == 0x1B) {
                bereinigt.append(' ');
            } else if (c < 0x20 || c == 0x7F) {
                continue;
            } else {
                bereinigt.append(c);
            }
        }
        return bereinigt.toString();
    }
}
