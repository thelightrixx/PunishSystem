package de.lightrixx.punish.bridge;

import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.update.HangarUpdateService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class BridgeUpdaterTest {

    @TempDir
    Path ordner;

    private static final String REPOSITORY = "thelightrixx/PunishSystem";
    private final List<Protokoll.UpdateQuittung> quittungen = new ArrayList<>();

    private JarEmpfaenger empfaenger(String variante) {
        return new JarEmpfaenger(ordner.resolve("update").toFile(), "meine-bridge.jar", variante,
                new JarEmpfaenger.Rueckmeldung() {
                    @Override
                    public void quittung(String v, String version, boolean erfolg) {
                        quittungen.add(new Protokoll.UpdateQuittung(v, version, erfolg));
                    }

                    @Override
                    public void standMelden() {
                        assertFalse(quittungen.isEmpty(), "Standmeldung darf nur auf eine Proxy-Quittung folgen.");
                    }
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"bridge", "bridge-1.21"})
    void aktiverPluginOrdnerIstKeinUpdateZiel(String variante) throws Exception {
        Path aktiv = Files.write(ordner.resolve("meine-bridge.jar"), daten("v4.6.4", variante));
        var empfang = new JarEmpfaenger(ordner.resolve(".").toFile(), "meine-bridge.jar", variante, aktiv,
                ordner, new JarEmpfaenger.Rueckmeldung() {
                    public void quittung(String v, String version, boolean erfolg) { assertFalse(erfolg); }
                    public void standMelden() { fail("Keine Vormerkung erwartet"); }
                });
        var neu = daten("v4.7.0", variante);
        var http = new GithubAntwort();
        http.version = "v4.7.0";
        var updater = new BridgeUpdater("v4.6.4", variante, empfang, http);
        assertThrows(IOException.class, () -> updater.pruefeUndLade(REPOSITORY));
        assertThrows(IOException.class, () -> empfang.stelleBereit(variante, http.version, neu, hash(neu)));
        assertArrayEquals(daten("v4.6.4", variante), Files.readAllBytes(aktiv));
        assertFalse(Files.exists(ordner.resolve(".punishsystem")));
    }

    static byte[] daten(String version, String variante) throws IOException {
        boolean velocity = "velocity".equals(variante);
        String hauptklasse = velocity ? "de.lightrixx.punish.velocity.PunishVelocity"
                : "de.lightrixx.punish.bridge.PunishBridge";
        String deskriptor = velocity ? """
                {"id":"punishsystem","main":"%s","version":"%s"}
                """.formatted(hauptklasse, version) : """
                name: PunishSystemBridge
                main: %s
                version: '%s'
                api-version: '%s'
                """.formatted(hauptklasse, version, "bridge-1.21".equals(variante) ? "1.21" : "26.1");
        var daten = new ByteArrayOutputStream();
        try (var jar = new JarOutputStream(daten)) {
            jar.putNextEntry(eintrag(velocity ? "velocity-plugin.json" : "plugin.yml"));
            jar.write(deskriptor.getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
            jar.putNextEntry(eintrag(hauptklasse.replace('.', '/') + ".class"));
            try (var klasse = BridgeUpdaterTest.class.getResourceAsStream("PunishBridge.class")) {
                org.junit.jupiter.api.Assertions.assertNotNull(klasse, "PunishBridge.class fehlt");
                klasse.transferTo(jar);
            }
            jar.closeEntry();
        }
        return daten.toByteArray();
    }

    private static JarEntry eintrag(String name) {
        var eintrag = new JarEntry(name);
        eintrag.setTime(0);
        return eintrag;
    }

    private static String hash(byte[] daten) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(daten));
    }

    private static final class GithubAntwort implements HangarUpdateService.HttpAbruf {
        String version = "v4.5.3";
        boolean defekterDownload;
        boolean vertauschteVariante;
        boolean prerelease;
        int abrufe;
        final List<String> downloads = new ArrayList<>();
        Runnable beimDownload = () -> { };

        private String url(String name) {
            return "https://github.com/" + REPOSITORY + "/releases/download/" + version + "/" + name;
        }

        @Override
        public String leseText(String url) throws Exception {
            abrufe++;
            var assets = new ArrayList<String>();
            var summen = new StringBuilder();
            for (String variante : List.of("velocity", "bridge", "bridge-1.21")) {
                String name = "PunishSystem-" + version + "-" + variante + ".jar";
                assets.add("{\"name\":\"" + name + "\",\"browser_download_url\":\"" + url(name) + "\"}");
                summen.append(hash(releaseDaten(variante))).append("  ").append(name).append('\n');
            }
            assets.add("{\"name\":\"SHA256SUMS.txt\",\"browser_download_url\":\"" + url("SHA256SUMS.txt") + "\"}");
            if (url.endsWith("/SHA256SUMS.txt")) {
                return summen.toString();
            }
            assertEquals("https://api.github.com/repos/" + REPOSITORY + "/releases/latest", url);
            return "{\"tag_name\":\"" + version + "\",\"draft\":false,\"prerelease\":" + prerelease
                    + ",\"assets\":[" + String.join(",", assets) + "]}";
        }

        @Override
        public byte[] ladeBytes(String url, long maxBytes) throws IOException {
            downloads.add(url);
            assertEquals(Protokoll.MAX_UPDATE_DATEI_BYTES, maxBytes);
            beimDownload.run();
            return defekterDownload ? new byte[]{0}
                    : releaseDaten(url.endsWith("-bridge-1.21.jar") ? "bridge-1.21" : "bridge");
        }

        private byte[] releaseDaten(String variante) throws IOException {
            return daten(version, vertauschteVariante && "bridge-1.21".equals(variante) ? "velocity" : variante);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"bridge", "bridge-1.21"})
    void laedtOhneSpielerNurEigeneVarianteUndErhaeltLaufendeJar(String variante) throws Exception {
        var laufend = Files.writeString(ordner.resolve("meine-bridge.jar"), "laufende-version");
        var http = new GithubAntwort();
        var empfang = empfaenger(variante);
        var updater = new BridgeUpdater("v4.5.2", variante, empfang, http);
        empfang.pruefeVormerkung();
        assertEquals("keine", empfang.stand("v4.5.2", variante).vorgemerkt());

        assertEquals("v4.5.3", updater.pruefeUndLade(REPOSITORY).orElseThrow());
        assertTrue(updater.pruefeUndLade(REPOSITORY).isEmpty());

        assertEquals(new Protokoll.UpdateStand("v4.5.2", variante, "v4.5.3", "HTTPS"),
                empfang.stand("v4.5.2", variante));
        var erneut = empfaenger(variante);
        erneut.pruefeVormerkung();
        assertEquals(new Protokoll.UpdateStand("v4.5.2", variante, "v4.5.3", "Datei"),
                erneut.stand("v4.5.2", variante));
        assertEquals(List.of(http.url("PunishSystem-v4.5.3-" + variante + ".jar")), http.downloads);
        assertArrayEquals(daten("v4.5.3", variante), Files.readAllBytes(ordner.resolve("update/meine-bridge.jar")));
        assertEquals("laufende-version", Files.readString(laufend));
        assertTrue(quittungen.isEmpty(), "Ein HTTPS-Download erzeugt keine Proxy-Transferquittung.");
    }

    private static java.util.stream.Stream<Arguments> updateWege() {
        var faelle = java.util.stream.Stream.<Arguments>builder();
        for (String variante : List.of("bridge", "bridge-1.21")) {
            for (String weg : List.of("Proxy", "HTTPS", "beide", "aus")) {
                for (String alt : List.of("keine", "v4.6.4", "v4.7.0", "v4.7.1")) {
                    faelle.add(Arguments.of(variante, weg, alt));
                }
            }
        }
        return faelle.build();
    }

    @ParameterizedTest
    @MethodSource("updateWege")
    void vormerkungNachNeustartUndKonkurrierendenWegen(String variante, String weg, String alt) throws Exception {
        var ziel = Files.createDirectories(ordner.resolve("update")).resolve("meine-bridge.jar");
        if (!"keine".equals(alt)) {
            Files.write(ziel, daten(alt, variante));
        }
        var http = new GithubAntwort();
        http.version = "v4.7.0";
        var empfang = empfaenger(variante);
        empfang.geladen("v4.6.4");
        empfang.pruefeVormerkung();
        assertEquals(alt, empfang.stand("v4.6.4", variante).vorgemerkt());
        var updater = new BridgeUpdater("v4.6.4", variante, empfang, http);
        boolean push = "Proxy".equals(weg) || "beide".equals(weg);
        byte[] neu = daten(http.version, variante);
        if (push) {
            empfang.empfangeMeta(meta(variante, http.version, neu));
        }
        if ("HTTPS".equals(weg) || "beide".equals(weg)) {
            updater.pruefeUndLade(REPOSITORY);
        }
        if (push && quittungen.isEmpty()) {
            empfang.empfangeBlock(new Protokoll.UpdateBlock(variante, 0, neu));
            empfang.empfangeFertig(new Protokoll.UpdateFertig(variante, http.version, hash(neu), neu.length));
        }
        assertEquals(push ? List.of(new Protokoll.UpdateQuittung(variante, http.version, !"v4.7.1".equals(alt)))
                : List.of(), quittungen);
        String erwartet = "aus".equals(weg) || "v4.7.1".equals(alt) ? alt : http.version;
        var erneut = empfaenger(variante);
        erneut.pruefeVormerkung();
        assertEquals(erwartet, erneut.stand("v4.6.4", variante).vorgemerkt());
        if ("keine".equals(erwartet)) {
            assertFalse(Files.exists(ziel));
        } else {
            assertArrayEquals(daten(erwartet, variante), Files.readAllBytes(ziel));
        }
        if ("aus".equals(weg)) {
            assertEquals(0, http.abrufe);
        }
    }

    @Test
    void bestaetigungMeldetZwischenzeitlichExternBereitgestellteDatei() throws Exception {
        var empfang = empfaenger("bridge");
        empfang.pruefeVormerkung();
        byte[] daten = daten("v4.7.0", "bridge");
        Files.write(Files.createDirectories(ordner.resolve("update")).resolve("meine-bridge.jar"), daten);
        empfang.empfangeMeta(meta("bridge", "v4.7.0", daten));
        assertEquals(List.of(new Protokoll.UpdateQuittung("bridge", "v4.7.0", true)), quittungen);
        assertEquals("v4.7.0", empfang.stand("v4.6.4", "bridge").vorgemerkt());
    }

    @Test
    void unklareDateiendungGiltNichtAlsBestaetigteVormerkung() throws Exception {
        var empfang = empfaenger("bridge");
        var ziel = Files.createDirectories(ordner.resolve("update")).resolve("vorher.jar.bak");
        Files.write(ziel, daten("v4.7.0", "bridge"));
        empfang.pruefeVormerkung();
        assertEquals("unklar", empfang.stand("v4.6.4", "bridge").vorgemerkt());
    }

    @Test
    void beschaedigteVormerkungWirdErneutHeruntergeladen() throws Exception {
        var http = new GithubAntwort();
        var updater = new BridgeUpdater("v4.5.2", "bridge-1.21", empfaenger("bridge-1.21"), http);
        updater.pruefeUndLade(REPOSITORY);
        Files.writeString(ordner.resolve("update/meine-bridge.jar"), "kaputt");

        assertTrue(updater.pruefeUndLade(REPOSITORY).isPresent());
        assertEquals(2, http.downloads.size());
        assertArrayEquals(daten("v4.5.3", "bridge-1.21"), Files.readAllBytes(ordner.resolve("update/meine-bridge.jar")));
    }

    @Test
    void fehlerhafterDownloadErhaeltVorherigeGepruefteVormerkung() throws Exception {
        var http = new GithubAntwort();
        var updater = new BridgeUpdater("v4.5.2", "bridge-1.21", empfaenger("bridge-1.21"), http);
        updater.pruefeUndLade(REPOSITORY);
        http.version = "v4.5.4";
        http.defekterDownload = true;

        assertThrows(IllegalStateException.class, () -> updater.pruefeUndLade(REPOSITORY));
        assertArrayEquals(daten("v4.5.3", "bridge-1.21"), Files.readAllBytes(ordner.resolve("update/meine-bridge.jar")));
        http.defekterDownload = false;
        assertEquals("v4.5.4", updater.pruefeUndLade(REPOSITORY).orElseThrow());
    }

    @Test
    void falschePlattformMitPassenderSummeErhaeltVorherigeVormerkung() throws Exception {
        var http = new GithubAntwort();
        var updater = new BridgeUpdater("v4.5.2", "bridge-1.21", empfaenger("bridge-1.21"), http);
        updater.pruefeUndLade(REPOSITORY);
        http.version = "v4.5.4";
        http.vertauschteVariante = true;

        assertThrows(java.io.IOException.class, () -> updater.pruefeUndLade(REPOSITORY));
        assertArrayEquals(daten("v4.5.3", "bridge-1.21"),
                Files.readAllBytes(ordner.resolve("update/meine-bridge.jar")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"v4.5.3", "v4.5.4"})
    void aktuelleOderNeuereBridgeWirdNichtUeberschrieben(String laufendeVersion) throws Exception {
        var http = new GithubAntwort();
        var updater = new BridgeUpdater(laufendeVersion, "bridge-1.21", empfaenger("bridge-1.21"), http);
        assertTrue(updater.pruefeUndLade(REPOSITORY).isEmpty());
        assertTrue(http.downloads.isEmpty());
        assertFalse(Files.exists(ordner.resolve("update")));
    }

    @Test
    void vorgemerktesNeueresUpdateWirdNichtZurueckgesetzt() throws Exception {
        var http = new GithubAntwort();
        var updater = new BridgeUpdater("v4.5.1", "bridge", empfaenger("bridge"), http);
        updater.pruefeUndLade(REPOSITORY);
        http.version = "v4.5.2";
        assertTrue(updater.pruefeUndLade(REPOSITORY).isEmpty());
        assertEquals(1, http.downloads.size());
    }

    @Test
    void vorabversionWirdNichtAutomatischInstalliert() {
        var http = new GithubAntwort();
        http.prerelease = true;
        var updater = new BridgeUpdater("v4.5.2", "bridge", empfaenger("bridge"), http);
        assertThrows(IllegalStateException.class, () -> updater.pruefeUndLade(REPOSITORY));
        assertTrue(http.downloads.isEmpty());
    }

    @Test
    void deaktivierungVerhindertNochLaufendeBereitstellungUndWeitereAbrufe() throws Exception {
        var http = new GithubAntwort();
        var updater = new BridgeUpdater("v4.5.2", "bridge", empfaenger("bridge"), http);
        http.beimDownload = updater::schliessen;
        assertTrue(updater.pruefeUndLade(REPOSITORY).isEmpty());
        assertFalse(Files.exists(ordner.resolve("update")));
        int abrufe = http.abrufe;
        assertTrue(updater.pruefeUndLade(REPOSITORY).isEmpty());
        assertEquals(abrufe, http.abrufe);
    }

    @ParameterizedTest
    @ValueSource(strings = {"bridge", "bridge-1.21"})
    void neuerEmpfaengerSchuetztNeuereVormerkungAufBeidenWegen(String variante) throws Exception {
        var http = new GithubAntwort();
        var ziel = Files.createDirectories(ordner.resolve("update")).resolve("meine-bridge.jar");
        byte[] neu = daten("v4.5.4", variante);
        Files.write(ziel, neu);
        var updater = new BridgeUpdater("v4.5.1", variante, empfaenger(variante), http);
        assertTrue(updater.pruefeUndLade(REPOSITORY).isEmpty());
        assertTrue(http.downloads.isEmpty());
        var empfang = empfaenger(variante);
        byte[] alt = daten(http.version, variante);
        empfang.empfangeMeta(meta(variante, http.version, alt));
        assertEquals(List.of(new Protokoll.UpdateQuittung(variante, http.version, false)), quittungen);
        assertArrayEquals(neu, Files.readAllBytes(ziel));
    }

    private static Protokoll.UpdateMeta meta(String variante, String version, byte[] bytes) throws Exception {
        return new Protokoll.UpdateMeta(variante, version, bytes.length, hash(bytes), 30000,
                (bytes.length + 29999) / 30000);
    }

    @Test
    void neuerLokalerDownloadSchliesstAelterenPushNegativAb() throws Exception {
        var empfang = empfaenger("bridge");
        var http = new GithubAntwort();
        var updater = new BridgeUpdater("v4.5.1", "bridge", empfang, http);
        byte[] alt = daten("v4.5.2", "bridge");
        empfang.empfangeMeta(meta("bridge", "v4.5.2", alt));
        empfang.empfangeBlock(new Protokoll.UpdateBlock("bridge", 0, alt));
        assertTrue(updater.pruefeUndLade(REPOSITORY).isPresent());
        empfang.empfangeFertig(new Protokoll.UpdateFertig("bridge", "v4.5.2", hash(alt), alt.length));
        assertEquals(List.of(new Protokoll.UpdateQuittung("bridge", "v4.5.2", false)), quittungen);
        assertArrayEquals(daten(http.version, "bridge"), Files.readAllBytes(ordner.resolve("update/meine-bridge.jar")));
    }
}
