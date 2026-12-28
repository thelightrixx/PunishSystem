package de.lightrixx.punish.update;

import de.lightrixx.punish.util.PluginVersion;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.jar.JarFile;
import java.util.zip.CRC32;

/** Prüft lokale und heruntergeladene PunishSystem-JARs unabhängig vom Dateinamen. */
public final class UpdateJarPruefung {

    private static final String VELOCITY_DESCRIPTOR = "velocity-plugin.json";
    private static final String BRIDGE_DESCRIPTOR = "plugin.yml";
    private static final int MAX_DESCRIPTOR_BYTES = 128 * 1024;

    private UpdateJarPruefung() {
    }

    /** Prüft die erwartete Variante (velocity, bridge oder bridge-1.21) und die eingebettete Version. */
    public static void pruefe(Path datei, String variante, String erwarteteVersion) throws IOException {
        String version = liesVersion(datei, variante);
        if (!gleicheVersion(version, erwarteteVersion)) {
            throw new IOException("JAR-Version stimmt nicht: erwartet " + erwarteteVersion + ", gefunden " + version + ".");
        }
    }

    /** Prüft einen bereits größen- und hashgeprüften Download vor seiner Bereitstellung. */
    public static void pruefe(byte[] daten, String variante, String erwarteteVersion) throws IOException {
        // JarFile prüft auch das ZIP-Zentralverzeichnis, das bei einem abgebrochenen Download fehlen kann.
        Path temporaer = Files.createTempFile("punish-update-", ".jar");
        try {
            Files.write(temporaer, daten);
            pruefe(temporaer, variante, erwarteteVersion);
        } finally {
            Files.delete(temporaer);
        }
    }

    /** Liest die Version erst nach erfolgreicher Prüfung von Plattform, Plugin-ID, API und Hauptklasse. */
    public static String liesVersion(Path datei, String variante) throws IOException {
        Objects.requireNonNull(datei, "Die JAR-Datei darf nicht null sein.");
        String api = switch (variante) {
            case "velocity" -> null;
            case "bridge" -> "26.1";
            case "bridge-1.21" -> "1.21";
            default -> throw new IOException("Unbekannte JAR-Variante: " + variante);
        };
        boolean velocity = api == null;
        String descriptor = velocity ? VELOCITY_DESCRIPTOR : BRIDGE_DESCRIPTOR;
        String hauptklasse = velocity
                ? "de.lightrixx.punish.velocity.PunishVelocity" : "de.lightrixx.punish.bridge.PunishBridge";
        try (JarFile jar = new JarFile(datei.toFile(), false)) {
            if (jar.getJarEntry(velocity ? BRIDGE_DESCRIPTOR : VELOCITY_DESCRIPTOR) != null
                    || jar.getJarEntry("paper-plugin.yml") != null) {
                throw new IOException("JAR enthält einen fremden Plattform-Deskriptor.");
            }
            String hauptdatei = hauptklasse.replace('.', '/') + ".class";
            var klasse = jar.getJarEntry(hauptdatei);
            if (jar.stream().filter(e -> descriptor.equals(e.getName())).count() != 1
                    || klasse == null || klasse.getSize() <= 0
                    || jar.stream().filter(e -> hauptdatei.equals(e.getName())).count() != 1) {
                throw new IOException("JAR benötigt genau einen Deskriptor " + descriptor
                        + " und die Hauptklasse für " + variante + ".");
            }
            Map<?, ?> meta = liesDeskriptor(jar, descriptor);
            String id = velocity ? "punishsystem" : "PunishSystemBridge";
            if (!id.equals(meta.get(velocity ? "id" : "name")) || !hauptklasse.equals(meta.get("main"))) {
                throw new IOException("Plugin-ID oder Hauptklasse stimmt nicht für " + variante + ".");
            }
            // Velocity veröffentlicht keine api-version. Bei Paper unterscheidet sie die beiden Bridges.
            if (api != null && !api.equals(String.valueOf(meta.get("api-version")))) {
                throw new IOException("JAR-API stimmt nicht für " + variante + ": erwartet " + api + ".");
            }
            if (!(meta.get("version") instanceof String version) || !PluginVersion.istGueltig(version)) {
                throw new IOException("JAR enthält keine gültige Plugin-Version.");
            }
            return PluginVersion.parse(version).voll();
        }
    }

    public static boolean gleicheVersion(String links, String rechts) {
        var a = PluginVersion.tryParse(links);
        var b = PluginVersion.tryParse(rechts);
        return a.isPresent() && b.isPresent() && a.get().voll().equalsIgnoreCase(b.get().voll());
    }

    private static Map<?, ?> liesDeskriptor(JarFile jar, String name) throws IOException {
        var eintrag = jar.getJarEntry(name);
        try (var in = jar.getInputStream(eintrag)) {
            byte[] daten = in.readNBytes(MAX_DESCRIPTOR_BYTES + 1);
            var crc = new CRC32();
            crc.update(daten);
            if (daten.length > MAX_DESCRIPTOR_BYTES || daten.length != eintrag.getSize()
                    || crc.getValue() != eintrag.getCrc()) {
                throw new IOException("JAR-Deskriptor ist beschädigt oder zu groß: " + name);
            }
            var optionen = new LoaderOptions();
            optionen.setAllowDuplicateKeys(false);
            optionen.setMaxAliasesForCollections(0);
            optionen.setNestingDepthLimit(20);
            String text = new String(daten, StandardCharsets.UTF_8);
            if ((!VELOCITY_DESCRIPTOR.equals(name) || text.stripLeading().startsWith("{"))
                    && new Yaml(new SafeConstructor(optionen)).load(text) instanceof Map<?, ?> meta) {
                return meta;
            }
            throw new IOException("JAR-Deskriptor ist kein Objekt: " + name);
        } catch (YAMLException e) {
            throw new IOException("JAR-Deskriptor ist ungültig: " + name, e);
        }
    }
}
