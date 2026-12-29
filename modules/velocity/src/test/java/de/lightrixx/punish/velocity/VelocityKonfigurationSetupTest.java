package de.lightrixx.punish.velocity;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class VelocityKonfigurationSetupTest {

    @Test
    void diagnoseZeigtAktivenSpeicherUndNeustartbedarf() {
        var proxy = org.mockito.Mockito.mock(com.velocitypowered.api.proxy.ProxyServer.class);
        var config = org.mockito.Mockito.mock(VelocityKonfiguration.class);
        for (String aktiv : java.util.List.of("mysql", "yaml")) {
            var ziel = "mysql".equals(aktiv) ? de.lightrixx.punish.storage.mysql.SpeicherTyp.YAML
                    : de.lightrixx.punish.storage.mysql.SpeicherTyp.MYSQL;
            org.mockito.Mockito.when(config.speicherTyp()).thenReturn(ziel);
            var stand = VelocityBefehle.diagnoseKontext(proxy, config, null, null, aktiv);
            assertEquals(aktiv, stand.speicherTyp());
            assertFalse(stand.speicherOk());
            assertTrue(stand.speicherDetail().contains("neu starten"));
        }
    }

    @Test
    void inlineNetzwerkWirdStrukturellUndWiederholbarErgaenzt() {
        String alt = """
            # 🎄
            netzwerk:
              bridge-secrets: {lobby: alt}
              direkt: {aktiv: false}
            eigene:
              bridge-secrets: {fremd: bleibt}
            """;
        var werte = Map.of("lobby", "alt", "survival", "neu");
        String text = VelocityKonfiguration.ersetzeBridgeSecrets(alt, werte);
        String erneut = VelocityKonfiguration.ersetzeBridgeSecrets(text, werte);
        assertEquals(text, erneut);
        Map<?, ?> daten = new org.yaml.snakeyaml.Yaml().load(erneut);
        assertEquals(werte, ((Map<?, ?>) daten.get("netzwerk")).get("bridge-secrets"));
        assertTrue(erneut.contains("bridge-secrets: {fremd: bleibt}"));
        assertTrue(erneut.contains("direkt: {aktiv: false}"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  \n", "speicher:\n  typ: ''\n", "speicher: {typ: irgendwas}\n",
            "speicher: {typ: yaml}\nvpn-schutz: {aktiv: true, modus: unbekannt}\n",
            "speicher: {typ: yaml}\nvpn-schutz: {aktiv: true, quellen: [https://example.test/vpn.txt]}\n",
            "speicher: {typ: yaml}\nvpn-schutz: {aktiv: true, freigaben: [kaputt]}\n"})
    void defekteHauptkonfigurationLaesstBisherigenStandAktiv(String text,
            @org.junit.jupiter.api.io.TempDir Path ordner) throws Exception {
        var config = new VelocityKonfiguration(org.mockito.Mockito.mock(
                com.velocitypowered.api.proxy.ProxyServer.class), ordner.toFile());
        config.sicherstellen();
        Path datei = ordner.resolve("config/general.yml");
        Files.writeString(datei, "speicher: {typ: yaml}\nbefehle: {ueberschreiben: false}\n");
        config.laden();
        assertFalse(config.befehleUeberschreiben());
        Files.writeString(datei, text);
        config.laden();
        assertFalse(config.letzterLadefehler().isBlank());
        assertFalse(config.befehleUeberschreiben());
        assertEquals(de.lightrixx.punish.storage.mysql.SpeicherTyp.YAML, config.speicherTyp());
    }

    @Test
    void setupUebernimmtNurGemeinsamGepruefteDateien(@org.junit.jupiter.api.io.TempDir Path ordner) throws Exception {
        var config = new VelocityKonfiguration(org.mockito.Mockito.mock(
                com.velocitypowered.api.proxy.ProxyServer.class), ordner.toFile());
        config.laden();
        config.speichereBrueckenSecrets(Map.of("lobby", "alt"));
        config.speichereBrueckenSecrets(Map.of("lobby", "alt", "survival", "neu"));
        var vorher = Files.readString(ordner.resolve("config/general.yml"));
        Files.writeString(ordner.resolve("config/screens.yml"), "unlesbar: [");
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> config.speichereBrueckenSecrets(Map.of("lobby", "Aenderung")));
        assertEquals(vorher, Files.readString(ordner.resolve("config/general.yml")));
        assertEquals(Map.of("lobby", "alt", "survival", "neu"), config.brueckenSecrets());
    }

    @Test
    void secretsMitSteuerzeichenBleibenBeimErsetzenErhalten() {
        String secret = "Zeile1\nZeile2\tmit\rQuote\"und\\Pfad";
        String neu = VelocityKonfiguration.ersetzeBridgeSecrets(
                "netzwerk:\n  bridge-secrets: {}\n", Map.of("lobby", secret));
        var wurzel = (Map<?, ?>) KonfigurationsDateien.safeYaml().load(neu);
        var netzwerk = (Map<?, ?>) wurzel.get("netzwerk");
        assertEquals(secret, ((Map<?, ?>) netzwerk.get("bridge-secrets")).get("lobby"));
    }

    @Test
    void fehlgeschlageneSecretSicherungErhaeltGeneralDatei(
            @org.junit.jupiter.api.io.TempDir Path ordner) throws Exception {
        Files.createDirectories(ordner.resolve("config"));
        String alt = "prefix: Eigen\nnetzwerk:\n  bridge-secrets: {lobby: alt}\n";
        var datei = Files.writeString(ordner.resolve("config/general.yml"), alt);
        var blocker = Files.createDirectories(ordner.resolve("config/general.yml.vor-config-update.bak"));
        Files.writeString(blocker.resolve("blockiert"), "Test");
        var config = new VelocityKonfiguration(org.mockito.Mockito.mock(
                com.velocitypowered.api.proxy.ProxyServer.class), ordner.toFile());

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> config.speichereBrueckenSecrets(Map.of("lobby", "neu")));
        assertEquals(alt, Files.readString(datei));
    }

    @ParameterizedTest
    @ValueSource(strings = {"general.yml", "messages.yml", "screens.yml", "broadcasts.yml", "gui.yml"})
    void configDateienErhaltenVorlagenKommentareUndBehaltenEigeneSchluessel(String name,
            @org.junit.jupiter.api.io.TempDir Path ordner) throws Exception {
        var dateien = new KonfigurationsDateien(ordner.toFile());
        Files.createDirectories(ordner.resolve("config"));
        var datei = ordner.resolve("config").resolve(name);
        String alt = "# Mein eigener Abschnitt\neigene-option: 'beibehalten'\n";
        Files.writeString(datei, alt);
        dateien.sicherstellen();
        String neu = Files.readString(datei);
        Map<String, Object> ergebnis = KonfigurationsDateien.safeYaml().load(neu);
        assertEquals("beibehalten", ergebnis.get("eigene-option"));
        assertTrue(neu.contains("# Mein eigener Abschnitt"));
        try (var in = getClass().getResourceAsStream("/config/" + name)) {
            String vorlage = new String(java.util.Objects.requireNonNull(in).readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
            Map<String, Object> standards = KonfigurationsDateien.safeYaml().load(vorlage);
            assertTrue(ergebnis.keySet().containsAll(standards.keySet()));
            assertTrue(neu.contains(vorlage.lines().filter(zeile -> zeile.startsWith("#")).findFirst().orElseThrow()));
        }
        assertEquals(alt, Files.readString(datei.resolveSibling(name + ".vor-config-update.bak")));
        var zeit = Files.getLastModifiedTime(datei);
        dateien.sicherstellen();
        assertEquals(neu, Files.readString(datei));
        assertEquals(zeit, Files.getLastModifiedTime(datei));
    }

    @Test
    void configAbgleichBehaeltWerteListenNullMehrzeilerUndStrafdaten(
            @org.junit.jupiter.api.io.TempDir Path ordner) throws Exception {
        Files.createDirectories(ordner.resolve("config"));
        String alt = """
                prefix: '<blue>Mein Netzwerk'
                vpn-schutz:
                  aktiv: false
                  team-meldungen: false
                  quellen: []
                  freigaben: ['203.0.113.7/32']
                netzwerk:
                  tunnel-secret: ''
                  bridge-secrets: {lobby: 'lokaler-wert'}
                eigene-option:
                  leer: null
                  zahl: 0
                  text: |
                    Erste Zeile mit Umlauten: Äöß
                    Zweite Zeile
                """.replace("\n", "\r\n");
        var datei = Files.writeString(ordner.resolve("config/general.yml"), alt);
        var strafen = Files.writeString(ordner.resolve("bans.yml"), "bestand: beibehalten\n");
        var config = new VelocityKonfiguration(org.mockito.Mockito.mock(
                com.velocitypowered.api.proxy.ProxyServer.class), ordner.toFile());
        config.laden();
        assertFalse(config.vpnSchutzAktiv());
        assertFalse(config.vpnSchutzTeamMeldungen());
        assertEquals(java.util.List.of(), config.vpnSchutzQuellen());
        assertEquals(java.util.List.of("203.0.113.7/32"), config.vpnSchutzFreigaben());
        String neu = Files.readString(datei);
        assertTrue(neu.contains("# Jeder vom VPN-Schutz abgelehnte Login wird geloggt"));
        assertTrue(neu.contains("\r\n"));
        var werte = (Map<?, ?>) KonfigurationsDateien.safeYaml().load(neu);
        var eigene = (Map<?, ?>) werte.get("eigene-option");
        assertTrue(eigene.containsKey("leer"));
        assertNull(eigene.get("leer"));
        assertEquals(0, eigene.get("zahl"));
        assertEquals("Erste Zeile mit Umlauten: Äöß\nZweite Zeile\n", eigene.get("text"));
        assertEquals("lokaler-wert", ((Map<?, ?>) ((Map<?, ?>) werte.get("netzwerk")).get("bridge-secrets")).get("lobby"));
        assertEquals("bestand: beibehalten\n", Files.readString(strafen));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "vpn-schutz: [", "- liste", "prefix: eins\nprefix: zwei\n"})
    void defekteConfigsWerdenNichtUeberschrieben(String inhalt,
            @org.junit.jupiter.api.io.TempDir Path ordner) throws Exception {
        Files.createDirectories(ordner.resolve("config"));
        var datei = Files.writeString(ordner.resolve("config/general.yml"), inhalt);
        new KonfigurationsDateien(ordner.toFile()).sicherstellen();
        assertEquals(inhalt, Files.readString(datei));
        assertFalse(Files.exists(ordner.resolve("config/general.yml.vor-config-update.bak")));
    }

    @Test
    void befehlsUeberschreibungIstStandardmaessigAktivUndAbschaltbar(
            @org.junit.jupiter.api.io.TempDir java.io.File ordner) throws Exception {
        var config = new VelocityKonfiguration(org.mockito.Mockito.mock(
                com.velocitypowered.api.proxy.ProxyServer.class), ordner);
        config.sicherstellen();
        var datei = ordner.toPath().resolve("config/general.yml");
        java.nio.file.Files.writeString(datei, "prefix: '<red>Punish'\n");
        config.laden();
        assertTrue(config.befehleUeberschreiben());

        java.nio.file.Files.writeString(datei, "befehle:\n  ueberschreiben: false\n");
        config.laden();
        assertFalse(config.befehleUeberschreiben());

        java.nio.file.Files.writeString(datei, "befehle:\n  ueberschreiben: true\n");
        config.laden();
        assertTrue(config.befehleUeberschreiben());
    }

    @Test
    void ersetztLeerenBlockUndBehaeltKommentar() {
        String alt = """
            netzwerk:
              server-name: ""
              bridge-secrets: {}

            # --- Zeit
            anzeige-zone: UTC
            """;

        String neu = VelocityKonfiguration.ersetzeBridgeSecrets(alt, Map.of("lobby", "abc"));

        assertTrue(neu.contains("  bridge-secrets:\n    \"lobby\": \"abc\"\n\n# --- Zeit"),
                "Block muss ersetzt und der Kommentar erhalten bleiben: " + neu);
        assertTrue(neu.contains("anzeige-zone: UTC"));
    }

    @Test
    void ersetztVorhandeneEintraegeUndErhaeltCrlf() {
        String alt = "netzwerk:\r\n"
                + "  bridge-secrets:\r\n"
                + "    \"lobby\": \"alt\"\r\n"
                + "\r\n"
                + "# --- Zeit\r\n";
        Map<String, String> neu = new LinkedHashMap<>();
        neu.put("lobby", "neu");
        neu.put("survival", "zwei");

        String text = VelocityKonfiguration.ersetzeBridgeSecrets(alt, neu);

        assertTrue(text.contains("  bridge-secrets:\r\n"), text);
        assertTrue(text.contains("    \"lobby\": \"neu\"\r\n"), text);
        assertTrue(text.contains("    \"survival\": \"zwei\"\r\n"), text);
        assertTrue(text.contains("\r\n# --- Zeit\r\n"), text);
        assertFalse(text.contains("\"lobby\": \"alt\""), text);
    }

    @Test
    void leereMapSchreibtInlineBlock() {
        String neu = VelocityKonfiguration.ersetzeBridgeSecrets(
                "netzwerk:\n  bridge-secrets: {}\n# x\n", Map.of());

        assertTrue(neu.contains("  bridge-secrets: {}\n# x\n"), neu);
    }
    @Test
    void bestehendeKonfigurationErhaeltHinweiseZumAutomatischenUpdate(
            @org.junit.jupiter.api.io.TempDir java.io.File ordner) throws Exception {
        var config = new VelocityKonfiguration(org.mockito.Mockito.mock(
                com.velocitypowered.api.proxy.ProxyServer.class), ordner);
        config.sicherstellen();
        java.nio.file.Files.writeString(ordner.toPath().resolve("config/messages.yml"),
                """
                messages:
                  update-erfolgreich-neustart: 'Nur neustarten'
                  update-bereitgestellt: 'JARs manuell austauschen'
                """);
        config.laden();
        org.junit.jupiter.api.Assertions.assertEquals("Nur neustarten", config.nachricht(
                de.lightrixx.punish.core.MessageKeys.UPDATE_ERFOLGREICH_NEUSTART));
        String hinweis = config.nachricht(de.lightrixx.punish.core.MessageKeys.UPDATE_INSTALLATION_VORGEMERKT);
        assertTrue(hinweis.contains("automatisch"));
        assertTrue(hinweis.contains("status"));
        String einrichtung = config.nachricht(de.lightrixx.punish.core.MessageKeys.UPDATE_START_HOOK_FEHLT);
        assertTrue(einrichtung.contains("noch nicht aktiv"));
        assertTrue(einrichtung.contains("sh plugins/update-pending/apply-update.sh"));
    }
}
