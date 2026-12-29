package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerInfo;
import de.lightrixx.punish.net.Protokoll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

class TextVerteilungTest {
    @Test
    void discordWebhookBleibtAufDemProxyUndBeobachtungswertWirdVerteilt() {
        String roh = """
            discord:
              aktiv: true
              webhook-url: 'nur-ein-testwert'
            chatfilter:
              beobachten: true
            """;
        String bereinigt = new String(TextVerteilung.bereinigeGeneral(
                roh.getBytes(java.nio.charset.StandardCharsets.UTF_8)).orElseThrow(), java.nio.charset.StandardCharsets.UTF_8);
        assertFalse(bereinigt.contains("discord"));
        assertFalse(bereinigt.contains("nur-ein-testwert"));
        assertTrue(bereinigt.contains("beobachten: true"));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"", "nur Text", "- liste", "netzwerk:\n  - bridge-secrets: {}\n"})
    void generalOhneMappingWirdNichtVerteilt(String yaml) {
        assertTrue(TextVerteilung.bereinigeGeneral(yaml.getBytes(StandardCharsets.UTF_8)).isEmpty());
    }

    @Test
    void fehlendeDateiBeimReloadBehaeltDasLetzteVollstaendigePaket() throws Exception {
        verteilung.laden();
        assertTrue(verteilung.aktiv());
        String vorher = verteilung.paketHash();
        Files.delete(datenOrdner.toPath().resolve("config/messages.yml"));

        verteilung.laden();

        assertTrue(verteilung.aktiv());
        assertEquals(vorher, verteilung.paketHash());
    }

    @TempDir
    File datenOrdner;

    private ProxyServer proxy;
    private List<byte[]> gesendet;
    private final CountDownLatch fertig = new CountDownLatch(1);
    private TextVerteilung verteilung;

    @AfterEach
    void schliessen() {
        if (verteilung != null) {
            verteilung.schliessen();
        }
    }

    @BeforeEach
    void aufsetzen() throws Exception {
        proxy = Mockito.mock(ProxyServer.class);
        gesendet = new java.util.concurrent.CopyOnWriteArrayList<>();
        File config = new File(datenOrdner, "config");
        Files.createDirectories(config.toPath());
        Files.writeString(new File(config, "general.yml").toPath(),
                """
                prefix: "x"
                netzwerk:
                  server-name: "lobby"
                  server-liste: []
                  tunnel-secret: "NetzwerkGeheimnis123!"
                  bridge-secrets:
                    lobby: "LobbyGeheimnis123!"
                speicher:
                  typ: "mysql"
                  mysql:
                    passwort: "geheim"
                """,
                StandardCharsets.UTF_8);
        for (String name : List.of("messages.yml", "screens.yml", "broadcasts.yml")) {
            Files.writeString(new File(config, name).toPath(), "a: b\n", StandardCharsets.UTF_8);
        }
        File chatfilter = new File(datenOrdner, "chatfilter");
        Files.createDirectories(chatfilter.toPath());
        Files.writeString(new File(chatfilter, "wortliste.txt").toPath(), "# kopf\nwortA\n",
                StandardCharsets.UTF_8);
        verteilung = new TextVerteilung(proxy, LoggerFactory.getLogger("test"),
                datenOrdner, (ziel, paket) -> {
                    gesendet.add(paket);
                    if (Protokoll.paket(paket).typ() == Protokoll.TEXT_FERTIG) {
                        fertig.countDown();
                    }
                });
    }

    @Test
    void laden_bereinigtGeheimnisse() throws Exception {
        verteilung.laden();
        assertTrue(verteilung.aktiv());
        String hash1 = verteilung.paketHash();
        verteilung.laden();
        assertEquals(hash1, verteilung.paketHash());

        RegisteredServer server = Mockito.mock(RegisteredServer.class);
        when(server.getServerInfo()).thenReturn(
                new ServerInfo("lobby", new InetSocketAddress("127.0.0.1", 25566)));
        verteilung.standEmpfangen(server, "");
        assertTrue(fertig.await(5, TimeUnit.SECONDS), "Text-Sync muss das vollständige Paket senden");
        StringBuilder general = new StringBuilder();
        for (byte[] paket : gesendet) {
            var rahmen = Protokoll.paket(paket);
            if (rahmen.typ() != Protokoll.TEXT_BLOCK) {
                continue;
            }
            var block = Protokoll.leseTextBlock(rahmen.nutzdaten());
            if ("general.yml".equals(block.dateiname())) {
                general.append(new String(block.daten(), StandardCharsets.UTF_8));
            }
        }
        assertFalse(general.isEmpty(), "general.yml muss im Text-Sync enthalten sein");
        String inhalt = general.toString();
        assertFalse(inhalt.contains("NetzwerkGeheimnis123!"),
                "tunnel-secret darf nicht an Bridges verteilt werden: " + inhalt);
        assertFalse(inhalt.contains("LobbyGeheimnis123!"),
                "bridge-secrets dürfen nicht an Bridges verteilt werden: " + inhalt);
        assertFalse(inhalt.contains("tunnel-secret"), "Schlüssel darf nicht im Paket stehen");
        assertFalse(inhalt.contains("bridge-secrets"), "Schlüssel darf nicht im Paket stehen");
    }

    @Test
    void woerterIgnoriertKommentare() {
        assertEquals(List.of("worta"), verteilung.woerter());
    }

    @Test
    void gleichzeitigesEntfernenBehaeltJedeAenderung() throws Exception {
        // Unterschiedliche Buchstaben verhindern Kollisionen durch die Leetspeak-Normalisierung.
        var woerter = java.util.stream.IntStream.range(0, 24)
                .mapToObj(i -> "wort" + (char) ('a' + i)).toList();
        Path wortliste = new File(new File(datenOrdner, "chatfilter"), "wortliste.txt").toPath();
        Files.writeString(wortliste, "# Eigener Kommentar\n" + String.join("\n", woerter) + "\n", StandardCharsets.UTF_8);
        var bereit = new java.util.concurrent.CountDownLatch(8);
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(8)) {
            var auftraege = new java.util.ArrayList<java.util.concurrent.Future<TextVerteilung.WortAenderung>>();
            for (String wort : woerter) {
                auftraege.add(pool.submit(() -> {
                    bereit.countDown();
                    assertTrue(start.await(5, java.util.concurrent.TimeUnit.SECONDS));
                    return verteilung.bearbeiteWort(wort, false);
                }));
            }
            assertTrue(bereit.await(5, java.util.concurrent.TimeUnit.SECONDS));
            start.countDown();
            for (var auftrag : auftraege) {
                var ergebnis = auftrag.get(10, java.util.concurrent.TimeUnit.SECONDS);
                assertEquals(TextVerteilung.WortStatus.GESPEICHERT, ergebnis.status());
                assertEquals(1, ergebnis.anzahl());
            }
        }

        assertTrue(verteilung.woerter().isEmpty(), "Keine erfolgreich entfernte Zeile darf wieder erscheinen.");
        assertTrue(Files.readString(wortliste).contains("# Eigener Kommentar"));
    }

    @Test
    void wortEntfernenSchreibtListeNeu() throws Exception {
        File wortliste = new File(new File(datenOrdner, "chatfilter"), "wortliste.txt");
        Files.writeString(wortliste.toPath(), "# kopf\nwortA\nwortB\n", StandardCharsets.UTF_8);
        assertTrue(verteilung.wortEntfernen("worta"));
        assertEquals(List.of("wortb"), verteilung.woerter());
        String inhalt = Files.readString(wortliste.toPath(), StandardCharsets.UTF_8);
        assertTrue(inhalt.contains("wortB"), "Nicht betroffene Zeile bleibt unverändert");
        assertTrue(inhalt.contains("# kopf"), "Kommentar/Header muss erhalten bleiben");
        assertFalse(verteilung.wortEntfernen("worta"), "zweites Entfernen muss false liefern");
    }

    @Test
    void bereinigeGeneral_entferntSpeicherUndServername() {
        String roh = """
            prefix: "x"
            netzwerk:
              server-name: "lobby"
              server-liste: []
            speicher:
              typ: "mysql"
              mysql:
                passwort: "geheim"
            """;
        String bereinigt = new String(TextVerteilung.bereinigeGeneral(
                roh.getBytes(StandardCharsets.UTF_8)).orElseThrow(), StandardCharsets.UTF_8);
        assertFalse(bereinigt.contains("geheim"));
        assertFalse(bereinigt.contains("speicher"));
        assertFalse(bereinigt.contains("lobby"));
        assertTrue(bereinigt.contains("server-liste"));
        assertTrue(bereinigt.contains("prefix"));
    }

    @Test
    void bereinigeGeneral_entferntTunnelSecretUndBridgeSecrets() {
        String roh = """
            prefix: "x"
            netzwerk:
              server-name: "lobby"
              tunnel-secret: "NetzwerkGeheimnis123!"
              bridge-secrets:
                lobby: "LobbyGeheimnis123!"
                survival: "SurvivalGeheimnis123!"
              server-liste: []
            """;
        String bereinigt = new String(TextVerteilung.bereinigeGeneral(
                roh.getBytes(StandardCharsets.UTF_8)).orElseThrow(), StandardCharsets.UTF_8);
        assertFalse(bereinigt.contains("NetzwerkGeheimnis123!"));
        assertFalse(bereinigt.contains("LobbyGeheimnis123!"));
        assertFalse(bereinigt.contains("SurvivalGeheimnis123!"));
        assertFalse(bereinigt.contains("tunnel-secret"));
        assertFalse(bereinigt.contains("bridge-secrets"));
        assertTrue(bereinigt.contains("server-liste"));
    }

    @Test
    void wortHinzufuegen_verteiltAnAlle() throws Exception {
        when(proxy.getAllServers()).thenReturn(List.of());
        verteilung.laden();
        String vorher = verteilung.paketHash();
        assertTrue(verteilung.wortHinzufuegen("NeuWort"));
        assertNotEquals(vorher, verteilung.paketHash());
        String inhalt = Files.readString(
                new File(new File(datenOrdner, "chatfilter"), "wortliste.txt").toPath(),
                StandardCharsets.UTF_8);
        assertTrue(inhalt.contains("neuwort") || inhalt.contains("NeuWort"));
        assertFalse(verteilung.wortHinzufuegen("  "));
        assertFalse(verteilung.wortHinzufuegen("a"));
    }

    @Test
    void kanonischeWortlisteVerhindertDuplikateUndEntferntAlleVarianten() throws Exception {
        Path datei = datenOrdner.toPath().resolve("chatfilter/wortliste.txt");
        String vorher = "# gratis coins bleibt als Kommentar\ngratis-coins\nGrátis coins\nanderes\n";
        Files.writeString(datei, vorher);
        verteilung.laden();

        assertTrue(verteilung.wortHinzufuegen("gratis coins"));
        assertEquals(vorher, Files.readString(datei));
        assertEquals(List.of("gratis coins", "anderes"), verteilung.woerter());
        assertTrue(verteilung.wortEntfernen("GRÁTIS-COINS"));
        assertEquals("# gratis coins bleibt als Kommentar\nanderes\n", Files.readString(datei));
        assertTrue(new de.lightrixx.punish.chatfilter.WortlistenFilter(verteilung.woerter())
                .ersterTreffer("Angebot: gratis-coins").isEmpty());
    }

    @Test
    void uebergrosseWortlisteWirdNichtGeschrieben() throws Exception {
        Path datei = datenOrdner.toPath().resolve("chatfilter/wortliste.txt");
        int limit = Protokoll.MAX_TEXT_DATEI_BYTES;
        Files.writeString(datei, "#" + "x".repeat(limit - 8) + "\n");
        verteilung.laden();
        assertTrue(verteilung.wortHinzufuegen("worta"));
        assertEquals(limit, Files.size(datei));
        String hash = verteilung.paketHash();

        assertFalse(verteilung.wortHinzufuegen("wortb"));
        assertEquals(limit, Files.size(datei));
        assertEquals(hash, verteilung.paketHash());
        assertEquals(List.of("worta"), verteilung.woerter());
    }

    @Test
    void wortDoppelt_wirdNichtDupliziert() throws Exception {
        when(proxy.getAllServers()).thenReturn(List.of());
        verteilung.laden();
        assertTrue(verteilung.wortHinzufuegen("WortA"));
        String inhalt = Files.readString(
                new File(new File(datenOrdner, "chatfilter"), "wortliste.txt").toPath(),
                StandardCharsets.UTF_8);
        long anzahl = inhalt.lines()
                .filter(linie -> linie.trim().equalsIgnoreCase("wortA"))
                .count();
        assertEquals(1L, anzahl);
    }

    @Test
    void laden_seededGuiYmlUndBleibtAktiv() throws Exception {
        File gui = new File(new File(datenOrdner, "config"), "gui.yml");
        assertFalse(gui.isFile());
        verteilung.laden();
        assertTrue(verteilung.aktiv());
        assertTrue(gui.isFile(), "gui.yml muss aus dem Jar-Default angelegt werden");
        String inhalt = Files.readString(gui.toPath(), StandardCharsets.UTF_8);
        assertTrue(inhalt.contains("titel"), "gui.yml muss einen Titel enthalten");
    }

    @Test
    void standGleich_keinVersand() throws Exception {
        RegisteredServer server = Mockito.mock(RegisteredServer.class);
        when(server.getServerInfo()).thenReturn(
                new ServerInfo("lobby", new InetSocketAddress("127.0.0.1", 25566)));
        verteilung.laden();
        verteilung.standEmpfangen(server, verteilung.paketHash());
        assertFalse(fertig.await(300, TimeUnit.MILLISECONDS));
        assertTrue(gesendet.isEmpty());
    }

    @Test
    void standAbweichend_sendetPaket() throws Exception {
        RegisteredServer server = Mockito.mock(RegisteredServer.class);
        when(server.getServerInfo()).thenReturn(
                new ServerInfo("lobby", new InetSocketAddress("127.0.0.1", 25566)));
        verteilung.laden();
        verteilung.standEmpfangen(server, "");
        assertTrue(fertig.await(5, TimeUnit.SECONDS));
    }
}
