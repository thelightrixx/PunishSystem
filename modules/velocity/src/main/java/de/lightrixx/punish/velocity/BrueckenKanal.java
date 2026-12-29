package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.messages.ChannelIdentifier;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.net.DirektServer;
import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.net.StrafSyncProtokoll;
import de.lightrixx.punish.net.TunnelSignatur;
import de.lightrixx.punish.net.TunnelSitzung;
import de.lightrixx.punish.service.BroadcastService;
import de.lightrixx.punish.service.MessageService;
import de.lightrixx.punish.storage.BanRepository;
import de.lightrixx.punish.storage.FreezeRepository;
import de.lightrixx.punish.storage.IpMuteRepository;
import de.lightrixx.punish.storage.MuteRepository;
import de.lightrixx.punish.storage.StoreLock;
import de.lightrixx.punish.storage.TimeoutRepository;
import org.slf4j.Logger;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;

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
    private volatile BanRepository banRepository;
    private volatile TimeoutRepository timeoutRepository;
    private volatile FreezeRepository freezeRepository;
    private final BrueckenBefehle befehle;
    private volatile ModellVerteilung modellVerteilung;
    private volatile TextVerteilung textVerteilung;
    private volatile BroadcastService broadcastService;
    private volatile String pluginVersion = "";
    private record BrueckenSchluessel(byte[] proxyZuBridge, byte[] bridgeZuProxy) {
    }
    private volatile Map<String, BrueckenSchluessel> brueckenSchluessel = Map.of();
    private final ConcurrentHashMap<String, Long> letzteAuthWarnung =
            new ConcurrentHashMap<>();
    private static final long AUTH_WARN_INTERVALL_MILLIS = 60L * 1000L;
    private final BridgeMeldungen meldungen = new BridgeMeldungen();
    private final Set<String> gemeldeteVersionen =
            ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, Long> letzterVollSync =
            new ConcurrentHashMap<>();
    private final Set<String> laufendeVollSyncs =
            ConcurrentHashMap.newKeySet();
    static final long VOLL_SYNC_INTERVALL_MILLIS = 30L * 60L * 1000L;
    private final ConcurrentHashMap<String, AtomicLong> sendeSeq =
            new ConcurrentHashMap<>();
    private final TunnelSequenzen sequenzen;
    private final ConcurrentHashMap<String, TunnelSitzung> pluginSitzungen =
            new ConcurrentHashMap<>();
    private volatile DirektServer direkt;
    private volatile BiConsumer<RegisteredServer, byte[]> tunnelEmpfang;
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
        this.befehle = new BrueckenBefehle(proxy, logger);
        this.sequenzen = new TunnelSequenzen(logger, letzterVollSync::remove);
    }

    public void registrieren() {
        try {
            proxy.getChannelRegistrar().register(kanalId);
            logger.info("Bridge-Kanal '{}' registriert.", Protokoll.KANAL);
        } catch (RuntimeException e) {
            logger.warn("Bridge-Kanal konnte nicht registriert werden.", e);
        }
    }

    public ChannelIdentifier kanalId() {
        return kanalId;
    }

    public void setBanRepository(BanRepository banRepository) {
        this.banRepository = banRepository;
    }

    public void setTimeoutRepository(TimeoutRepository timeoutRepository) {
        this.timeoutRepository = timeoutRepository;
    }

    public void setFreezeRepository(FreezeRepository freezeRepository) {
        this.freezeRepository = freezeRepository;
    }

    public void setMessageService(MessageService nachrichten) {
        befehle.setMessageService(nachrichten);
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
        } catch (RuntimeException e) {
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
        } catch (RuntimeException e) {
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
        } catch (RuntimeException e) {
            logger.warn("Wort konnte nicht entfernt werden.", e);
            return false;
        }
    }

    public boolean textNeuLadenAnAlle() {
        TextVerteilung verteilung = textVerteilung;
        return verteilung != null && verteilung.laden() && verteilung.syncAnAlle();
    }

    public void setBroadcastService(BroadcastService broadcastService) {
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
                String name = ServerScope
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
                if (TunnelSignatur.istSchwach(secret)) {
                    logger.warn("Tunnel-Secret für '{}' ist kürzer als {} Zeichen – "
                            + "Bridge wird fail-closed abgewiesen.",
                            name, TunnelSignatur.MINDESTLAENGE);
                    continue;
                }
                byte[] hin = TunnelSignatur.schluesselAus(secret,
                        TunnelSignatur.Richtung.PROXY_ZU_BRIDGE);
                byte[] zurueck = TunnelSignatur.schluesselAus(secret,
                        TunnelSignatur.Richtung.BRIDGE_ZU_PROXY);
                neu.put(name, new BrueckenSchluessel(hin, zurueck));
            }
        }
        var bisher = this.brueckenSchluessel;
        this.brueckenSchluessel = Map.copyOf(neu);
        for (var eintrag : bisher.entrySet()) {
            var aktuell = neu.get(eintrag.getKey());
            if (aktuell == null || !Arrays.equals(aktuell.proxyZuBridge(), eintrag.getValue().proxyZuBridge())
                    || !Arrays.equals(aktuell.bridgeZuProxy(), eintrag.getValue().bridgeZuProxy())) {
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
                k -> new AtomicLong());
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
        var sperre = sendeSeq.computeIfAbsent(name, k -> new AtomicLong());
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
                throw new IOException("Keine Verbindung zur Bridge verfügbar.");
            }
            var sitzung = transport.plugin();
            if (sitzung != null && paket.length > Protokoll.MAX_PLUGIN_NUTZPAKET) {
                throw new IOException("Tunnel-Paket übersteigt die Größe des Plugin-Kanals.");
            }
            byte[] versand = signiere(server, paket, paar);
            if (transport.direkt != null) {
                if (!transport.direkt.sendeGebunden(name, transport.bindung(), versand)) {
                    throw new IOException("Direkttunnel nicht verfügbar.");
                }
            } else {
                if (sitzung == null || sitzung != pluginSitzungen.get(name)
                        || sitzung.bindung() != transport.bindung()
                        || !server.sendPluginMessage(kanalId, sitzung.senden(versand))) {
                    throw new IOException("Plugin-Kanal der Bridge nicht verfügbar.");
                }
            }
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("Tunnel-Versand an " + name + " fehlgeschlagen.", e);
        }
    }

    private byte[] signiere(RegisteredServer server, byte[] paket, BrueckenSchluessel paar) throws IOException {
        return TunnelSignatur.signieren(rahmeFuerVersand(server, paket), paar.proxyZuBridge());
    }

    public void mitTunnelEmpfang(BiConsumer<RegisteredServer, byte[]> empfang) {
        tunnelEmpfang = Objects.requireNonNull(empfang);
    }

    public synchronized void konfiguriereDirekt(boolean aktiv, String host, int port) throws IOException {
        String adresse = aktiv ? host + ":" + port : "";
        if (adresse.equals(direktAdresse)) { return; }
        if (aktiv && (host == null || host.isBlank() || port < 1 || port > 65535)) {
            throw new IllegalArgumentException("Ungültiger Host/Port für netzwerk.direkt.");
        }
        schliesseDirekt();
        if (!aktiv) { return; }
        if (tunnelEmpfang == null) { throw new IllegalStateException("Tunnel-Empfang noch nicht registriert."); }
        direkt = new DirektServer(host, port, Math.max(16, brueckenSchluessel.size() * 2), name -> {
            if (proxy.getServer(name).isEmpty()) { return null; }
            var paar = brueckenSchluessel.get(name);
            return paar == null ? null : new TunnelSitzung(true, name,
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
        sequenzen.trenne(name);
        letzterVollSync.remove(syncSchluessel(name));
        meldungen.trenne(name);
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
                    new TunnelSitzung(true, "plugin", paar.proxyZuBridge(), paar.bridgeZuProxy()));
            var ergebnis = sitzung.empfangen(roh);
            if (ergebnis.antwort() != null && !server.sendPluginMessage(kanalId, ergebnis.antwort())) {
                return null;
            }
            if (ergebnis.verbunden()) { neueTransportSitzung(name); }
            return ergebnis.paket();
        } catch (IOException e) {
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
            return TunnelSignatur.pruefenUndAbziehen(roh,
                    paar.bridgeZuProxy());
        } catch (IOException | RuntimeException e) {
            String name = schluesselFuer(server);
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

    private byte[] rahmeFuerVersand(RegisteredServer server, byte[] paket) throws IOException {
        if (!sequenzen.angemeldet(schluesselFuer(server))) {
            return paket;
        }
        var zaehler = sendeSeq.computeIfAbsent(schluesselFuer(server),
                k -> new AtomicLong());
        long seq = zaehler.incrementAndGet();
        if (seq <= 0) {
            zaehler.set(1L);
            seq = 1L;
        }
        return Protokoll.rahmeMitSequenz(paket, seq);
    }

    private String schluesselFuer(RegisteredServer server) {
        try {
            String name = ServerScope.normalisiereServerName(
                    server == null ? null : server.getServerInfo().getName());
            if (name != null) {
                return name;
            }
        } catch (RuntimeException e) {
            logger.debug("Servername nicht lesbar (Kanalschlüssel).", e);
        }
        return "?";
    }

    private BrueckenSchluessel signaturSchluessel(RegisteredServer server) {
        return brueckenSchluessel.get(schluesselFuer(server));
    }

    public byte[] sequenzPruefen(RegisteredServer server, byte[] klar) {
        byte[] paket = sequenzen.pruefen(schluesselFuer(server), klar);
        if (paket != null && (paket[0] & 0xFF) == StrafSyncProtokoll.QUITTUNG) {
            try {
                quittiereStrafSync(server, paket);
            } catch (IOException e) {
                logger.debug("Ungültige Strafsync-Quittung von '{}'.", schluesselFuer(server), e);
            }
            return null;
        }
        return paket;
    }

    Map<String, BridgeMeldungen.Ansicht> bridgeStaende() {
        var alle = new TreeMap<String, BridgeMeldungen.Ansicht>(String.CASE_INSENSITIVE_ORDER);
        for (var server : proxy.getAllServers()) {
            String name = schluesselFuer(server);
            alle.put(server.getServerInfo().getName(), meldungen.lies(name, transportSitzung(server), System.nanoTime()));
        }
        return alle;
    }

    public Map<String, String> bridgeVersionen() {
        Map<String, String> versionen = new LinkedHashMap<>();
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

    public Set<String> gemeldeteBridges() {
        var gemeldet = new HashSet<String>();
        for (var server : proxy.getAllServers()) {
            String name = schluesselFuer(server);
            if (sequenzen.angemeldet(name) && meldungen.lies(name, transportSitzung(server),
                    System.nanoTime()).verbunden()) gemeldet.add(name);
        }
        return Set.copyOf(gemeldet);
    }
    private volatile UpdateVerteilung updateVerteilung;

    public void setUpdateVerteilung(UpdateVerteilung verteilung) {
        this.updateVerteilung = verteilung;
    }

    public Map<String, String> bridgeVarianten() {
        Map<String, String> varianten = new LinkedHashMap<>();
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
        } catch (RuntimeException e) {
            logger.warn("Modell-Sync konnte nicht angestoßen werden.", e);
            return false;
        }
    }

    private static final int SYNC_VERSUCHE = 3;
    private static final long SYNC_QUITTUNG_SEKUNDEN = 20;
    private final AtomicLong syncGenerationen = new AtomicLong();
    private final ConcurrentHashMap<String, Object> snapshotFaehig =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, SyncVersuch> syncVersuche =
            new ConcurrentHashMap<>();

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
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("Reload-Paket konnte nicht kodiert werden.", e);
        }
        var fehlgeschlagen = new ArrayList<String>();
        for (RegisteredServer server : proxy.getAllServers()) {
            try {
                sendeAn(server, paket);
            } catch (RuntimeException e) {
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
        } catch (IOException | RuntimeException e) {
            logger.warn("Chatfilter-Steuerung konnte nicht kodiert werden.", e);
            return;
        }
        for (RegisteredServer server : proxy.getAllServers()) {
            try {
                sendeAn(server, paket);
            } catch (RuntimeException e) {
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
        } catch (IOException | RuntimeException e) {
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
        var sperre = sendeSeq.computeIfAbsent(name, k -> new AtomicLong());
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
                if (transport.direkt == null) {
                    for (byte[] paket : pakete) {
                        sendeSigniert(server, paket, paar, transport);
                    }
                } else {
                    List<byte[]> signiert = new ArrayList<>(pakete.size());
                    for (byte[] paket : pakete) {
                        signiert.add(signiere(server, paket, paar));
                    }
                    if (!transport.direkt.sendeSnapshot(name, transport.bindung(), signiert)) {
                        throw new IOException("Direkttunnel hat den Snapshot nicht angenommen.");
                    }
                }
                if (modern) {
                    planeSyncWiederholung(server, name, versuch, SYNC_QUITTUNG_SEKUNDEN);
                } else {
                    syncVersuche.remove(name, versuch);
                    merkeVollSync(syncName, System.currentTimeMillis());
                }
                return true;
            } catch (IOException | RuntimeException e) {
                logger.warn("Strafabgleich für '{}' abgebrochen (Versuch {}).", name, nummer, e);
                planeSyncWiederholung(server, name, versuch, 2L * nummer);
                return false;
            }
        }
    }

    private StrafSyncProtokoll.Bestaende strafBestand() {
        // Ein Commit kann mehrere Strafarten ändern. Die Sperre gilt nur für die Kopie.
        var leseSperre = StoreLock.LOCK.readLock();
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
                        .delay(sekunden, TimeUnit.SECONDS).schedule();
            }
        } catch (RuntimeException e) {
            if (syncVersuche.remove(name, versuch)) {
                logger.debug("Strafabgleich für '{}' wartet auf den nächsten HELLO.", name, e);
            }
        }
    }

    private void quittiereStrafSync(RegisteredServer server, byte[] paket) throws IOException {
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
        if (eintrag != null) {
            sendeAenderung(Protokoll.BAN_SETZEN, out -> Protokoll.schreibeBan(out, eintrag));
        }
    }

    public void sendeBanEntfernen(UUID uuid) {
        sendeEntfernung(Protokoll.BAN_ENTFERNEN, uuid);
    }

    public void sendeTimeoutSetzen(Protokoll.TimeoutEintrag eintrag) {
        if (eintrag != null) {
            sendeAenderung(Protokoll.TIMEOUT_SETZEN, out -> Protokoll.schreibeTimeout(out, eintrag));
        }
    }

    public void sendeTimeoutEntfernen(UUID uuid) {
        sendeEntfernung(Protokoll.TIMEOUT_ENTFERNEN, uuid);
    }

    public void sendeFreezeSetzen(Protokoll.FreezeEintrag eintrag) {
        if (eintrag != null) {
            sendeAenderung(Protokoll.FREEZE_SETZEN, out -> Protokoll.schreibeFreeze(out, eintrag));
        }
    }

    public void sendeFreezeEntfernen(UUID uuid) {
        sendeEntfernung(Protokoll.FREEZE_ENTFERNEN, uuid);
    }

    private void sendeEntfernung(int typ, UUID uuid) {
        if (uuid != null) {
            sendeAenderung(typ, out -> {
                out.writeInt(1);
                Protokoll.schreibeUuid(out, uuid);
            });
        }
    }

    private void sendeAenderung(int typ, Protokoll.IoAktion schreiben) {
        try {
            byte[] paket = Protokoll.nachricht(typ, schreiben);
            for (RegisteredServer server : proxy.getAllServers()) {
                try {
                    sendeAn(server, paket);
                } catch (RuntimeException e) {
                    logger.debug("Strafänderung (Typ {}) an {} fehlgeschlagen.", typ, schluesselFuer(server), e);
                }
            }
        } catch (IOException | RuntimeException e) {
            logger.warn("Strafänderung (Typ {}) konnte nicht verteilt werden.", typ, e);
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
        String kanonisch;
        try {
            kanonisch = server == null ? null : server.getServerInfo().getName();
        } catch (RuntimeException e) {
            logger.warn("Bridge-HELLO abgewiesen. Velocity-Servername konnte nicht ermittelt werden.", e);
            return;
        }
        String kanalName = ServerScope.normalisiereServerName(kanonisch);
        if (kanalName == null) {
            logger.warn("Bridge-HELLO ohne gültigen Velocity-Servernamen abgewiesen.");
            return;
        }
        if (!sequenzen.helloGueltig(kanalName, serverName, version)) {
            return;
        }
        boolean ersteMeldung = sequenzen.anmelden(kanalName);
        if (ersteMeldung) {
            logger.info("Bridge '{}' verbunden (Protokoll v{}).", kanonisch, version);
        }
        Object bindung = transportSitzung(server);
        merkeStand(server, bindung, new Protokoll.UpdateStand(bridgePluginVersion, variante));
        UpdateVerteilung updates = updateVerteilung;
        if (updates != null) {
            try {
                updates.standEmpfangen(server, kanonisch, variante, bridgePluginVersion, bindung);
            } catch (RuntimeException e) {
                logger.debug("Update-Stand nach HELLO fehlgeschlagen.", e);
            }
        }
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
        } catch (IOException | RuntimeException e) {
            logger.debug("HELLO-ACK konnte nicht gesendet werden.", e);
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
        } catch (RuntimeException e) {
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
                ? "unbekannt" : kanonisch.trim().toLowerCase(Locale.ROOT);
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
                broadcast.senden(MessageKeys.BROADCAST_VERSION_MISMATCH,
                        Map.of("proxy", eigen, "server", server, "bridge", bridge));
            } catch (RuntimeException e) {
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

    public void fuehreAus(UUID alsUuid, String zeile) {
        fuehreAus(alsUuid, zeile, null);
    }

    public void fuehreAus(UUID alsUuid, String zeile, RegisteredServer quelle) {
        befehle.fuehreAus(alsUuid, zeile, quelle);
    }
}
