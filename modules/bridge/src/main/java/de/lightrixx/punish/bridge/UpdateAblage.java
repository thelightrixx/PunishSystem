package de.lightrixx.punish.bridge;

import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.update.UpdateJarPruefung;
import de.lightrixx.punish.update.UpdateVergleich;
import de.lightrixx.punish.util.PluginVersion;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.jar.JarFile;
import java.util.zip.ZipException;

/** Gemeinsame Entscheidung für lokale Downloads und Proxy-Push, auch beim Empfängerwechsel. */
final class UpdateAblage {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(UpdateAblage.class);
    private final Path ordner;
    private final Path aktiveDatei;
    private final Path pluginOrdner;
    private final String dateiname;
    private final String variante;
    private String geladen;
    private Path eigenesZiel;
    private BasicFileAttributes eigeneDatei;
    private String eigenerHash;
    private String eigeneQuelle = "Datei";

    record Vormerkung(String version, String quelle) {}

    Vormerkung vormerkung() throws IOException {
        synchronized (UpdateAblage.class) {
            pruefeTrennung();
            if (Files.notExists(ordner)) return new Vormerkung("keine", "unbekannt");
            Path kandidat = null;
            try (var dateien = Files.newDirectoryStream(ordner)) {
                for (Path datei : dateien) {
                    if (!moeglicheBridge(datei)) continue;
                    if (kandidat != null || istUnzulaessig(datei,
                            Files.readAttributes(datei, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS))) {
                        throw new IOException("Unklare Vormerkung im Update-Ordner.");
                    }
                    kandidat = datei;
                }
            }
            if (kandidat == null) return new Vormerkung("keine", "unbekannt");
            String version = UpdateJarPruefung.liesVersion(kandidat, variante);
            String quelle = kandidat.equals(eigenesZiel) && hash(kandidat).equals(eigenerHash)
                    ? eigeneQuelle : "Datei";
            return new Vormerkung(version, quelle);
        }
    }

    enum Stand { OFFEN, IDENTISCH, NEUER }

    private record Bestand(Path ziel, Stand stand, boolean sichern) { }

    UpdateAblage(Path ordner, String dateiname, String variante, Path aktiveDatei, Path pluginOrdner) {
        this.aktiveDatei = aktiveDatei;
        this.pluginOrdner = pluginOrdner;
        this.ordner = ordner.toAbsolutePath().normalize();
        this.dateiname = dateiname;
        this.variante = variante;
    }

    // Paper kann eine remappte Kopie laden. Auch das ursprüngliche Plugin-Verzeichnis
    // muss dann getrennt bleiben. Bei jedem Zugriff erneut auf Pfad-Aliase prüfen.
    private void pruefeTrennung() throws IOException {
        if (pluginOrdner == null || Files.notExists(ordner, LinkOption.NOFOLLOW_LINKS)) { return; }
        if (Files.isSameFile(ordner, pluginOrdner)
                || Files.isSameFile(ordner, aktiveDatei.toAbsolutePath().getParent())) {
            throw new IOException("Update-Ordner und aktiver Plugin-Ordner müssen verschieden sein.");
        }
    }

    void geladen(String version) {
        geladen = version;
    }

    Path temporaer() throws IOException {
        pruefeTrennung();
        var staging = ordner.resolve(".punishsystem");
        Files.createDirectories(staging);
        if (!Files.isDirectory(staging, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Ungültiges Update-Zwischenverzeichnis: " + staging);
        }
        // Paper 1.21 sucht auch in Dateien ohne .jar-Endung, aber nicht in Unterordnern.
        return Files.createTempFile(staging, "bridge-", ".part");
    }

    Stand pruefe(String v, String version, String hash) throws IOException {
        synchronized (UpdateAblage.class) {
            return bestand(v, version, hash).stand();
        }
    }

    private Bestand bestand(String v, String version, String hash) throws IOException {
        if (!Protokoll.UPDATE_VARIANTEN.contains(v) || !variante.isEmpty() && !variante.equals(v)
                || !PluginVersion.istGueltig(version)) {
            throw new IOException("Unpassende Variante oder Version: " + v + " " + version);
        }
        if (geladen != null && !UpdateVergleich.neuerVerfuegbar(geladen, version)) {
            throw new IOException("Kein nachweisbares Update gegenüber der geladenen Version " + geladen);
        }
        pruefeTrennung();
        Path ziel = ordner.resolve(dateiname.isEmpty() ? JarEmpfaenger.dateinameFuer(v, version) : dateiname);
        Path gefunden = null;
        if (!Files.notExists(ordner)) {
            try (var dateien = Files.newDirectoryStream(ordner)) {
                for (Path datei : dateien) {
                    if (datei.equals(ziel) || moeglicheBridge(datei)) {
                        if (gefunden != null) {
                            throw new IOException("Mehrere mögliche Bridge-Updates: " + gefunden + ", " + datei);
                        }
                        gefunden = datei;
                    }
                }
            }
        }
        if (gefunden == null) {
            return new Bestand(ziel, Stand.OFFEN, false);
        }
        if (aktiveDatei != null && Files.isSameFile(gefunden, aktiveDatei)) {
            throw new IOException("Die aktive Bridge darf nicht als Update-Ziel dienen.");
        }
        var attribute = Files.readAttributes(gefunden, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (istUnzulaessig(gefunden, attribute)) {
            throw new IOException("Unklarer Update-Kandidat: " + gefunden);
        }
        String vorhanden;
        try {
            vorhanden = UpdateJarPruefung.liesVersion(gefunden, v);
        } catch (ZipException e) {
            // Nur eine von genau diesem Empfänger geschriebene und anschließend beschädigte
            // Datei reparieren. Bei fremdem oder unklarem Bestand nichts ersetzen.
            if (!gefunden.equals(eigenesZiel) || !selbeDatei(attribute)
                    || !hash.equalsIgnoreCase(eigenerHash)) {
                throw new IOException("Unbekannte Datei im Update-Ordner: " + gefunden, e);
            }
            return new Bestand(gefunden, Stand.OFFEN, true);
        }
        if (UpdateVergleich.neuerVerfuegbar(version, vorhanden)) {
            return new Bestand(gefunden, Stand.NEUER, false);
        }
        if (UpdateVergleich.neuerVerfuegbar(vorhanden, version)) {
            // Einen eindeutig erkannten alten Namen weiterverwenden, nie eine zweite JAR erzeugen.
            return new Bestand(gefunden, Stand.OFFEN, false);
        }
        if (!UpdateJarPruefung.gleicheVersion(vorhanden, version) || !hash.equalsIgnoreCase(hash(gefunden))) {
            throw new IOException("Versions- oder Hashkonflikt im Update-Ordner: " + gefunden);
        }
        return new Bestand(gefunden, Stand.IDENTISCH, false);
    }

    private static boolean istUnzulaessig(Path datei, BasicFileAttributes attribute) {
        return !attribute.isRegularFile() || attribute.size() > Protokoll.MAX_UPDATE_DATEI_BYTES
                || !datei.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar");
    }

    private boolean selbeDatei(BasicFileAttributes bestand) {
        // Windows liefert nicht immer einen fileKey. Die Reparatur sichert die Datei in jedem Fall.
        return eigeneDatei.fileKey() != null ? eigeneDatei.fileKey().equals(bestand.fileKey())
                : eigeneDatei.creationTime().equals(bestand.creationTime());
    }

    private static boolean moeglicheBridge(Path datei) throws IOException {
        String name = datei.getFileName().toString().toLowerCase(Locale.ROOT);
        if (Files.isDirectory(datei, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        if (name.startsWith("punishsystem") && name.endsWith(".jar")) {
            return true;
        }
        if (!Files.isRegularFile(datei, LinkOption.NOFOLLOW_LINKS)) {
            return name.endsWith(".jar");
        }
        try (var jar = new JarFile(datei.toFile(), false)) {
            if (jar.getJarEntry("de/lightrixx/punish/bridge/PunishBridge.class") != null) {
                return true;
            }
            var meta = jar.getJarEntry("plugin.yml");
            if (meta == null) {
                return false;
            }
            try (var in = jar.getInputStream(meta)) {
                return new String(in.readNBytes(128 * 1024), java.nio.charset.StandardCharsets.UTF_8)
                        .contains("PunishSystemBridge");
            }
        } catch (ZipException e) {
            if (name.endsWith(".jar")) {
                throw new IOException("Unlesbare JAR im Update-Ordner: " + datei, e);
            }
            LOG.debug("Keine JAR im Update-Ordner: {}", datei, e);
            return false;
        }
    }

    void uebernehme(Path teil, String v, String version, String erwartet, String quelle) throws IOException {
        if (Files.size(teil) > Protokoll.MAX_UPDATE_DATEI_BYTES || !hash(teil).equalsIgnoreCase(erwartet)) {
            throw new IOException("SHA-256 oder Größe des Bridge-Updates stimmt nicht.");
        }
        UpdateJarPruefung.pruefe(teil, v, version);
        // Finaler Vergleich und Austausch sind auch über verschiedene Empfänger hinweg unteilbar.
        synchronized (UpdateAblage.class) {
            var bestand = bestand(v, version, erwartet);
            if (bestand.stand() == Stand.NEUER) {
                throw new IOException("Neuere Bridge bereits vorgemerkt: " + bestand.ziel());
            }
            if (bestand.stand() == Stand.IDENTISCH) {
                return;
            }
            if (bestand.sichern()) {
                var sicherung = Files.createTempFile(teil.getParent(), "beschaedigt-", ".bak");
                Files.copy(bestand.ziel(), sicherung, StandardCopyOption.REPLACE_EXISTING);
                LOG.warn("Beschädigte eigene Update-Datei vor der Reparatur gesichert: {}", sicherung);
            }
            var attribute = Files.readAttributes(teil, BasicFileAttributes.class);
            Files.move(teil, bestand.ziel(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            eigenesZiel = bestand.ziel();
            eigeneDatei = attribute;
            eigenerHash = erwartet;
            eigeneQuelle = quelle;
            LOG.info("Bridge-Update {} ({}) für den nächsten Start vorgemerkt: {}", version, v, bestand.ziel());
        }
    }

    private static String hash(Path datei) throws IOException {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var in = new DigestInputStream(Files.newInputStream(datei), digest)) {
                in.transferTo(OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 fehlt.", e);
        }
    }
}
