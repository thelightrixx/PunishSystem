package de.lightrixx.punish.bridge;

import de.lightrixx.punish.bridge.chatfilter.ChatfilterKonfiguration;
import de.lightrixx.punish.net.Protokoll;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

class TextEmpfaengerTest {

    @TempDir
    File datenOrdner;

    private JavaPlugin plugin;
    private ChatfilterKonfiguration cfConfig;
    private TextEmpfaenger empfaenger;
    private final AtomicReference<Boolean> quittung = new AtomicReference<>();
    private final AtomicReference<String> quittungsHash = new AtomicReference<>();
    private final AtomicBoolean neuGeladen = new AtomicBoolean(false);

    @BeforeEach
    void aufsetzen() {
        plugin = Mockito.mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(datenOrdner);
        cfConfig = new ChatfilterKonfiguration(plugin);
        empfaenger = new TextEmpfaenger(plugin, cfConfig, new TextEmpfaenger.Rueckmeldung() {
            @Override
            public void quittung(String paketHash, boolean erfolg) {
                quittungsHash.set(paketHash);
                quittung.set(erfolg);
            }

            @Override
            public void neuLaden() {
                neuGeladen.set(true);
            }
        });
    }

    private static String sha256(byte[] daten) throws Exception {
        var digest = java.security.MessageDigest.getInstance("SHA-256");
        return java.util.HexFormat.of().formatHex(digest.digest(daten));
    }

    private Map<String, byte[]> sendeRunde(Map<String, byte[]> dateien) throws Exception {
        for (var eintrag : dateien.entrySet()) {
            String name = eintrag.getKey();
            byte[] daten = eintrag.getValue();
            empfaenger.empfangeMeta(new Protokoll.TextMeta(name, daten.length, sha256(daten), 8192, 1));
            empfaenger.empfangeBlock(new Protokoll.TextBlock(name, 0, daten));
        }
        return dateien;
    }

    @Test
    void runde_wirdUebernommenUndAngewendet() throws Exception {
        Map<String, byte[]> dateien = new LinkedHashMap<>();
        dateien.put("general.yml", "prefix: neu\n".getBytes(StandardCharsets.UTF_8));
        dateien.put("messages.yml", "messages:\n  a: b\n".getBytes(StandardCharsets.UTF_8));
        dateien.put("screens.yml", "screens:\n  a: b\n".getBytes(StandardCharsets.UTF_8));
        dateien.put("broadcasts.yml", "broadcasts:\n  a: b\n".getBytes(StandardCharsets.UTF_8));
        dateien.put("gui.yml", "gui: {}\n".getBytes(StandardCharsets.UTF_8));
        dateien.put("wortliste.txt", "boesewort\n".getBytes(StandardCharsets.UTF_8));
        sendeRunde(dateien);
        empfaenger.empfangeFertig(new Protokoll.TextFertig(Protokoll.textPaketHash(dateien)));
        assertEquals(Boolean.TRUE, quittung.get());
        assertTrue(neuGeladen.get());
        assertEquals(Protokoll.textPaketHash(dateien), empfaenger.paketHash());
        for (String name : new String[]{"general.yml", "messages.yml", "screens.yml", "broadcasts.yml", "gui.yml"}) {
            File cache = new File(new File(datenOrdner, "config-sync"), name);
            assertTrue(cache.isFile(), name);
            assertArrayEquals(dateien.get(name), Files.readAllBytes(cache.toPath()));
        }
        File wortliste = new File(new File(datenOrdner, "chatfilter"), "wortliste.txt");
        assertTrue(wortliste.isFile());
        assertArrayEquals(dateien.get("wortliste.txt"), Files.readAllBytes(wortliste.toPath()));
    }

    @Test
    void fehlerAmZweitenZielLaesstErsteDateiUnveraendert() throws Exception {
        var cache = Files.createDirectories(datenOrdner.toPath().resolve("config-sync"));
        var erste = cache.resolve("general.yml");
        Files.writeString(erste, "prefix: alt\n");
        var blockiert = Files.createDirectory(cache.resolve("messages.yml"));
        Files.writeString(blockiert.resolve("erhalten"), "lokal");
        Map<String, byte[]> dateien = new LinkedHashMap<>();
        dateien.put("general.yml", "prefix: neu\n".getBytes(StandardCharsets.UTF_8));
        dateien.put("messages.yml", "messages: {}\n".getBytes(StandardCharsets.UTF_8));
        for (String name : new String[]{"screens.yml", "broadcasts.yml", "gui.yml"}) {
            dateien.put(name, "inhalt: {}\n".getBytes(StandardCharsets.UTF_8));
        }
        dateien.put("wortliste.txt", "wort\n".getBytes(StandardCharsets.UTF_8));

        sendeRunde(dateien);
        empfaenger.empfangeFertig(new Protokoll.TextFertig(Protokoll.textPaketHash(dateien)));

        assertEquals(Boolean.FALSE, quittung.get());
        assertFalse(neuGeladen.get());
        assertEquals("prefix: alt\n", Files.readString(erste));
        assertEquals("lokal", Files.readString(blockiert.resolve("erhalten")));
    }

    @Test
    void falscherPaketHash_wirdVerworfen() throws Exception {
        Map<String, byte[]> dateien = new LinkedHashMap<>();
        dateien.put("messages.yml", "messages:\n  a: b\n".getBytes(StandardCharsets.UTF_8));
        for (String name : Protokoll.TEXT_DATEINAMEN) {
            dateien.putIfAbsent(name, "inhalt: {}\n".getBytes(StandardCharsets.UTF_8));
        }
        sendeRunde(dateien);
        empfaenger.empfangeFertig(new Protokoll.TextFertig("0".repeat(64)));
        assertEquals(Boolean.FALSE, quittung.get());
        assertFalse(neuGeladen.get());
        assertFalse(new File(new File(datenOrdner, "config-sync"), "messages.yml").exists());
    }

    @Test
    void overlay_proxyGewinntServernameBleibtLokal() throws Exception {
        File config = new File(datenOrdner, "config");
        config.mkdirs();
        Files.writeString(new File(config, "general.yml").toPath(),
                "prefix: \"lokal\"\nnetzwerk:\n  server-name: \"lobby\"\n"
                        + "backend-update:\n  auto-download: false\n  github-repository: lokal/updates\n  intervall-minuten: 17\n",
                StandardCharsets.UTF_8);
        for (String name : new String[]{"messages.yml", "screens.yml", "broadcasts.yml", "gui.yml"}) {
            Files.writeString(new File(config, name).toPath(), "x: 1\n", StandardCharsets.UTF_8);
        }
        File sync = new File(datenOrdner, "config-sync");
        sync.mkdirs();
        Files.writeString(new File(sync, "general.yml").toPath(),
                "prefix: \"proxy\"\nnetzwerk:\n  server-liste: []\n"
                        + "backend-update:\n  auto-download: true\n  github-repository: proxy/fremd\n  intervall-minuten: 1\n",
                StandardCharsets.UTF_8);
        BridgeKonfiguration konfiguration = new BridgeKonfiguration(plugin);
        konfiguration.laden();
        assertEquals("proxy", konfiguration.praefix());
        assertEquals("lobby", konfiguration.serverName());
        assertFalse(konfiguration.backendUpdateAktiv());
        assertEquals("lokal/updates", konfiguration.backendUpdateRepository());
        assertEquals(17L, konfiguration.backendUpdateIntervallMinuten());
    }
}
