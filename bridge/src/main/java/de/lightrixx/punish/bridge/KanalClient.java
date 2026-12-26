package de.lightrixx.punish.bridge;

import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.net.StrafSyncProtokoll;
import de.lightrixx.punish.net.UpdateTransfer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.UUID;

public final class KanalClient implements PluginMessageListener {

    private static final Logger LOG = LoggerFactory.getLogger(KanalClient.class);

    private final Plugin plugin;
    private final StrafAbgleich strafAbgleich;
    private volatile String akzeptierterTextStand = "";
    private long anmeldungBis;
    private long helloFrist;
    private static final long ANMELDEZEIT = java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
    private final java.util.concurrent.ConcurrentHashMap<Long,
            java.util.concurrent.CompletableFuture<Protokoll.GuiAntwort>> guiWarter =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<Long,
            java.util.concurrent.CompletableFuture<Protokoll.PlatzhalterAntwort>> platzhalterWarter =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.security.SecureRandom zufall = new java.security.SecureRandom();
    private volatile int proxyVersion = -1;
    private volatile long letzteProxyBestaetigungMillis;
    private volatile String offeneHelloSession = "";
    private volatile String proxyPluginVersion = "";
    private volatile String pluginVersion = "";
    private volatile String gemeldeteProxyPluginVersion;
    private volatile java.util.function.Consumer<String> helloAckHandler;
    private volatile Runnable reloadHandler;
    private volatile java.util.function.Consumer<de.lightrixx.punish.net.Protokoll.ChatfilterSteuerung> steuerungsHandler;
    private volatile java.util.function.Consumer<String> wortHandler;
    private volatile de.lightrixx.punish.bridge.chatfilter.ModellEmpfaenger modellEmpfaenger;
    private volatile String modellStandModell = "";
    private volatile String modellStandVocab = "";
    private final Object dateiEmpfang = new Object();
    private Object dateiSitzung;
    private volatile de.lightrixx.punish.bridge.TextEmpfaenger textEmpfaenger;
    private volatile String textStand = "";
    private volatile String variante = BridgePlattform.VARIANTE;
    private volatile de.lightrixx.punish.bridge.JarEmpfaenger updateEmpfaenger;
    private volatile String updateStandVersion = "";
    private volatile byte[] proxyZuBridgeSchluessel;
    private volatile byte[] bridgeZuProxySchluessel;
    private volatile long letzteAuthWarnung = 0L;
    private static final long AUTH_WARN_INTERVALL_MILLIS = 60L * 1000L;
    private final java.util.concurrent.atomic.AtomicLong letzteHelloWarnung =
            new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong sendeSeq =
            new java.util.concurrent.atomic.AtomicLong();
    private final Protokoll.SequenzPruefer empfangsPruefer = new Protokoll.SequenzPruefer();
    private final TunnelAuthBremse authBremse = new TunnelAuthBremse();
    private volatile de.lightrixx.punish.net.TunnelSitzung pluginSitzung;
    private volatile de.lightrixx.punish.net.DirektClient direkt;
    private String direktAdresse = "";
    private volatile String letzterServerName = "unbekannt";
    private final Object versandSperre = new Object();

    public KanalClient(Plugin plugin, MuteCache muteCache) {
        this(plugin, muteCache, null, null, null);
    }

    public KanalClient(Plugin plugin, MuteCache muteCache, IpMuteCache ipMuteCache) {
        this(plugin, muteCache, ipMuteCache, null, null);
    }

    public KanalClient(Plugin plugin, MuteCache muteCache, IpMuteCache ipMuteCache,
                       BanCache banCache, TimeoutCache timeoutCache) {
        this(plugin, muteCache, ipMuteCache, banCache, timeoutCache, null);
    }

    public KanalClient(Plugin plugin, MuteCache muteCache, IpMuteCache ipMuteCache,
                       BanCache banCache, TimeoutCache timeoutCache, FreezeCache freezeCache) {
        this.plugin = Objects.requireNonNull(plugin, "Das Plugin darf nicht null sein.");
        strafAbgleich = new StrafAbgleich(Objects.requireNonNull(muteCache, "Der Mute-Cache darf nicht null sein."),
                ipMuteCache, banCache, timeoutCache, freezeCache);
    }

    public void registrieren() {
        try {
            plugin.getServer().getMessenger().registerOutgoingPluginChannel(plugin, Protokoll.KANAL);
            plugin.getServer().getMessenger().registerIncomingPluginChannel(plugin, Protokoll.KANAL, this);
            LOG.info("Bridge-Kanal '{}' registriert.", Protokoll.KANAL);
        } catch (Exception e) {
            LOG.warn("Bridge-Kanal konnte nicht registriert werden.", e);
        }
    }

    public void abmelden() {
        schliesseDirekt();
        synchronized (versandSperre) {
            pluginSitzung = null;
            neueSitzung();
        }
        try {
            alleWarterAbbrechen();
        } catch (Exception e) {
            LOG.debug("Warter konnten beim Abmelden nicht abgebrochen werden.", e);
        }
        try {
            plugin.getServer().getMessenger().unregisterIncomingPluginChannel(plugin, Protokoll.KANAL, this);
            plugin.getServer().getMessenger().unregisterOutgoingPluginChannel(plugin, Protokoll.KANAL);
        } catch (Exception e) {
            LOG.debug("Bridge-Kanal konnte beim Abmelden nicht entladen werden.", e);
        }
    }

    public void alleWarterAbbrechen() {
        for (java.util.Map.Entry<Long, java.util.concurrent.CompletableFuture<Protokoll.GuiAntwort>> eintrag : guiWarter.entrySet()) {
            try {
                eintrag.getValue().complete(null);
            } catch (Exception e) {
                LOG.trace("GUI-Warter konnte nicht abgebrochen werden.", e);
            }
        }
        guiWarter.clear();
        for (java.util.Map.Entry<Long, java.util.concurrent.CompletableFuture<Protokoll.PlatzhalterAntwort>> eintrag : platzhalterWarter.entrySet()) {
            try {
                eintrag.getValue().complete(null);
            } catch (Exception e) {
                LOG.trace("Platzhalter-Warter konnte nicht abgebrochen werden.", e);
            }
        }
        platzhalterWarter.clear();
    }

    public int proxyVersion() {
        return proxyVersion;
    }

    public long letzteProxyBestaetigungMillis() {
        return letzteProxyBestaetigungMillis;
    }

    public String proxyPluginVersion() {
        return proxyPluginVersion;
    }

    public String pluginVersion() {
        return pluginVersion;
    }

    public void mitPluginVersion(String pluginVersion) {
        this.pluginVersion = pluginVersion == null ? "" : pluginVersion.trim();
    }

    public void setTunnelSecret(String geheimnis) {
        byte[] vorher = bridgeZuProxySchluessel;
        if (de.lightrixx.punish.net.TunnelSignatur.istKonfiguriert(geheimnis)
                && !de.lightrixx.punish.net.TunnelSignatur.istSchwach(geheimnis)) {
            this.proxyZuBridgeSchluessel = de.lightrixx.punish.net.TunnelSignatur.schluesselAus(
                    geheimnis.trim(),
                    de.lightrixx.punish.net.TunnelSignatur.Richtung.PROXY_ZU_BRIDGE);
            this.bridgeZuProxySchluessel = de.lightrixx.punish.net.TunnelSignatur.schluesselAus(
                    geheimnis.trim(),
                    de.lightrixx.punish.net.TunnelSignatur.Richtung.BRIDGE_ZU_PROXY);
            LOG.info("Tunnel-Signatur aktiv (eigenes Bridge-Secret, richtungsgebunden).");
        } else {
            this.proxyZuBridgeSchluessel = null;
            this.bridgeZuProxySchluessel = null;
            LOG.warn("Tunnel-Signatur inaktiv (netzwerk.tunnel-secret leer oder kürzer als {} Zeichen): "
                    + "Fail-closed – Tunnel-Nachrichten werden abgewiesen, bis ein eigenes "
                    + "ausreichend langes Secret für diese Bridge gesetzt ist.",
                    de.lightrixx.punish.net.TunnelSignatur.MINDESTLAENGE);
        }
        if (!java.util.Arrays.equals(vorher, bridgeZuProxySchluessel)) {
            schliesseDirekt();
            synchronized (versandSperre) {
                pluginSitzung = tunnelSigniert() ? new de.lightrixx.punish.net.TunnelSitzung(false, "plugin",
                        proxyZuBridgeSchluessel, bridgeZuProxySchluessel) : null;
                neueSitzung();
            }
        }
    }

    public synchronized void konfiguriereDirekt(boolean aktiv, String host, int port, String serverName) {
        String adresse = aktiv ? host + ":" + port + ":" + serverName : "";
        if (adresse.equals(direktAdresse)) { return; }
        schliesseDirekt();
        if (!aktiv) { return; }
        if (!tunnelSigniert() || host == null || host.isBlank() || port < 1 || port > 65535
                || !de.lightrixx.punish.model.ServerScope.istGueltigerServerName(serverName)
                || "unbekannt".equalsIgnoreCase(serverName)) {
            throw new IllegalArgumentException("Direkttunnel braucht Host, Port, eigenes Secret und netzwerk.server-name.");
        }
        letzterServerName = serverName;
        byte[] hin = proxyZuBridgeSchluessel.clone(), zurueck = bridgeZuProxySchluessel.clone();
        var gestartet = new java.util.concurrent.CountDownLatch(1);
        var quelle = new java.util.concurrent.atomic.AtomicReference<de.lightrixx.punish.net.DirektClient>();
        direkt = new de.lightrixx.punish.net.DirektClient(host, port,
                () -> new de.lightrixx.punish.net.TunnelSitzung(false, serverName, hin, zurueck),
                innen -> {
                    var client = quelle.get();
                    if (client != null && client == direkt) {
                        verarbeiteSignierteNachricht(null, innen, client.bindung());
                    }
                }, () -> {
                    try {
                        gestartet.await();
                        synchronized (versandSperre) {
                            if (direkt != quelle.get() || !quelle.get().istVerbunden()) { return; }
                            pluginSitzung = new de.lightrixx.punish.net.TunnelSitzung(false, "plugin", hin, zurueck);
                            neueSitzung();
                        }
                        sendeHello(serverName);
                    } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                });
        quelle.set(direkt);
        direktAdresse = adresse;
        gestartet.countDown();
    }

    private synchronized void schliesseDirekt() {
        var client = direkt;
        direkt = null;
        direktAdresse = "";
        if (client != null) { client.close(); }
    }

    public boolean tunnelSigniert() {
        return proxyZuBridgeSchluessel != null && bridgeZuProxySchluessel != null;
    }

    boolean vollSyncNoetig() {
        return strafAbgleich.noetig();
    }

    boolean textStandAkzeptiert() {
        return !akzeptierterTextStand.isBlank() && akzeptierterTextStand.equalsIgnoreCase(textStand);
    }

    private void neueSitzung() {
        proxyVersion = -1;
        proxyPluginVersion = "";
        letzteProxyBestaetigungMillis = 0;
        offeneHelloSession = "";
        anmeldungBis = 0;
        helloFrist = 0;
        empfangsPruefer.zuruecksetzen();
        strafAbgleich.neueSitzung();
        var empfaenger = updateEmpfaenger;
        if (empfaenger != null) {
            empfaenger.pruefeFrist(System.nanoTime());
        }
    }

    /** Lokale Bindung für die gesamte Laufzeit eines Transfers, auch bei erneutem HELLO stabil. */
    public Object transportSitzung() {
        var client = direkt;
        Object bindung = client == null ? null : client.bindung();
        var sitzung = pluginSitzung;
        return bindung != null || sitzung == null ? bindung : sitzung.bindung();
    }

    public boolean sendeAnProxyInSitzung(Object bindung, byte[] paket) {
        return sendeAnProxy(paket, Objects.requireNonNull(bindung), 5000L);
    }

    public void sendeHello(String serverName) {
        letzterServerName = serverName;
        // Der innere Sendezähler läuft weiter. Der äußere Sitzungszähler wird
        // ausschließlich nach beidseitiger Challenge-Bestätigung neu begonnen.
        try {
            if (!sendeAnProxy(Protokoll.hello(serverName, pluginVersion, variante, vollSyncNoetig(), true))) {
                return;
            }
            LOG.debug("Bridge-HELLO als '{}' gesendet.", serverName);
        } catch (Exception e) {
            meldeHelloFehler(e);
            return;
        }
        try {
            sendeAnProxy(Protokoll.modellStand(modellStandModell, modellStandVocab));
            LOG.debug("Modell-Stand gesendet.");
        } catch (Exception e) {
            LOG.debug("Modell-Stand konnte nicht gesendet werden.", e);
        }
        try {
            sendeAnProxy(Protokoll.textStand(textStand));
            LOG.debug("Text-Stand gesendet.");
        } catch (Exception e) {
            LOG.debug("Text-Stand konnte nicht gesendet werden.", e);
        }
        try {
            sendeAnProxy(Protokoll.updateStand(
                    aktuellerUpdateStand()));
            LOG.debug("Update-Stand gesendet.");
        } catch (Exception e) {
            LOG.debug("Update-Stand konnte nicht gesendet werden.", e);
        }
    }

    public void mitVariante(String neueVariante) {
        this.variante = neueVariante == null ? "" : neueVariante.trim().toLowerCase(java.util.Locale.ROOT);
    }

    public String variante() {
        return variante;
    }

    private void meldeHelloFehler(Exception fehler) {
        long jetzt = System.currentTimeMillis();
        long letzte = letzteHelloWarnung.get();
        if (jetzt - letzte >= AUTH_WARN_INTERVALL_MILLIS && letzteHelloWarnung.compareAndSet(letzte, jetzt)) {
            LOG.warn("HELLO konnte nicht gesendet werden: {}", fehler.getMessage());
            LOG.debug("HELLO-Details.", fehler);
        }
    }

    public void mitUpdateHandler(de.lightrixx.punish.bridge.JarEmpfaenger empfaenger) {
        var bisher = updateEmpfaenger;
        if (empfaenger != null) {
            empfaenger.geladen(updateStandVersion);
            empfaenger.mitSitzung(this::transportSitzung);
        }
        this.updateEmpfaenger = empfaenger;
        if (bisher != null && bisher != empfaenger) {
            bisher.abbrechen();
        }
    }

    public void setUpdateStand(String version) {
        this.updateStandVersion = version == null ? "" : version.trim();
        var empfaenger = updateEmpfaenger;
        if (empfaenger != null) {
            empfaenger.geladen(updateStandVersion);
        }
    }

    private Protokoll.UpdateStand aktuellerUpdateStand() {
        var empfaenger = updateEmpfaenger;
        return empfaenger == null ? new Protokoll.UpdateStand(updateStandVersion, variante)
                : empfaenger.stand(updateStandVersion, variante);
    }

    public void sendeUpdateStand() {
        try {
            sendeAnProxy(Protokoll.updateStand(
                    aktuellerUpdateStand()));
        } catch (Exception e) {
            LOG.debug("Update-Stand konnte nicht gesendet werden.", e);
        }
    }

    public void sendeUpdateQuittung(String updateVariante, String version, boolean erfolg) {
        try {
            sendeAnProxy(Protokoll.updateQuittung(
                    new Protokoll.UpdateQuittung(updateVariante == null ? "" : updateVariante,
                            version == null ? "" : version, erfolg)));
        } catch (Exception e) {
            LOG.debug("Update-Quittung konnte nicht gesendet werden.", e);
        }
    }

    public void setTextStand(String paketHash) {
        this.textStand = paketHash == null ? "" : paketHash;
    }

    public void mitTextHandler(
            de.lightrixx.punish.bridge.TextEmpfaenger empfaenger) {
        this.textEmpfaenger = empfaenger;
    }

    public void sendeTextQuittung(String paketHash, boolean erfolg) {
        akzeptierterTextStand = erfolg && paketHash != null ? paketHash : "";
        try {
            sendeAnProxy(Protokoll.textQuittung(
                    new Protokoll.TextQuittung(paketHash == null ? "" : paketHash, erfolg)));
        } catch (Exception e) {
            LOG.debug("Text-Quittung konnte nicht gesendet werden.", e);
        }
    }

    public void setModellStand(String modellHash, String vocabHash) {
        this.modellStandModell = modellHash == null ? "" : modellHash;
        this.modellStandVocab = vocabHash == null ? "" : vocabHash;
    }

    public void mitModellHandler(
            de.lightrixx.punish.bridge.chatfilter.ModellEmpfaenger empfaenger) {
        this.modellEmpfaenger = empfaenger;
    }

    public void sendeModellQuittung(String dateiname, boolean erfolg) {
        if (dateiname == null || dateiname.isBlank()) {
            return;
        }
        try {
            sendeAnProxy(Protokoll.modellQuittung(
                    new Protokoll.ModellQuittung(dateiname.trim(), erfolg)));
        } catch (Exception e) {
            LOG.debug("Modell-Quittung konnte nicht gesendet werden.", e);
        }
    }

    public void sendeBefehl(UUID alsUuid, String zeile) {
        if (zeile == null || zeile.isBlank()) {
            return;
        }
        String sauber = zeile.trim();
        if (sauber.length() > 500) {
            LOG.warn("Befehl abgewiesen (zu lang, {} Zeichen).", sauber.length());
            return;
        }
        try {
            if (!sendeAnProxy(Protokoll.befehlAusfuehren(alsUuid, sauber))) {
                throw new IllegalStateException("Tunnel-Verbindung wird aufgebaut; Befehl erneut ausführen.");
            }
        } catch (Exception e) {
            LOG.warn("Befehl konnte nicht an den Proxy gesendet werden: /{}",
                    sanierenFuerLog(sauber), e);
            throw new IllegalStateException("Keine bestätigte Verbindung zum Proxy.", e);
        }
    }

    public void mitReloadHandler(Runnable handler) {
        this.reloadHandler = handler;
    }

    public void mitHelloAckHandler(java.util.function.Consumer<String> handler) {
        this.helloAckHandler = handler;
    }

    public void mitSteuerungsHandler(
            java.util.function.Consumer<de.lightrixx.punish.net.Protokoll.ChatfilterSteuerung> handler) {
        this.steuerungsHandler = handler;
    }

    public void mitWortHandler(java.util.function.Consumer<String> handler) {
        this.wortHandler = handler;
    }

    public void sendeChatfilterTreffer(Protokoll.ChatfilterTreffer treffer) {
        if (treffer == null) {
            return;
        }
        try {
            sendeAnProxy(Protokoll.chatfilterTreffer(treffer));
        } catch (Exception e) {
            LOG.debug("Chatfilter-Treffer konnte nicht an den Proxy gesendet werden.", e);
        }
    }

    public long naechsteGuiId() {
        for (int versuch = 0; versuch < 8; versuch++) {
            long id = zufall.nextLong() & Long.MAX_VALUE;
            if (id <= 0) {
                continue;
            }
            if (!guiWarter.containsKey(id) && !platzhalterWarter.containsKey(id)) {
                return id;
            }
        }
        long fallback = (System.nanoTime() ^ System.currentTimeMillis()) & Long.MAX_VALUE;
        return fallback <= 0 ? 1L : fallback;
    }

    public Protokoll.GuiAntwort frageGuiAn(Protokoll.GuiAnfrage anfrage, long timeoutMillis) {
        Objects.requireNonNull(anfrage, "Die Anfrage darf nicht null sein.");
        java.util.concurrent.CompletableFuture<Protokoll.GuiAntwort> zukunft =
                new java.util.concurrent.CompletableFuture<>();
        guiWarter.put(anfrage.requestId(), zukunft);
        try {
            if (!sendeAnProxy(Protokoll.guiAnfrage(anfrage), null, Math.clamp(timeoutMillis, 500L, 5000L))) {
                guiWarter.remove(anfrage.requestId());
                return null;
            }
        } catch (Exception e) {
            guiWarter.remove(anfrage.requestId());
            LOG.debug("GUI-Anfrage konnte nicht gesendet werden.", e);
            return null;
        }
        try {
            return zukunft.get(Math.max(500L, timeoutMillis),
                    java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            LOG.debug("GUI-Anfrage {} timed out.", anfrage.requestId());
            return null;
        } catch (Exception e) {
            LOG.debug("GUI-Anfrage {} fehlgeschlagen.", anfrage.requestId(), e);
            return null;
        } finally {
            guiWarter.remove(anfrage.requestId());
        }
    }

    public Protokoll.PlatzhalterAntwort fragePlatzhalterAn(Protokoll.PlatzhalterAnfrage anfrage,
                                                           long timeoutMillis) {
        Objects.requireNonNull(anfrage, "Die Anfrage darf nicht null sein.");
        java.util.concurrent.CompletableFuture<Protokoll.PlatzhalterAntwort> zukunft =
                new java.util.concurrent.CompletableFuture<>();
        platzhalterWarter.put(anfrage.requestId(), zukunft);
        try {
            if (!sendeAnProxy(Protokoll.platzhalterAnfrage(anfrage), null, Math.clamp(timeoutMillis, 500L, 5000L))) {
                platzhalterWarter.remove(anfrage.requestId());
                return null;
            }
        } catch (Exception e) {
            platzhalterWarter.remove(anfrage.requestId());
            LOG.debug("Platzhalter-Anfrage konnte nicht gesendet werden.", e);
            return null;
        }
        try {
            return zukunft.get(Math.max(500L, timeoutMillis),
                    java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            LOG.debug("Platzhalter-Anfrage {} timed out.", anfrage.requestId());
            return null;
        } catch (Exception e) {
            LOG.debug("Platzhalter-Anfrage {} fehlgeschlagen.", anfrage.requestId(), e);
            return null;
        } finally {
            platzhalterWarter.remove(anfrage.requestId());
        }
    }

    private void vergleichePluginVersion() {
        String eigen = pluginVersion == null ? "" : pluginVersion.trim();
        String proxy = proxyPluginVersion == null ? "" : proxyPluginVersion.trim();
        if (eigen.isEmpty() || "unbekannt".equalsIgnoreCase(eigen)
                || proxy.isEmpty() || "unbekannt".equalsIgnoreCase(proxy)) {
            return;
        }
        if (eigen.equals(proxy)) {
            if (gemeldeteProxyPluginVersion != null) {
                gemeldeteProxyPluginVersion = null;
                LOG.info("Plugin-Version wieder einheitlich ({}).", eigen);
            }
            return;
        }
        if (proxy.equals(gemeldeteProxyPluginVersion)) {
            return;
        }
        gemeldeteProxyPluginVersion = proxy;
        LOG.warn("Plugin-Version weicht ab: Bridge={}, Proxy={} – bitte alle Module auf dieselbe Version bringen (Sync läuft weiter).",
                eigen, proxy);
    }

    private boolean sendeAnProxy(byte[] paket) {
        return sendeAnProxy(paket, null, 5000L);
    }

    private boolean sendeAnProxy(byte[] paket, Object bindung, long fristMillis) {
        if (bridgeZuProxySchluessel == null && (paket[0] & 0xFF) != Protokoll.HELLO) {
            throw new IllegalStateException("Tunnel-Versand ohne Secret blockiert "
                    + "(netzwerk.tunnel-secret fehlt).");
        }
        synchronized (versandSperre) {
            var verbindung = direkt;
            Object aktiv = verbindung == null ? null : verbindung.bindung();
            if (aktiv != null) {
                if (bindung != null && aktiv != bindung) { return false; }
                return verbindung.sendeGebunden(aktiv, signierePaket(paket));
            }
        }
        if (!plugin.getServer().isPrimaryThread()) {
            Object erwartet = bindung != null ? bindung : transportSitzung();
            return KanalVersand.aufServerthread(plugin, fristMillis, () -> sendeAnProxySync(paket, erwartet));
        }
        return sendeAnProxySync(paket, bindung);
    }

    private boolean sendeAnProxySync(byte[] paket, Object bindung) {
        Player traeger = null;
        try {
            for (Player online : plugin.getServer().getOnlinePlayers()) {
                if (online != null) {
                    traeger = online;
                    break;
                }
            }
        } catch (Exception e) {
            LOG.debug("Kein Nachrichten-Träger verfügbar.", e);
        }
        if (traeger == null) {
            if ((paket[0] & 0xFF) == Protokoll.HELLO) {
                return false;
            }
            throw new IllegalStateException("Kein Online-Spieler als Nachrichten-Träger.");
        }
        byte[] schluessel = bridgeZuProxySchluessel;
        if (schluessel == null) {
            throw new IllegalStateException("Tunnel-Versand ohne Secret blockiert "
                    + "(netzwerk.tunnel-secret fehlt).");
        }
        synchronized (versandSperre) {
            var sitzung = pluginSitzung;
            if (sitzung == null || direkt != null && direkt.istVerbunden()
                    || bindung != null && sitzung.bindung() != bindung) {
                return false;
            }
            boolean hello = (paket[0] & 0xFF) == Protokoll.HELLO;
            long jetzt = System.nanoTime();
            try {
                if (hello && helloFrist != 0 && jetzt - helloFrist >= 0) {
                    sitzung = ersetzePluginSitzung();
                }
                if (!sitzung.istBereit()) {
                    if (anmeldungBis == 0 || jetzt - anmeldungBis >= 0) {
                        anmeldungBis = jetzt + ANMELDEZEIT;
                        traeger.sendPluginMessage(plugin, Protokoll.KANAL, sitzung.beginnen());
                    }
                    return false;
                }
                if (paket.length > Protokoll.MAX_PLUGIN_NUTZPAKET) {
                    throw new java.io.IOException("Paket zu groß für den Plugin-Kanal.");
                }
                byte[] versand = sitzung.senden(signierePaket(paket));
                if (hello && helloFrist == 0) {
                    helloFrist = jetzt + ANMELDEZEIT;
                    planeNeuanmeldung(sitzung, helloFrist);
                }
                traeger.sendPluginMessage(plugin, Protokoll.KANAL, versand);
                return true;
            } catch (java.io.IOException e) {
                throw new IllegalStateException("Tunnel-Versand fehlgeschlagen.", e);
            }
        }
    }

    private de.lightrixx.punish.net.TunnelSitzung ersetzePluginSitzung() {
        pluginSitzung = new de.lightrixx.punish.net.TunnelSitzung(false, "plugin",
                proxyZuBridgeSchluessel, bridgeZuProxySchluessel);
        neueSitzung();
        return pluginSitzung;
    }

    private void planeNeuanmeldung(de.lightrixx.punish.net.TunnelSitzung sitzung, long frist) {
        try {
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                synchronized (versandSperre) {
                    if (sitzung != pluginSitzung || helloFrist != frist || offeneHelloSession.isEmpty()
                            || direkt != null && direkt.istVerbunden()
                            || plugin.getServer().getOnlinePlayers().isEmpty()) {
                        return;
                    }
                    ersetzePluginSitzung();
                }
                sendeHello(letzterServerName);
            }, 200L);
        } catch (RuntimeException e) {
            LOG.debug("Neuanmeldung wird beim nächsten HELLO geprüft.", e);
        }
    }

    private byte[] signierePaket(byte[] paket) {
        try {
            if ((paket[0] & 0xFF) == Protokoll.HELLO) {
                offeneHelloSession = Protokoll.leseHello(Protokoll.paket(paket).nutzdaten()).sessionId();
            }
            long seq = sendeSeq.incrementAndGet();
            if (seq <= 0) { throw new IllegalStateException("Tunnel-Sequenz erschöpft; Bridge neu starten."); }
            return de.lightrixx.punish.net.TunnelSignatur.signieren(Protokoll.rahmeMitSequenz(paket, seq), bridgeZuProxySchluessel);
        } catch (java.io.IOException e) { throw new IllegalStateException("Tunnel-Paket konnte nicht signiert werden.", e); }
    }

    @Override
    public void onPluginMessageReceived(String kanal, Player spieler, byte[] nachricht) {
        if (!Protokoll.KANAL.equals(kanal) || nachricht == null || nachricht.length == 0) {
            return;
        }
        var sitzung = pluginSitzung;
        if (sitzung == null) { return; }
        var verbindung = direkt;
        if (verbindung != null && verbindung.istVerbunden()) { return; }
        long jetzt = System.currentTimeMillis();
        if (spieler != null && (authBremse.gesperrt(spieler.getUniqueId(), jetzt) || authBremse.globalGesperrt(jetzt))) {
            return;
        }
        try {
            var ergebnis = sitzung.empfangen(nachricht);
            if (spieler != null) { authBremse.erfolg(spieler.getUniqueId()); }
            if (ergebnis.antwort() != null) {
                if (spieler == null) { return; }
                spieler.sendPluginMessage(plugin, Protokoll.KANAL, ergebnis.antwort());
            }
            if (ergebnis.verbunden()) {
                synchronized (versandSperre) {
                    if (sitzung != pluginSitzung) { return; }
                    neueSitzung();
                }
                sendeHello(letzterServerName);
            }
            if (ergebnis.paket() != null) { verarbeiteSignierteNachricht(spieler, ergebnis.paket(), sitzung.bindung()); }
        } catch (java.io.IOException e) {
            if (spieler != null) { authBremse.fehlschlag(spieler.getUniqueId(), jetzt); }
            LOG.debug("Ungültiger oder veralteter Proxy-Sitzungsrahmen verworfen.", e);
        }
    }

    private void verarbeiteSignierteNachricht(Player spieler, byte[] nachricht, Object eingang) {
        if (eingang == null || eingang != transportSitzung()) {
            return;
        }
        long jetztMillis = System.currentTimeMillis();
        if (spieler != null && (authBremse.gesperrt(spieler.getUniqueId(), jetztMillis)
                || authBremse.globalGesperrt(jetztMillis))) {
            return;
        }
        byte[] klar = nachricht;
        byte[] schluessel = proxyZuBridgeSchluessel;
        if (schluessel == null) {
            long jetzt = System.currentTimeMillis();
            long letzte = letzteAuthWarnung;
            if (jetzt - letzte > AUTH_WARN_INTERVALL_MILLIS) {
                letzteAuthWarnung = jetzt;
                LOG.warn("Tunnel-Nachricht vom Proxy abgewiesen (netzwerk.tunnel-secret nicht gesetzt): "
                        + "Fail-closed – eigenes Secret für diese Bridge setzen.");
            } else {
                LOG.debug("Tunnel-Nachricht ohne Secret abgewiesen (Fail-closed).");
            }
            return;
        }
        try {
            klar = de.lightrixx.punish.net.TunnelSignatur.pruefenUndAbziehen(nachricht, schluessel);
            if (spieler != null) {
                authBremse.erfolg(spieler.getUniqueId());
            }
        } catch (Exception e) {
            if (spieler != null) {
                authBremse.fehlschlag(spieler.getUniqueId(), System.currentTimeMillis());
            }
            long jetzt = System.currentTimeMillis();
            long letzte = letzteAuthWarnung;
            if (jetzt - letzte > AUTH_WARN_INTERVALL_MILLIS) {
                letzteAuthWarnung = jetzt;
                LOG.warn("Tunnel-Nachricht vom Proxy abgewiesen (Signatur fehlt/ungültig): "
                        + "netzwerk.tunnel-secret auf das Secret dieser Bridge setzen.");
            } else {
                LOG.debug("Tunnel-Nachricht vom Proxy abgewiesen (Signatur fehlt/ungültig).", e);
            }
            return;
        }
        try {
            synchronized (versandSperre) {
                if (eingang != transportSitzung()) { return; }
                klar = sequenzGeprueft(klar);
            }
        } catch (Exception e) {
            LOG.debug("Tunnel-Sequenz verworfen.", e);
            return;
        }
        if (klar == null) {
            return;
        }
        Protokoll.Paket paket;
        try {
            paket = Protokoll.paket(klar);
        } catch (Exception e) {
            LOG.debug("Ungültiges Proxy-Paket verworfen.", e);
            return;
        }
        try {
            switch (paket.typ()) {
                case Protokoll.HELLO_ACK -> {
                    Protokoll.HelloAck ack = Protokoll.leseHelloAckMitName(paket.nutzdaten());
                    int version = ack.proxyVersion();
                    if (version < Protokoll.MIN_VERSION || version > Protokoll.VERSION) {
                        LOG.error("Proxy meldet Protokoll v{} (unterstützt v{}-v{}). Proxy-Update "
                                + "erforderlich, HELLO_ACK verworfen.",
                                version, Protokoll.MIN_VERSION, Protokoll.VERSION);
                        return;
                    }
                    synchronized (versandSperre) {
                        if (eingang != transportSitzung()) { return; }
                        strafAbgleich.bestaetige(ack.strafSnapshot());
                        proxyVersion = version;
                        letzteProxyBestaetigungMillis = System.currentTimeMillis();
                        proxyPluginVersion = ack.proxyPluginVersion() == null ? "" : ack.proxyPluginVersion().trim();
                    }
                    vergleichePluginVersion();
                    LOG.debug("Proxy-Protokoll v{} bestätigt.", version);
                    String kanonisch = ack.kanonischerServerName();
                    if (kanonisch != null && !kanonisch.isBlank()) {
                        try {
                            var handler = helloAckHandler;
                            if (handler != null) {
                                handler.accept(kanonisch.trim());
                            }
                        } catch (Exception e) {
                            LOG.debug("HELLO_ACK-Name konnte nicht übernommen werden.", e);
                        }
                    }
                }
                case StrafSyncProtokoll.BEGINN, StrafSyncProtokoll.TEIL, StrafSyncProtokoll.ENDE,
                        Protokoll.SYNC_BEGIN, Protokoll.SYNC_END,
                        Protokoll.MUTE_SYNC, Protokoll.MUTE_SETZEN, Protokoll.MUTE_ENTFERNEN,
                        Protokoll.IP_MUTE_SYNC, Protokoll.IP_MUTE_SETZEN, Protokoll.IP_MUTE_ENTFERNEN,
                        Protokoll.BAN_SYNC, Protokoll.BAN_SETZEN, Protokoll.BAN_ENTFERNEN,
                        Protokoll.TIMEOUT_SYNC, Protokoll.TIMEOUT_SETZEN, Protokoll.TIMEOUT_ENTFERNEN,
                        Protokoll.FREEZE_SYNC, Protokoll.FREEZE_SETZEN, Protokoll.FREEZE_ENTFERNEN -> {
                    long generation;
                    synchronized (versandSperre) {
                        if (eingang != transportSitzung()) { return; }
                        generation = strafAbgleich.empfange(paket, empfangsPruefer.letzte());
                    }
                    if (generation > 0) {
                        sendeAnProxyInSitzung(eingang,
                                StrafSyncProtokoll.markierung(StrafSyncProtokoll.QUITTUNG, generation));
                    }
                }
                case Protokoll.GUI_ANTWORT -> {
                    Protokoll.GuiAntwort antwort = Protokoll.leseGuiAntwort(paket.nutzdaten());
                    var zukunft = guiWarter.remove(antwort.requestId());
                    if (zukunft != null) {
                        zukunft.complete(antwort);
                    } else {
                        LOG.debug("GUI-Antwort ohne Warter verworfen (id={}).", antwort.requestId());
                    }
                }
                case Protokoll.PLATZHALTER_ANTWORT -> {
                    Protokoll.PlatzhalterAntwort antwort =
                            Protokoll.lesePlatzhalterAntwort(paket.nutzdaten());
                    var zukunft = platzhalterWarter.remove(antwort.requestId());
                    if (zukunft != null) {
                        zukunft.complete(antwort);
                    } else {
                        LOG.debug("Platzhalter-Antwort ohne Warter verworfen (id={}).", antwort.requestId());
                    }
                }
                case Protokoll.CONFIG_RELOAD -> {
                    Runnable handler = reloadHandler;
                    if (handler == null) {
                        LOG.debug("Reload-Push ohne Handler verworfen.");
                    } else {
                        try {
                            handler.run();
                        } catch (Exception e) {
                            LOG.debug("Reload-Handler fehlgeschlagen.", e);
                        }
                    }
                }
                case Protokoll.CHATFILTER_STEUERUNG -> {
                    var handler = steuerungsHandler;
                    if (handler == null) {
                        LOG.debug("Chatfilter-Steuerung ohne Handler verworfen.");
                    } else {
                        try {
                            handler.accept(Protokoll.leseChatfilterSteuerung(paket.nutzdaten()));
                        } catch (Exception e) {
                            LOG.debug("Chatfilter-Steuerung fehlgeschlagen.", e);
                        }
                    }
                }
                case Protokoll.CHATFILTER_WORT -> {
                    var handler = wortHandler;
                    if (handler == null) {
                        LOG.debug("Chatfilter-Wort ohne Handler verworfen.");
                    } else {
                        try {
                            handler.accept(Protokoll.leseChatfilterWort(paket.nutzdaten()));
                        } catch (Exception e) {
                            LOG.debug("Chatfilter-Wort fehlgeschlagen.", e);
                        }
                    }
                }
                case Protokoll.MODELL_META, Protokoll.MODELL_BLOCK, Protokoll.MODELL_FERTIG,
                        Protokoll.TEXT_META, Protokoll.TEXT_BLOCK, Protokoll.TEXT_FERTIG ->
                        empfangeDatei(paket, eingang);
                case Protokoll.UPDATE_META, Protokoll.UPDATE_BLOCK, Protokoll.UPDATE_FERTIG ->
                        empfangeUpdate(paket, eingang);
                default -> LOG.debug("Unbekannter Proxy-Typ {} ignoriert.", paket.typ());
            }
        } catch (Exception e) {
            LOG.debug("Proxy-Nachricht konnte nicht verarbeitet werden.", e);
        }
    }

    private void empfangeDatei(Protokoll.Paket paket, Object bindung) throws java.io.IOException {
        synchronized (dateiEmpfang) {
            if (bindung == null || bindung != transportSitzung()) { return; }
            var modell = modellEmpfaenger;
            var text = textEmpfaenger;
            if (dateiSitzung != bindung) {
                if (modell != null) { modell.abbrechen(); }
                if (text != null) { text.abbrechen(); }
                dateiSitzung = bindung;
            }
            var in = paket.nutzdaten();
            switch (paket.typ()) {
                case Protokoll.MODELL_META -> {
                    if (modell != null) { modell.empfangeMeta(Protokoll.leseModellMeta(in)); }
                }
                case Protokoll.MODELL_BLOCK -> {
                    if (modell != null) { modell.empfangeBlock(Protokoll.leseModellBlock(in)); }
                }
                case Protokoll.MODELL_FERTIG -> {
                    if (modell != null) { modell.empfangeFertig(Protokoll.leseModellFertig(in)); }
                }
                case Protokoll.TEXT_META -> {
                    if (text != null) { text.empfangeMeta(Protokoll.leseTextMeta(in)); }
                }
                case Protokoll.TEXT_BLOCK -> {
                    if (text != null) { text.empfangeBlock(Protokoll.leseTextBlock(in)); }
                }
                case Protokoll.TEXT_FERTIG -> {
                    if (text != null) { text.empfangeFertig(Protokoll.leseTextFertig(in)); }
                }
                default -> throw new java.io.IOException("Unbekannter Dateityp.");
            }
        }
    }
    private void empfangeUpdate(Protokoll.Paket paket, Object bindung) throws java.io.IOException {
        if (bindung != transportSitzung()) {
            return;
        }
        var empfaenger = updateEmpfaenger;
        var in = paket.nutzdaten();
        if (paket.typ() == Protokoll.UPDATE_META) {
            var meta = Protokoll.leseUpdateMeta(in);
            var id = UpdateTransfer.liesAnhang(in);
            var antwort = updateAntwort(bindung, id);
            if (empfaenger == null) {
                antwort.quittung(meta.variante(), meta.version(), false);
            } else {
                empfaenger.empfangeMeta(meta, id, bindung, antwort);
            }
        } else if (empfaenger != null) {
            if (paket.typ() == Protokoll.UPDATE_BLOCK) {
                var block = Protokoll.leseUpdateBlock(in);
                empfaenger.empfangeBlock(block, UpdateTransfer.liesAnhang(in), bindung);
            } else {
                var fertig = Protokoll.leseUpdateFertig(in);
                empfaenger.empfangeFertig(fertig, UpdateTransfer.liesAnhang(in), bindung);
            }
        }
    }

    private JarEmpfaenger.Rueckmeldung updateAntwort(Object bindung, UpdateTransfer id) {
        return new JarEmpfaenger.Rueckmeldung() {
            @Override
            public void quittung(String v, String version, boolean erfolg) {
                if (bindung != transportSitzung()) {
                    return;
                }
                try {
                    byte[] paket = Protokoll.updateQuittung(new Protokoll.UpdateQuittung(v, version, erfolg));
                    if (!sendeAnProxyInSitzung(bindung, id == null ? paket : id.ergaenze(paket))) {
                        LOG.warn("Update-Quittung für {} konnte nicht gesendet werden.", version);
                    }
                } catch (java.io.IOException | RuntimeException e) {
                    LOG.warn("Update-Quittung für {} fehlgeschlagen.", version, e);
                }
            }

            @Override
            public void standMelden() {
                try {
                    sendeAnProxyInSitzung(bindung, Protokoll.updateStand(
                            aktuellerUpdateStand()));
                } catch (java.io.IOException | RuntimeException e) {
                    LOG.debug("Update-Stand konnte nicht gesendet werden.", e);
                }
            }
        };
    }

    byte[] sequenzGeprueft(byte[] klar) throws java.io.IOException {
        Protokoll.SequenzRahmen rahmen = Protokoll.entrahmeSequenz(klar);
        if (!rahmen.sequenziert()) {
            LOG.warn("Tunnel-Nachricht ohne Sequenzrahmen verworfen (Protokoll v{} verlangt Sequenz).",
                    Protokoll.VERSION);
            return null;
        }
        if (rahmen.sequenz() > 0 && rahmen.paket().length > 0
                && (rahmen.paket()[0] & 0xFF) == Protokoll.HELLO_ACK) {
            var ack = Protokoll.leseHelloAckMitName(Protokoll.paket(rahmen.paket()).nutzdaten());
            if (!offeneHelloSession.equals(ack.sessionId())) {
                return null;
            }
            if (!offeneHelloSession.isEmpty() && ack.proxyVersion() >= Protokoll.MIN_VERSION
                    && ack.proxyVersion() <= Protokoll.VERSION) {
                offeneHelloSession = "";
                helloFrist = 0;
                empfangsPruefer.zuruecksetzen();
            }
        }
        if (empfangsPruefer.akzeptiere(rahmen.sequenz())) {
            return rahmen.paket();
        }
        if (empfangsPruefer.brauchtResync(rahmen.sequenz())) {
            LOG.warn("Tunnel-Replay-Fenster verlassen (seq {}), warte auf Re-HELLO.", rahmen.sequenz());
        } else {
            LOG.debug("Tunnel-Replay verworfen (seq {}).", rahmen.sequenz());
        }
        return null;
    }

    static String sanierenFuerLog(String wert) {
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
