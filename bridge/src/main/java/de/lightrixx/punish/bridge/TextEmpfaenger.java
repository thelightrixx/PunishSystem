package de.lightrixx.punish.bridge;

import de.lightrixx.punish.bridge.chatfilter.ChatfilterDateisatz;
import de.lightrixx.punish.bridge.chatfilter.ChatfilterKonfiguration;
import de.lightrixx.punish.net.Protokoll;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Empfängt Textdateien vom Proxy (Text-Sync, Proxy = Master).
 * YML-Dateien landen im Cache-Ordner config-sync/ und werden beim Laden
 * über die lokalen Dateien gelegt; wortliste.txt ersetzt die lokale Liste.
 * Erst bei passendem Paket-Hash (TEXT_FERTIG) wird übernommen + neu geladen.
 */
public final class TextEmpfaenger {

    private static final Logger LOG = LoggerFactory.getLogger(TextEmpfaenger.class);

    public static final String SYNC_ORDNER = "config-sync";
    private static final String WARTENDE_WORTLISTE = ".wortliste-ausstehend";

    public interface Rueckmeldung {
        void quittung(String paketHash, boolean erfolg);

        void neuLaden();
    }

    private static final class Transfer {
        final String dateiname;
        final long groesse;
        final String sha256;
        final int anzahl;
        final java.io.ByteArrayOutputStream ausgabe;
        final MessageDigest digest;
        long geschrieben;
        int erwartet;

        Transfer(String dateiname, long groesse, String sha256,
                 int anzahl, java.io.ByteArrayOutputStream ausgabe, MessageDigest digest) {
            this.dateiname = dateiname;
            this.groesse = groesse;
            this.sha256 = sha256;
            this.anzahl = anzahl;
            this.ausgabe = ausgabe;
            this.digest = digest;
        }
    }

    private final Path datenOrdner;
    private volatile ChatfilterKonfiguration konfiguration;
    private Path rundenWortliste;
    private final Rueckmeldung rueckmeldung;
    private final Map<String, Transfer> aktiv = new LinkedHashMap<>();

    public TextEmpfaenger(org.bukkit.plugin.java.JavaPlugin plugin,
                          ChatfilterKonfiguration konfiguration, Rueckmeldung rueckmeldung) {
        this.datenOrdner = Objects.requireNonNull(plugin, "Das Plugin darf nicht null sein.")
                .getDataFolder().toPath();
        this.rueckmeldung = Objects.requireNonNull(rueckmeldung, "Die Rückmeldung darf nicht null sein.");
        setKonfiguration(konfiguration);
    }

    public void setKonfiguration(ChatfilterKonfiguration neu) {
        if (neu != null && !neu.hatLadeFehler()) {
            konfiguration = neu;
        }
    }

    private Path wortlisteZiel() {
        var aktuell = konfiguration;
        return aktuell == null
                ? datenOrdner.resolve(SYNC_ORDNER).resolve(WARTENDE_WORTLISTE)
                : aktuell.dateiAufloesen(aktuell.wortlisteDateiname()).toPath();
    }

    public static void uebernehmeWartendeWortliste(Path datenOrdner, Path wortliste) throws IOException {
        synchronized (ChatfilterDateisatz.SPERRE) {
            Path wartend = datenOrdner.resolve(SYNC_ORDNER).resolve(WARTENDE_WORTLISTE);
            if (Files.notExists(wartend)) {
                return;
            }
            if (wartend.toAbsolutePath().normalize().equals(wortliste.toAbsolutePath().normalize())) {
                return;
            }
            Path teil = ChatfilterDateisatz.teilDatei(wortliste);
            try {
                Files.copy(wartend, teil, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                ChatfilterDateisatz.uebernehmen(datenOrdner, Map.of(wortliste, teil));
                Files.delete(wartend);
            } finally {
                ChatfilterDateisatz.loescheTemporaer(teil);
            }
        }
    }

    public String paketHash() {
        synchronized (ChatfilterDateisatz.SPERRE) {
            try {
                Map<String, byte[]> dateien = new LinkedHashMap<>();
                for (String name : Protokoll.TEXT_DATEINAMEN) {
                    Path datei = "wortliste.txt".equals(name)
                            ? wortlisteZiel() : datenOrdner.resolve(SYNC_ORDNER).resolve(name);
                    if (!Files.isRegularFile(datei)) {
                        return "";
                    }
                    try (var eingabe = Files.newInputStream(datei)) {
                        byte[] daten = eingabe.readNBytes(Protokoll.MAX_TEXT_DATEI_BYTES + 1);
                        if (daten.length == 0 || daten.length > Protokoll.MAX_TEXT_DATEI_BYTES) {
                            return "";
                        }
                        dateien.put(name, daten);
                    }
                }
                return Protokoll.textPaketHash(dateien);
            } catch (IOException e) {
                LOG.debug("Text-Stand konnte nicht berechnet werden.", e);
                return "";
            }
        }
    }

    public synchronized void empfangeMeta(Protokoll.TextMeta meta) {
        Objects.requireNonNull(meta, "Die Meta darf nicht null sein.");
        if (aktiv.containsKey(meta.dateiname())) {
            abbrechen();
        }
        if (aktiv.isEmpty()) {
            rundenWortliste = wortlisteZiel();
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            var ausgabe = new java.io.ByteArrayOutputStream((int) Math.min(meta.groesse(), 262144L));
            aktiv.put(meta.dateiname(), new Transfer(meta.dateiname(), meta.groesse(),
                    meta.sha256(), meta.anzahl(), ausgabe, digest));
            LOG.info("Text-Transfer gestartet ('{}', {} Bytes in {} Blöcken).",
                    meta.dateiname(), meta.groesse(), meta.anzahl());
        } catch (Exception e) {
            LOG.warn("Text-Transfer konnte nicht gestartet werden.", e);
            abbrechen();
            meldeQuittung("", false);
        }
    }

    public synchronized void empfangeBlock(Protokoll.TextBlock block) {
        Objects.requireNonNull(block, "Der Block darf nicht null sein.");
        Transfer laufend = aktiv.get(block.dateiname());
        if (laufend == null) {
            LOG.debug("Text-Block ohne Transfer verworfen.");
            return;
        }
        if (block.index() != laufend.erwartet) {
            LOG.warn("Text-Transfer abgebrochen ('{}', Block {} statt {} erwartet).",
                    laufend.dateiname, block.index(), laufend.erwartet);
            abbrechen();
            meldeQuittung("", false);
            return;
        }
        if (laufend.geschrieben + block.daten().length > laufend.groesse) {
            LOG.warn("Text-Transfer abgebrochen ('{}', zu viele Bytes).", laufend.dateiname);
            abbrechen();
            meldeQuittung("", false);
            return;
        }
        try {
            laufend.ausgabe.write(block.daten());
            laufend.digest.update(block.daten());
            laufend.geschrieben += block.daten().length;
            laufend.erwartet++;
        } catch (Exception e) {
            LOG.warn("Text-Block konnte nicht geschrieben werden.", e);
            abbrechen();
            meldeQuittung("", false);
        }
    }

    public synchronized void empfangeFertig(Protokoll.TextFertig fertig) {
        Objects.requireNonNull(fertig, "Das Fertig darf nicht null sein.");
        if (!aktiv.keySet().equals(Protokoll.TEXT_DATEINAMEN)) {
            LOG.warn("Text-Paket verworfen: Dateisatz unvollständig.");
            abbrechen();
            meldeQuittung(fertig.paketHash(), false);
            return;
        }
        Map<String, byte[]> runde = new LinkedHashMap<>();
        try {
            for (var eintrag : aktiv.entrySet()) {
                Transfer laufend = eintrag.getValue();
                laufend.ausgabe.close();
                if (laufend.erwartet != laufend.anzahl || laufend.geschrieben != laufend.groesse) {
                    LOG.warn("Text-Transfer unvollständig ('{}'), Runde verworfen.", laufend.dateiname);
                    abbrechen();
                    meldeQuittung("", false);
                    return;
                }
                String hash = HexFormat.of().formatHex(laufend.digest.digest());
                if (!hash.equalsIgnoreCase(laufend.sha256)) {
                    LOG.warn("Text-Transfer Hash-Fehler ('{}'), Runde verworfen.", laufend.dateiname);
                    abbrechen();
                    meldeQuittung("", false);
                    return;
                }
                runde.put(laufend.dateiname, laufend.ausgabe.toByteArray());
            }
        } catch (Exception e) {
            LOG.warn("Text-Transfer konnte nicht abgeschlossen werden.", e);
            abbrechen();
            meldeQuittung("", false);
            return;
        }
        String rundeHash = Protokoll.textPaketHash(runde);
        if (!rundeHash.equalsIgnoreCase(fertig.paketHash())) {
            LOG.warn("Text-Paket unvollständig (Hash weicht ab), Runde verworfen.");
            abbrechen();
            meldeQuittung("", false);
            return;
        }
        try {
            uebernehmen(runde);
        } catch (Exception e) {
            LOG.warn("Text-Dateien konnten nicht übernommen werden.", e);
            abbrechen();
            meldeQuittung(fertig.paketHash(), false);
            return;
        }
        abbrechen();
        meldeQuittung(fertig.paketHash(), true);
        try {
            rueckmeldung.neuLaden();
        } catch (Exception e) {
            LOG.debug("Text-Reload nach Sync fehlgeschlagen.", e);
        }
    }

    private void uebernehmen(Map<String, byte[]> runde) throws Exception {
        Map<Path, Path> vorbereitet = new LinkedHashMap<>();
        try {
            for (var eintrag : runde.entrySet()) {
                String name = eintrag.getKey();
                byte[] daten = eintrag.getValue();
                String inhalt = StandardCharsets.UTF_8.newDecoder()
                        .decode(ByteBuffer.wrap(daten)).toString();
                if (name.endsWith(".yml")) {
                    new org.bukkit.configuration.file.YamlConfiguration().loadFromString(inhalt);
                }
                Path ziel = ("wortliste.txt".equals(name) ? rundenWortliste
                        : datenOrdner.resolve(SYNC_ORDNER).resolve(name)).toAbsolutePath().normalize();
                if (vorbereitet.containsKey(ziel)) {
                    throw new IOException("Mehrere Textdateien haben dasselbe Ziel: " + ziel);
                }
                Path teil = ChatfilterDateisatz.teilDatei(ziel);
                vorbereitet.put(ziel, teil);
                Files.write(teil, daten);
            }
            synchronized (ChatfilterDateisatz.SPERRE) {
                ChatfilterDateisatz.uebernehmen(datenOrdner, vorbereitet);
                // Bei einer Konfigurationsreparatur mitten im Transfer den späteren vollständigen Stand übernehmen.
                if (rundenWortliste.equals(datenOrdner.resolve(SYNC_ORDNER).resolve(WARTENDE_WORTLISTE))
                        && konfiguration != null) {
                    try {
                        uebernehmeWartendeWortliste(datenOrdner, wortlisteZiel());
                    } catch (IOException e) {
                        LOG.warn("Zentrale Wortliste bleibt bis zum nächsten Reload zwischengespeichert.", e);
                    }
                }
            }
        } finally {
            vorbereitet.values().forEach(ChatfilterDateisatz::loescheTemporaer);
        }
    }

    public synchronized void abbrechen() {
        aktiv.clear();
        rundenWortliste = null;
    }

    private void meldeQuittung(String paketHash, boolean erfolg) {
        try {
            rueckmeldung.quittung(paketHash, erfolg);
        } catch (Exception e) {
            LOG.debug("Text-Quittung fehlgeschlagen.", e);
        }
    }
}
