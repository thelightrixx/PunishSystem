package de.lightrixx.punish.bridge;

import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.update.HangarUpdateService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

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
                        fail("Ein unabhängiger HTTPS-Download darf keinen Proxy-Rückruf benötigen.");
                    }
                });
    }

    private static byte[] daten(String version, String variante) {
        return (version + "-" + variante).getBytes(StandardCharsets.UTF_8);
    }

    private static String hash(byte[] daten) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(daten));
    }

    private static final class GithubAntwort implements HangarUpdateService.HttpAbruf {
        String version = "v4.5.3";
        boolean defekterDownload;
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
                summen.append(hash(daten(version, variante))).append("  ").append(name).append('\n');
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
        public byte[] ladeBytes(String url, long maxBytes) {
            downloads.add(url);
            assertEquals(Protokoll.MAX_UPDATE_DATEI_BYTES, maxBytes);
            beimDownload.run();
            return defekterDownload ? new byte[]{0}
                    : daten(version, url.endsWith("-bridge-1.21.jar") ? "bridge-1.21" : "bridge");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"bridge", "bridge-1.21"})
    void laedtOhneSpielerNurEigeneVarianteUndErhaeltLaufendeJar(String variante) throws Exception {
        var laufend = Files.writeString(ordner.resolve("meine-bridge.jar"), "laufende-version");
        var http = new GithubAntwort();
        var updater = new BridgeUpdater("v4.5.2", variante, empfaenger(variante), http);

        assertEquals("v4.5.3", updater.pruefeUndLade(REPOSITORY).orElseThrow());
        assertTrue(updater.pruefeUndLade(REPOSITORY).isEmpty());

        assertEquals(List.of(http.url("PunishSystem-v4.5.3-" + variante + ".jar")), http.downloads);
        assertArrayEquals(daten("v4.5.3", variante), Files.readAllBytes(ordner.resolve("update/meine-bridge.jar")));
        assertEquals("laufende-version", Files.readString(laufend));
        assertTrue(quittungen.isEmpty(), "Ein HTTPS-Download erzeugt keine Proxy-Transferquittung.");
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
}
