package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.net.UpdateTransfer;
import de.lightrixx.punish.update.UpdateVergleich;
import de.lightrixx.punish.util.PluginVersion;
import org.slf4j.Logger;

import java.io.DataInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

public final class UpdateVerteilung {

    public static final int CHUNK_GROESSE = 30000;
    private static final long PAUSE_MS = 10L;
    private static final long FRIST = TimeUnit.SECONDS.toNanos(90);
    private static final int MAX_VERSUCHE = 3;

    public interface Versand {
        void sende(RegisteredServer server, byte[] paket) throws Exception;
    }

    private record Datei(byte[] daten, String hash) {
        static Datei von(byte[] daten) {
            if (daten == null || daten.length == 0) {
                return null;
            }
            byte[] kopie = daten.clone();
            return new Datei(kopie, hashStill(kopie));
        }
    }

    private record Versuch(RegisteredServer server, Object bindung, String variante, String version,
                           Datei datei, UpdateTransfer transfer) { }

    // Alle Zustandswechsel unter der Verteilungssperre. Der Worker hält sie nie beim Senden.
    private static final class Ziel {
        RegisteredServer server;
        Object bindung;
        String variante = "";
        String geladen = "";
        String meldung = "wartet auf Anmeldung";
        boolean worker;
        boolean senden;
        boolean fertig;
        int anzahl;
        long frist;
        Versuch versuch;
        Boolean quittung;
        final java.util.Set<String> versandteVersionen = new java.util.HashSet<>();
        boolean altMehrdeutig;

        void zuruecksetzen() {
            versuch = null;
            anzahl = 0;
            quittung = null;
            senden = false;
            fertig = false;
            frist = 0;
            meldung = "wartet auf Anmeldung";
        }
    }

    private final ProxyServer proxy;
    private final Logger logger;
    private final Versand versand;
    private final BrueckenKanal kanal;
    private final LongSupplier zeit;
    private final ExecutorService pool = Executors.newFixedThreadPool(4,
            Thread.ofPlatform().daemon().name("punish-update-push-", 1).factory());
    private final ScheduledExecutorService waechter = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("punish-update-frist").factory());
    private final Map<String, Ziel> ziele = new HashMap<>();
    private Datei bridge;
    private Datei bridge121;
    private String version = "";
    private boolean geschlossen;

    public UpdateVerteilung(ProxyServer proxy, Logger logger, Versand versand) {
        this(proxy, logger, Objects.requireNonNull(versand), null, System::nanoTime);
    }

    public UpdateVerteilung(ProxyServer proxy, Logger logger, BrueckenKanal kanal) {
        this(proxy, logger, kanal, System::nanoTime);
    }

    UpdateVerteilung(ProxyServer proxy, Logger logger, BrueckenKanal kanal, LongSupplier zeit) {
        this(proxy, logger, null, Objects.requireNonNull(kanal), zeit);
    }

    private UpdateVerteilung(ProxyServer proxy, Logger logger, Versand versand, BrueckenKanal kanal,
                             LongSupplier zeit) {
        this.proxy = Objects.requireNonNull(proxy);
        this.logger = Objects.requireNonNull(logger);
        this.versand = versand;
        this.kanal = kanal;
        this.zeit = zeit;
        waechter.scheduleWithFixedDelay(this::pruefeFristen, 1, 1, TimeUnit.SECONDS);
    }

    public void legeAb(String neueVersion, byte[] daten, byte[] daten121) {
        Datei neu = Datei.von(daten);
        Datei neu121 = Datei.von(daten121);
        synchronized (this) {
            if (geschlossen) {
                return;
            }
            version = neueVersion == null ? "" : neueVersion.trim();
            bridge = neu;
            bridge121 = neu121;
            ziele.values().forEach(Ziel::zuruecksetzen);
        }
    }

    public synchronized boolean bereit() {
        return !geschlossen && !version.isBlank() && (bridge != null || bridge121 != null);
    }

    public synchronized String version() {
        return version;
    }

    private Object sitzung(RegisteredServer server) {
        return kanal == null ? server : kanal.transportSitzung(server);
    }

    public void standEmpfangen(RegisteredServer server, String kanonisch, String variante) {
        standEmpfangen(server, kanonisch, variante, "");
    }

    public void standEmpfangen(RegisteredServer server, String kanonisch, String variante, String laufend) {
        if (server != null) {
            standEmpfangen(server, kanonisch, variante, laufend, sitzung(server));
        }
    }

    public void standEmpfangen(RegisteredServer server, String kanonisch, String variante,
                               String laufend, Object bindung) {
        standEmpfangen(server, kanonisch, variante, laufend, bindung, "unbekannt");
    }

    synchronized void standEmpfangen(RegisteredServer server, String kanonisch, String variante,
                                     String laufend, Object bindung, String vorgemerkt) {
        if (geschlossen || server == null || bindung == null || sitzung(server) != bindung) {
            return;
        }
        Ziel ziel = ziele.computeIfAbsent(serverName(server), k -> new Ziel());
        String v = variante == null ? "" : variante.trim().toLowerCase(Locale.ROOT);
        String geladen = laufend == null ? "" : laufend.trim();
        if (ziel.bindung != bindung || !ziel.variante.equals(v) || !ziel.geladen.equals(geladen)) {
            if (ziel.bindung != bindung) {
                ziel.versandteVersionen.clear();
            }
            ziel.zuruecksetzen();
            ziel.server = server;
            ziel.bindung = bindung;
            ziel.variante = v;
            ziel.geladen = geladen;
        } else if (Boolean.TRUE.equals(ziel.quittung) && !"unbekannt".equals(vorgemerkt)
                && !version.equalsIgnoreCase(vorgemerkt)) {
            // Der neuere Stand ersetzt die frühere Quittung. Eine absichtlich
            // entfernte oder manuell ausgetauschte Datei nicht erneut aufdrängen.
            ziel.quittung = false;
            ziel.meldung = "Vormerkung nicht mehr bestätigt (" + vorgemerkt + "). Update-Ordner prüfen";
        }
        plane(ziel);
    }

    public synchronized void pushAnAlle(BrueckenKanal quelle) {
        if (!bereit()) {
            return;
        }
        for (RegisteredServer server : proxy.getAllServers()) {
            String name = serverName(server);
            Ziel ziel = ziele.computeIfAbsent(name, k -> new Ziel());
            if (kanal == null && quelle != null) {
                standEmpfangen(server, name, quelle.bridgeVarianten().get(name), quelle.bridgeVersionen().get(name));
            } else if (ziel.bindung != null && ziel.bindung == sitzung(server)) {
                plane(ziel);
            } else {
                ziel.zuruecksetzen();
                ziel.bindung = null;
                ziel.variante = "";
            }
        }
        logger.info("Update-Push an alle Bridges angestoßen (Version {}).", version);
    }

    public void pushAn(RegisteredServer server, String kanonisch, String variante) {
        pushVarianteAn(server, variante);
    }

    public synchronized void pushVarianteAn(RegisteredServer server, String variante) {
        if (server == null || variante == null || variante.isBlank() || !bereit()) {
            return;
        }
        Ziel ziel = ziele.get(serverName(server));
        String geladen = ziel != null && ziel.bindung == sitzung(server) ? ziel.geladen : "";
        standEmpfangen(server, serverName(server), variante, geladen);
    }

    private void plane(Ziel ziel) {
        if (!bereit() || ziel.versuch != null || ziel.anzahl > 0) {
            return;
        }
        if (!Protokoll.UPDATE_VARIANTEN.contains(ziel.variante)) {
            ziel.meldung = "wartet auf Bridge-Variante";
            return;
        }
        if (PluginVersion.istGueltig(ziel.geladen) && !UpdateVergleich.neuerVerfuegbar(ziel.geladen, version)) {
            ziel.meldung = "bereits geladen oder neuer (" + ziel.geladen + ")";
            return;
        }
        if (datei(ziel) == null) {
            ziel.meldung = "Datei für Variante fehlt";
            return;
        }
        einreihen(ziel);
    }

    private Datei datei(Ziel ziel) {
        return "bridge".equals(ziel.variante) ? bridge : bridge121;
    }

    private void einreihen(Ziel ziel) {
        ziel.senden = true;
        ziel.meldung = "eingeplant";
        if (ziel.worker) {
            return;
        }
        ziel.worker = true;
        try {
            pool.execute(() -> arbeite(ziel));
        } catch (RejectedExecutionException e) {
            ziel.worker = false;
            ziel.senden = false;
            ziel.meldung = "Versand geschlossen";
            logger.warn("Update für {} konnte nicht eingeplant werden.", serverName(ziel.server), e);
        }
    }

    private void arbeite(Ziel ziel) {
        Versuch versuch;
        synchronized (this) {
            if (geschlossen || !ziel.senden) {
                ziel.worker = false;
                return;
            }
            ziel.senden = false;
            Datei datei = datei(ziel);
            versuch = new Versuch(ziel.server, ziel.bindung, ziel.variante, version, datei,
                    new UpdateTransfer(UUID.randomUUID(), datei.hash()));
            ziel.versuch = versuch;
            ziel.anzahl++;
            ziel.fertig = false;
            ziel.altMehrdeutig = ziel.versandteVersionen.size() >= 64 || !ziel.versandteVersionen.add(version);
            ziel.frist = zeit.getAsLong() + FRIST;
            ziel.meldung = "sendet";
        }
        try {
            sendeDatei(ziel, versuch);
        } catch (Exception e) {
            synchronized (this) {
                if (ziel.versuch == versuch) {
                    fehler(ziel, "Versand fehlgeschlagen", true);
                    logger.warn("Update-Versand an {} fehlgeschlagen.", serverName(versuch.server()), e);
                }
            }
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
        } finally {
            synchronized (this) {
                ziel.worker = false;
                if (ziel.senden && !geschlossen) {
                    einreihen(ziel);
                }
            }
        }
    }

    private void sendeDatei(Ziel ziel, Versuch v) throws Exception {
        byte[] daten = v.datei().daten();
        int anzahl = (daten.length + CHUNK_GROESSE - 1) / CHUNK_GROESSE;
        if (!sende(ziel, v, Protokoll.updateMeta(new Protokoll.UpdateMeta(v.variante(), v.version(),
                daten.length, v.datei().hash(), CHUNK_GROESSE, anzahl)))) {
            return;
        }
        for (int i = 0; i < anzahl; i++) {
            int von = i * CHUNK_GROESSE;
            byte[] teil = Arrays.copyOfRange(daten, von, Math.min(daten.length, von + CHUNK_GROESSE));
            if (!sende(ziel, v, Protokoll.updateBlock(new Protokoll.UpdateBlock(v.variante(), i, teil)))) {
                return;
            }
            Thread.sleep(PAUSE_MS);
        }
        sende(ziel, v, Protokoll.updateFertig(new Protokoll.UpdateFertig(
                v.variante(), v.version(), v.datei().hash(), daten.length)));
    }

    private boolean sende(Ziel ziel, Versuch v, byte[] paket) throws Exception {
        synchronized (this) {
            if (ziel.versuch != v || geschlossen) {
                return false;
            }
            ziel.frist = zeit.getAsLong() + FRIST;
            if (paket[0] == Protokoll.UPDATE_FERTIG) {
                ziel.fertig = true;
                ziel.meldung = "Quittung ausstehend";
            }
        }
        byte[] mitId = v.transfer().ergaenze(paket);
        if (kanal != null) {
            kanal.sendeAnInSitzung(v.server(), v.bindung(), mitId);
        } else {
            versand.sende(v.server(), mitId);
        }
        return true;
    }

    public void empfangeQuittung(RegisteredServer server, Object bindung, DataInputStream daten) throws IOException {
        var quittung = Protokoll.leseUpdateQuittung(daten);
        bestaetige(server, bindung, quittung, UpdateTransfer.liesAnhang(daten));
    }

    public void quittungEmpfangen(RegisteredServer server, Protokoll.UpdateQuittung quittung) {
        if (server != null && quittung != null) {
            bestaetige(server, sitzung(server), quittung, null);
        }
    }

    private synchronized void bestaetige(RegisteredServer server, Object bindung, Protokoll.UpdateQuittung q,
                                         UpdateTransfer transfer) {
        if (geschlossen || server == null || bindung == null || sitzung(server) != bindung) {
            return;
        }
        String name = serverName(server);
        Ziel ziel = ziele.get(name);
        Versuch v = ziel == null ? null : ziel.versuch;
        if (v == null || v.bindung() != bindung || !v.version().equals(q.version())
                || !v.variante().equals(q.variante())) {
            return;
        }
        boolean alt = transfer == null;
        if (alt) {
            // v8 bis v4.6.4 liefert keine ID. Ein zweiter Versuch derselben Version
            // in dieser Sitzung ist damit nicht mehr zweifelsfrei zuzuordnen.
            if (ziel.altMehrdeutig || kanal != null && (!PluginVersion.istGueltig(ziel.geladen)
                    || UpdateVergleich.neuerVerfuegbar("v4.6.4", ziel.geladen))) {
                logger.warn("Quittung von {} ohne eindeutigen Versuch ignoriert ({}).", name, version);
                return;
            }
        } else if (!v.transfer().equals(transfer)) {
            return;
        }
        if (!q.erfolg()) {
            fehler(ziel, alt ? "Altpartner hat abgelehnt" : "Bridge hat abgelehnt", false);
        } else if (ziel.fertig || !alt) {
            // Eine neue Bridge kann eine bereits identische JAR direkt auf META bestätigen.
            ziel.quittung = true;
            ziel.frist = 0;
            ziel.versuch = null;
            ziel.meldung = alt ? "Altpartner meldet Vormerkung (ohne Hash und Versuch)" : "Vormerkung bestätigt";
            logger.info("Update {} für {} ({}), Versuch {}: {}.", version, name, ziel.variante,
                    ziel.anzahl, ziel.meldung);
        }
    }

    private void fehler(Ziel ziel, String grund, boolean wiederholen) {
        ziel.versuch = null;
        ziel.quittung = false;
        ziel.meldung = grund;
        if (wiederholen && ziel.anzahl < MAX_VERSUCHE) {
            ziel.frist = zeit.getAsLong() + TimeUnit.SECONDS.toNanos(5L * ziel.anzahl);
            ziel.meldung += ", Wiederholung geplant";
        } else {
            ziel.frist = 0;
        }
        logger.warn("Update {} für {} ({}), Versuch {}: {}.", version, serverName(ziel.server),
                ziel.variante, ziel.anzahl, ziel.meldung);
    }

    synchronized void pruefeFristen() {
        long jetzt = zeit.getAsLong();
        for (Ziel ziel : ziele.values()) {
            if (ziel.bindung == null) {
                continue;
            }
            if (ziel.bindung != sitzung(ziel.server)) {
                ziel.zuruecksetzen();
                ziel.bindung = null;
                ziel.variante = "";
                ziel.meldung = "Sitzung beendet, wartet auf Anmeldung";
            } else if (ziel.frist != 0 && jetzt - ziel.frist >= 0) {
                if (ziel.versuch != null) {
                    fehler(ziel, ziel.fertig ? "Quittung ausgeblieben" : "Versandfrist abgelaufen", true);
                } else if (Boolean.FALSE.equals(ziel.quittung)) {
                    ziel.quittung = null;
                    ziel.frist = 0;
                    einreihen(ziel);
                }
            }
        }
    }

    public synchronized Map<String, Boolean> quittungen() {
        Map<String, Boolean> ergebnis = new HashMap<>();
        ziele.forEach((name, ziel) -> {
            if (ziel.quittung != null && ziel.bindung == sitzung(ziel.server)) {
                ergebnis.put(name, ziel.quittung);
            }
        });
        return Map.copyOf(ergebnis);
    }

    public synchronized Map<String, String> status() {
        Map<String, String> ergebnis = new HashMap<>();
        if (bereit()) {
            ziele.forEach((name, ziel) -> {
                String meldung = ziel.bindung != null && ziel.bindung != sitzung(ziel.server)
                        ? "Sitzung beendet" : ziel.meldung;
                ergebnis.put(name, version + " " + ziel.variante + " " + meldung
                        + (ziel.anzahl > 0 ? " (Versuch " + ziel.anzahl + ")" : ""));
            });
        }
        return Map.copyOf(ergebnis);
    }

    static String hashStill(byte[] daten) {
        if (daten == null || daten.length == 0) {
            return "";
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(daten));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 fehlt.", e);
        }
    }

    static String serverName(RegisteredServer server) {
        return server.getServerInfo().getName();
    }

    public synchronized void schliessen() {
        geschlossen = true;
        ziele.clear();
        bridge = null;
        bridge121 = null;
        waechter.shutdownNow();
        pool.shutdownNow();
    }
}
