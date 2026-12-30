package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.server.RegisteredServer;
import de.lightrixx.punish.chatfilter.WortlistenFilter;
import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.storage.DateiSicherung;
import org.slf4j.Logger;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class TextVerteilung {

    public static final int CHUNK_GROESSE = 30000;

    private static final String WORTLISTE_KOPF = """
            # PunishSystem - zentrale Wortliste (Proxy-Master)
            # Wird per Text-Sync an alle Bridges verteilt. Einträge mit
            # /chatfilter add ergänzen (Konsole und Spieler möglich).
            """;

    private static final String GUI_MINIMAL = "gui:\n  titel: \"Punish\"\n";

    public interface Versand {
        void sende(RegisteredServer server, byte[] paket) throws Exception;
    }

    private final com.velocitypowered.api.proxy.ProxyServer proxy;
    private final Logger logger;
    private final File configOrdner;
    private final File chatfilterOrdner;
    private final Versand versand;
    private final ExecutorService pool;
    private final Map<String, Sendeauftrag> laufend = new HashMap<>();
    private final Map<String, Sendeauftrag> ausstehend = new HashMap<>();

    private record Paket(Map<String, byte[]> dateien, String hash) {
    }

    private record Sendeauftrag(RegisteredServer server, Paket paket) {
    }

    public enum WortStatus { GESPEICHERT, VORHANDEN, NICHT_GEFUNDEN, UNGUELTIG, ZU_GROSS, DATEIFEHLER }

    public record WortAenderung(WortStatus status, int anzahl, boolean syncAngestossen) {
    }

    private volatile Paket paket;

    public TextVerteilung(com.velocitypowered.api.proxy.ProxyServer proxy, Logger logger,
                          File datenOrdner, Versand versand) {
        this.proxy = Objects.requireNonNull(proxy, "Der Proxy darf nicht null sein.");
        this.logger = Objects.requireNonNull(logger, "Der Logger darf nicht null sein.");
        File daten = Objects.requireNonNull(datenOrdner, "Der Datenordner darf nicht null sein.");
        this.configOrdner = new File(daten, "config");
        this.chatfilterOrdner = new File(daten, "chatfilter");
        this.versand = Objects.requireNonNull(versand, "Der Versand darf nicht null sein.");
        this.pool = Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "punish-text-sync");
            thread.setDaemon(true);
            return thread;
        });
    }

    public synchronized boolean laden() {
        try {
            Path wortliste = wortliste();
            Path guiDatei = new File(configOrdner, "gui.yml").toPath();
            Files.createDirectories(guiDatei.getParent());
            if (Files.notExists(guiDatei)) {
                Files.write(guiDatei, leseSeedGui().orElseGet(() -> GUI_MINIMAL.getBytes(StandardCharsets.UTF_8)));
                logger.info("Zentrale GUI-Datei angelegt ({}).", guiDatei.getFileName());
            }
            Map<String, byte[]> neu = new LinkedHashMap<>();
            byte[] general = leseDatei(new File(configOrdner, "general.yml").toPath(), false);
            byte[] bereinigt = bereinigeGeneral(general)
                    .orElseThrow(() -> new IOException("general.yml und der Abschnitt netzwerk müssen YAML-Zuordnungen sein."));
            pruefeGroesse("general.yml", bereinigt, false);
            neu.put("general.yml", bereinigt);
            for (String name : List.of("messages.yml", "screens.yml", "broadcasts.yml", "gui.yml")) {
                byte[] daten = leseDatei(new File(configOrdner, name).toPath(), false);
                if (!(safeYaml().load(utf8(daten)) instanceof Map)) {
                    throw new IOException(name + " muss eine YAML-Zuordnung enthalten.");
                }
                // Im bestehenden GUI-Paket transportieren, damit die Dateiliste kompatibel bleibt.
                Path dialoge = configOrdner.toPath().resolve("dialogs.yml");
                if (name.equals("gui.yml") && Files.exists(dialoge)) {
                    Object wurzel = safeYaml().load(utf8(leseDatei(dialoge, false)));
                    if (!(wurzel instanceof Map<?, ?> map) || !(map.get("dialoge") instanceof Map<?, ?> abschnitt)) {
                        throw new IOException("dialogs.yml braucht den Abschnitt dialoge.");
                    }
                    var gemeinsam = new LinkedHashMap<>((Map<?, ?>) safeYaml().load(utf8(daten)));
                    Map<Object, Object> paketDaten = new LinkedHashMap<>(gemeinsam);
                    paketDaten.put("dialoge", abschnitt);
                    daten = safeYaml().dump(paketDaten).getBytes(StandardCharsets.UTF_8);
                    pruefeGroesse(name, daten, false);
                }
                neu.put(name, daten);
            }
            byte[] woerter = leseDatei(wortliste, true);
            utf8(woerter);
            neu.put("wortliste.txt", woerter.length == 0 ? new byte[]{'\n'} : woerter);

            Paket geladen = new Paket(Map.copyOf(neu), hashPaket(neu));
            paket = geladen;
            logger.info("Text-Sync bereit ({} Dateien, Paket {}).", neu.size(), kuerzeHash(geladen.hash()));
            return true;
        } catch (Exception e) {
            logger.warn("Text-Dateien konnten nicht geladen werden – bisheriger Text-Sync bleibt aktiv.", e);
            return false;
        }
    }

    private Path wortliste() throws IOException {
        Path datei = new File(chatfilterOrdner, "wortliste.txt").toPath();
        if (Files.notExists(datei)) {
            Files.createDirectories(datei.getParent());
            byte[] saat = leseSeedWortliste().orElseGet(() -> WORTLISTE_KOPF.getBytes(StandardCharsets.UTF_8));
            Files.write(datei, saat);
            logger.info("Zentrale Wortliste angelegt ({}).", datei.getFileName());
        }
        return datei;
    }

    private Optional<byte[]> leseSeedWortliste() {
        try (var in = getClass().getResourceAsStream("/config/wortliste.txt")) {
            if (in == null) {
                return Optional.empty();
            }
            byte[] daten = in.readAllBytes();
            return daten.length > 0 ? Optional.of(daten) : Optional.empty();
        } catch (Exception e) {
            logger.debug("Seed-Wortliste nicht lesbar.", e);
            return Optional.empty();
        }
    }

    private Optional<byte[]> leseSeedGui() {
        try (var in = getClass().getResourceAsStream("/config/gui.yml")) {
            if (in == null) {
                return Optional.empty();
            }
            byte[] daten = in.readAllBytes();
            return daten.length > 0 ? Optional.of(daten) : Optional.empty();
        } catch (Exception e) {
            logger.debug("Seed-GUI nicht lesbar.", e);
            return Optional.empty();
        }
    }

    static Optional<byte[]> bereinigeGeneral(byte[] roh) {
        Object geladen = safeYaml().load(new String(roh, StandardCharsets.UTF_8));
        if (!(geladen instanceof Map<?, ?> eintraege)) {
            // Kein Mapping (Redaktionsfehler): nie die rohe Datei verteilen – sie kann
            // speicher.mysql.passwort und bridge-secrets enthalten.
            return Optional.empty();
        }
        Map<Object, Object> karte = new LinkedHashMap<>(eintraege);
        karte.remove("discord");
        karte.remove("speicher");
        Object netzwerk = karte.get("netzwerk");
        if (netzwerk instanceof Map<?, ?> netz) {
            karte.put("netzwerk", bereinigeNetzwerk(netz));
        } else if (netzwerk != null) {
            // Auch eine irrtümlich als Liste angelegte Sektion kann Zugangsdaten enthalten.
            return Optional.empty();
        }
        org.yaml.snakeyaml.DumperOptions optionen = new org.yaml.snakeyaml.DumperOptions();
        optionen.setDefaultFlowStyle(org.yaml.snakeyaml.DumperOptions.FlowStyle.BLOCK);
        optionen.setAllowUnicode(true);
        return Optional.of(new org.yaml.snakeyaml.Yaml(optionen).dump(karte)
                .getBytes(StandardCharsets.UTF_8));
    }

    private static Map<Object, Object> bereinigeNetzwerk(Map<?, ?> netzwerk) {
        Map<Object, Object> netz = new LinkedHashMap<>(netzwerk);
        netz.remove("server-name");
        netz.remove("tunnel-secret");
        netz.remove("bridge-secrets");
        netz.remove("direkt");
        return netz;
    }

    private static org.yaml.snakeyaml.Yaml safeYaml() {
        var optionen = new org.yaml.snakeyaml.LoaderOptions();
        return new org.yaml.snakeyaml.Yaml(
                new org.yaml.snakeyaml.constructor.SafeConstructor(optionen));
    }

    private static byte[] leseDatei(Path datei, boolean leerErlaubt) throws IOException {
        if (!Files.isRegularFile(datei)) {
            throw new IOException("Textdatei nicht lesbar: " + datei);
        }
        try (var eingabe = Files.newInputStream(datei)) {
            byte[] daten = eingabe.readNBytes(Protokoll.MAX_TEXT_DATEI_BYTES + 1);
            pruefeGroesse(datei.toString(), daten, leerErlaubt);
            return daten;
        }
    }

    private static void pruefeGroesse(String name, byte[] daten, boolean leerErlaubt) throws IOException {
        if ((!leerErlaubt && daten.length == 0) || daten.length > Protokoll.MAX_TEXT_DATEI_BYTES) {
            throw new IOException("Ungültige Dateigröße für " + name + " (" + daten.length + " Bytes)");
        }
    }

    private static String utf8(byte[] daten) throws IOException {
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(daten)).toString();
    }

    static String hashPaket(Map<String, byte[]> dateien) {
        return Protokoll.textPaketHash(dateien);
    }

    public boolean aktiv() {
        return paket != null;
    }

    public String paketHash() {
        Paket aktuell = paket;
        return aktuell == null ? "" : aktuell.hash();
    }

    public synchronized void standEmpfangen(RegisteredServer server, String stand) {
        Paket aktuell = paket;
        if (server == null || aktuell == null) {
            return;
        }
        if (aktuell.hash().equalsIgnoreCase(stand == null ? "" : stand.trim())) {
            logger.debug("Text-Stand aktuell ({}).", serverName(server));
            return;
        }
        logger.info("Text-Sync an '{}' (Proxy-Stand neuer/abweichend).", serverName(server));
        planeVersand(server, aktuell);
    }

    public void quittungEmpfangen(RegisteredServer server, Protokoll.TextQuittung quittung) {
        if (quittung == null) {
            return;
        }
        if (quittung.erfolg()) {
            logger.info("Textpaket {} auf {} gespeichert.",
                    kuerzeHash(quittung.paketHash()), server == null ? "?" : serverName(server));
        } else {
            logger.warn("Text-Sync abgelehnt (Paket {} auf {}).",
                    kuerzeHash(quittung.paketHash()), server == null ? "?" : serverName(server));
        }
    }

    private static String kuerzeHash(String hash) {
        if (hash == null || hash.isBlank()) {
            return "?";
        }
        String sauber = hash.trim();
        return sauber.length() > 12 ? sauber.substring(0, 12) : sauber;
    }

    public synchronized boolean syncAnAlle() {
        Paket aktuell = paket;
        if (aktuell == null) {
            logger.warn("Text-Sync angefordert, aber inaktiv (Dateien fehlen?).");
            return false;
        }
        boolean geplant = false;
        for (RegisteredServer server : proxy.getAllServers()) {
            geplant |= planeVersand(server, aktuell);
        }
        return geplant;
    }

    public synchronized void syncAn(RegisteredServer server) {
        if (server != null && paket != null) {
            planeVersand(server, paket);
        }
    }

    private boolean planeVersand(RegisteredServer server, Paket aktuell) {
        if (pool.isShutdown()) {
            return false;
        }
        String name = serverName(server);
        Sendeauftrag neu = new Sendeauftrag(server, aktuell);
        Sendeauftrag aktiv = laufend.get(name);
        if (aktiv != null) {
            if (aktiv.paket().hash().equals(aktuell.hash())) {
                ausstehend.remove(name);
            } else {
                ausstehend.put(name, neu);
            }
            return true;
        }
        laufend.put(name, neu);
        try {
            pool.execute(() -> sendeAuftraege(name, neu));
            return true;
        } catch (java.util.concurrent.RejectedExecutionException e) {
            laufend.remove(name);
            logger.debug("Text-Sync an '{}' verworfen (Executor geschlossen).", name, e);
            return false;
        }
    }

    private void sendeAuftraege(String name, Sendeauftrag auftrag) {
        while (auftrag != null) {
            try {
                Paket aktuell = auftrag.paket();
                var namen = new ArrayList<>(aktuell.dateien().keySet());
                namen.sort(String::compareTo);
                for (String datei : namen) {
                    sendeDatei(auftrag.server(), datei, aktuell.dateien().get(datei));
                }
                versand.sende(auftrag.server(), Protokoll.textFertig(new Protokoll.TextFertig(aktuell.hash())));
                logger.info("Text-Sync an '{}' gesendet (Quittung ausstehend).", name);
            } catch (Exception e) {
                logger.warn("Text-Sync an '{}' fehlgeschlagen.", name, e);
            }
            synchronized (this) {
                auftrag = ausstehend.remove(name);
                if (auftrag == null) {
                    laufend.remove(name);
                } else {
                    laufend.put(name, auftrag);
                }
            }
        }
    }

    private void sendeDatei(RegisteredServer server, String name, byte[] daten) throws Exception {
        int anzahl = (daten.length + CHUNK_GROESSE - 1) / CHUNK_GROESSE;
        String hash = TextVerteilung.hashBytes(daten);
        versand.sende(server, Protokoll.textMeta(
                new Protokoll.TextMeta(name, daten.length, hash, CHUNK_GROESSE, anzahl)));
        for (int i = 0; i < anzahl; i++) {
            int von = i * CHUNK_GROESSE;
            int bis = Math.min(daten.length, von + CHUNK_GROESSE);
            byte[] teil = java.util.Arrays.copyOfRange(daten, von, bis);
            versand.sende(server, Protokoll.textBlock(
                    new Protokoll.TextBlock(name, i, teil)));
        }
    }

    static String hashBytes(byte[] daten) {
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            return java.util.HexFormat.of().formatHex(digest.digest(daten));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 nicht verfügbar.", e);
        }
    }

    public boolean wortHinzufuegen(String wort) {
        WortStatus status = bearbeiteWort(wort, true).status();
        return status == WortStatus.GESPEICHERT || status == WortStatus.VORHANDEN;
    }

    public boolean wortEntfernen(String wort) {
        return bearbeiteWort(wort, false).status() == WortStatus.GESPEICHERT;
    }

    public synchronized WortAenderung bearbeiteWort(String wort, boolean hinzufuegen) {
        Optional<String> gueltig = kanonischerEintrag(wort);
        if (gueltig.isEmpty()) {
            return new WortAenderung(WortStatus.UNGUELTIG, 0, false);
        }
        try {
            Path datei = wortliste();
            String stand = utf8(leseDatei(datei, true));
            String gesucht = gueltig.get();
            int anzahl = 0;
            var neu = new StringBuilder(stand.length());
            // Zeilenenden und Schreibweise der übrigen Zeilen bleiben erhalten.
            var zeilen = java.util.regex.Pattern.compile("[^\r\n]*(?:\r\n|\r|\n|$)").matcher(stand);
            while (zeilen.find()) {
                String zeile = zeilen.group();
                if (kanonischerEintrag(zeile.trim()).filter(gesucht::equals).isPresent()) {
                    anzahl++;
                } else {
                    neu.append(zeile);
                }
            }
            if (hinzufuegen && anzahl > 0) {
                return new WortAenderung(WortStatus.VORHANDEN, anzahl, false);
            }
            if (!hinzufuegen && anzahl == 0) {
                return new WortAenderung(WortStatus.NICHT_GEFUNDEN, 0, false);
            }
            String inhalt = hinzufuegen
                    ? stand + (stand.isEmpty() || stand.endsWith("\n") || stand.endsWith("\r") ? "" : "\n") + gesucht + "\n"
                    : neu.isEmpty() ? "\n" : neu.toString();
            byte[] daten = inhalt.getBytes(StandardCharsets.UTF_8);
            if (daten.length > Protokoll.MAX_TEXT_DATEI_BYTES) {
                return new WortAenderung(WortStatus.ZU_GROSS, 0, false);
            }
            schreibeAtomar(datei, stand, daten);
            boolean sync = laden() && syncAnAlle();
            return new WortAenderung(WortStatus.GESPEICHERT, hinzufuegen ? 1 : anzahl, sync);
        } catch (IOException e) {
            logger.warn("Zentrale Wortliste konnte nicht bearbeitet werden.", e);
            return new WortAenderung(WortStatus.DATEIFEHLER, 0, false);
        }
    }

    private static void schreibeAtomar(Path datei, String vorher, byte[] daten) throws IOException {
        Path temp = Files.createTempFile(datei.getParent(), "wortliste-", ".part");
        try {
            Files.write(temp, daten);
            DateiSicherung.ersetzeTextdatei(temp, datei, vorher);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public List<String> woerter() {
        Path datei = new File(chatfilterOrdner, "wortliste.txt").toPath();
        try {
            return utf8(leseDatei(datei, true)).lines()
                    .map(TextVerteilung::kanonischerEintrag)
                    .flatMap(Optional::stream)
                    .distinct()
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Zentrale Wortliste konnte nicht gelesen werden.", e);
        }
    }

    private static Optional<String> kanonischerEintrag(String zeile) {
        return zeile == null || zeile.stripLeading().startsWith("#")
                ? Optional.empty() : WortlistenFilter.gueltigerEintrag(zeile);
    }

    static String serverName(RegisteredServer server) {
        try {
            return server.getServerInfo().getName();
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(TextVerteilung.class).debug("Text-Sync-Servername konnte nicht gelesen werden.", e);
            return "?";
        }
    }

    public synchronized void schliessen() {
        try {
            ausstehend.clear();
            laufend.clear();
            pool.shutdownNow();
        } catch (Exception e) {
            logger.debug("Text-Sync-Pool konnte nicht beendet werden.", e);
        }
    }
}
