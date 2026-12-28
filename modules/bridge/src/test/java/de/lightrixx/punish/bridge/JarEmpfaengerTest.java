package de.lightrixx.punish.bridge;

import de.lightrixx.punish.net.Protokoll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JarEmpfaengerTest {

    @TempDir
    File ordner;

    private JarEmpfaenger empfaenger;
    private final List<Protokoll.UpdateQuittung> quittungen = new ArrayList<>();

    @BeforeEach
    void aufsetzen() {
        empfaenger = new JarEmpfaenger(ordner, new JarEmpfaenger.Rueckmeldung() {
            @Override
            public void quittung(String variante, String version, boolean erfolg) {
                quittungen.add(new Protokoll.UpdateQuittung(variante, version, erfolg));
            }

            @Override
            public void standMelden() {
            }
        });
    }

    @Test
    void empfangsWhitelistVerwirftPfadFremdeNamen() {
        assertTrue(JarEmpfaenger.istEmpfangsZulaessig("bridge", "4.0-RC+011126-1853"));
        assertTrue(JarEmpfaenger.istEmpfangsZulaessig("Bridge-1.21", "1.0.0_beides"));
        assertTrue(JarEmpfaenger.istEmpfangsZulaessig(null, null));
        assertFalse(JarEmpfaenger.istEmpfangsZulaessig("bridge", "../../boese"));
        assertFalse(JarEmpfaenger.istEmpfangsZulaessig("boese!", "1.0"));
        assertFalse(JarEmpfaenger.istEmpfangsZulaessig("bridge", "a".repeat(65)));
    }

    @Test
    void dateinameFuerErzeugtNurWhitelistZeichen() {
        String name = JarEmpfaenger.dateinameFuer("bridge", "4.0-RC+011126-1853");
        assertEquals("PunishSystem-4.0-RC+011126-1853-bridge.jar", name);
        assertTrue(name.matches("[A-Za-z0-9._+-]+\\.jar"));
    }

    @Test
    void kompletterUpdateTransferLegtDateiImOrdnerAb() throws Exception {
        byte[] inhalt = BridgeUpdaterTest.daten("4.0-RC+011126-1853", "bridge");
        String sha = sha256(inhalt);
        int chunk = 30000;
        int anzahl = 1;
        empfaenger.empfangeMeta(new Protokoll.UpdateMeta("bridge", "4.0-RC+011126-1853",
                inhalt.length, sha, chunk, anzahl));
        empfaenger.empfangeBlock(new Protokoll.UpdateBlock("bridge", 0, inhalt));
        empfaenger.empfangeFertig(new Protokoll.UpdateFertig("bridge", "4.0-RC+011126-1853", sha, inhalt.length));

        File ziel = new File(ordner, "PunishSystem-4.0-RC+011126-1853-bridge.jar");
        assertTrue(ziel.isFile());
        assertArrayEquals(inhalt, java.nio.file.Files.readAllBytes(ziel.toPath()),
                "Das geschriebene Jar muss bytegleich zum gesendeten Inhalt sein");
        assertEquals(0, teile(),
                "Nach dem Abschluss darf keine .part-Datei zurückbleiben");
        assertEquals(1, quittungen.size());
        assertTrue(quittungen.get(0).erfolg());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"bridge", "bridge-1.21"})
    void installiertesJarBleibtBisZumNeustartUnberuehrt(String variante) throws Exception {
        var plugins = java.nio.file.Files.createDirectories(ordner.toPath().resolve("plugins"));
        String dateiname = "PunishSystem-v4.1.1-(" + variante + ").jar";
        var installiert = plugins.resolve(dateiname);
        byte[] original = "laufende-version".getBytes(StandardCharsets.UTF_8);
        java.nio.file.Files.write(installiert, original);
        var updates = plugins.resolve("eigener-update-ordner");
        var empfang = new JarEmpfaenger(updates.toFile(), dateiname, new JarEmpfaenger.Rueckmeldung() {
            @Override
            public void quittung(String v, String version, boolean erfolg) {
                quittungen.add(new Protokoll.UpdateQuittung(v, version, erfolg));
            }

            @Override
            public void standMelden() {
            }
        });
        for (String version : List.of("v4.2.0", "v4.3.0")) {
            byte[] inhalt = BridgeUpdaterTest.daten(version, variante);
            String hash = sha256(inhalt);
            empfang.empfangeMeta(new Protokoll.UpdateMeta(variante, version, inhalt.length, hash, 30000, 1));
            empfang.empfangeBlock(new Protokoll.UpdateBlock(variante, 0, inhalt));
            empfang.empfangeFertig(new Protokoll.UpdateFertig(variante, version, hash, inhalt.length));

            assertArrayEquals(original, java.nio.file.Files.readAllBytes(installiert));
            assertArrayEquals(inhalt, java.nio.file.Files.readAllBytes(updates.resolve(dateiname)));
            assertTrue(quittungen.getLast().erfolg());
            try (var dateien = java.nio.file.Files.list(updates)) {
                assertEquals(1, dateien.filter(java.nio.file.Files::isRegularFile).count(), "Mehrere Updates dürfen keine doppelten JARs erzeugen.");
            }
        }
    }

    @Test
    void transferLaesstKeinePartDateiAuseinanderHaengen() throws Exception {
        byte[] inhalt = BridgeUpdaterTest.daten("v4.0.0", "bridge");
        String sha = sha256(inhalt);
        Protokoll.UpdateMeta meta = new Protokoll.UpdateMeta("bridge", "v4.0.0", inhalt.length,
                sha, 30000, 1);
        empfaenger.empfangeMeta(meta);
        empfaenger.empfangeBlock(new Protokoll.UpdateBlock("bridge", 0, inhalt));

        assertEquals(1, teile());

        empfaenger.empfangeFertig(new Protokoll.UpdateFertig("bridge", "v4.0.0", sha, inhalt.length));
        File ziel = new File(ordner, "PunishSystem-v4.0.0-bridge.jar");
        assertTrue(ziel.isFile());
        assertArrayEquals(inhalt, java.nio.file.Files.readAllBytes(ziel.toPath()));
        assertEquals(0, teile());
        assertEquals(1, quittungen.size());
        assertTrue(quittungen.get(0).erfolg());
    }

    private long teile() throws Exception {
        var staging = ordner.toPath().resolve(".punishsystem");
        if (!Files.exists(staging)) {
            return 0;
        }
        try (var dateien = Files.list(staging)) {
            return dateien.filter(p -> p.toString().endsWith(".part")).count();
        }
    }

    private static String sha256(byte[] daten) throws Exception {
        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(daten));
    }

    @Test
    void vollstaendigeUngepruefteJarBleibtAusserhalbDerPaperUpdateSuche() throws Exception {
        var puffer = new java.io.ByteArrayOutputStream();
        try (var jar = new java.util.jar.JarOutputStream(puffer)) {
            jar.putNextEntry(new java.util.jar.JarEntry("plugin.yml"));
            jar.write("name: PunishSystemBridge\nversion: v4.5.3\nmain: Beispiel\n"
                    .getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
        byte[] daten = puffer.toByteArray();
        String hash = sha256(daten);
        empfaenger.empfangeMeta(new Protokoll.UpdateMeta("bridge-1.21", "v4.5.3", daten.length, hash, 4096, 1));
        empfaenger.empfangeBlock(new Protokoll.UpdateBlock("bridge-1.21", 0, daten));
        try (var dateien = java.nio.file.Files.list(ordner.toPath())) {
            assertTrue(dateien.noneMatch(java.nio.file.Files::isRegularFile),
                    "Paper 1.21 darf vor dem geprüften Transferabschluss keine Update-Datei finden.");
        }
        assertTrue(quittungen.isEmpty());
        empfaenger.empfangeFertig(new Protokoll.UpdateFertig("bridge-1.21", "v4.5.3", hash, daten.length));
        assertFalse(quittungen.getLast().erfolg(), "Eine fremde Hauptklasse darf trotz passendem Hash nicht starten.");
        assertFalse(Files.exists(ordner.toPath().resolve(JarEmpfaenger.dateinameFuer("bridge-1.21", "v4.5.3"))));
        assertEquals(0, teile());
    }

    @Test
    void falschePlattformWirdVorDemSchreibenAbgewiesen() throws Exception {
        var empfang = new JarEmpfaenger(ordner, "installiert.jar", "bridge-1.21", new JarEmpfaenger.Rueckmeldung() {
            @Override
            public void quittung(String v, String version, boolean erfolg) {
                quittungen.add(new Protokoll.UpdateQuittung(v, version, erfolg));
            }

            @Override
            public void standMelden() {
            }
        });
        byte[] daten = {1, 2, 3};
        empfang.empfangeMeta(new Protokoll.UpdateMeta("bridge", "v4.5.3", daten.length, sha256(daten), 4096, 1));
        empfang.empfangeBlock(new Protokoll.UpdateBlock("bridge", 0, daten));
        assertFalse(new File(ordner, "installiert.jar").exists());
        assertEquals(List.of(new Protokoll.UpdateQuittung("bridge", "v4.5.3", false)), quittungen);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"hash", "luecke", "doppelt", "abbruch", "version", "ziel"})
    void ungueltigerTransferErhaeltBereitsBereitgestellteJar(String fehler) throws Exception {
        byte[] alt = BridgeUpdaterTest.daten("v4.0.0", "bridge");
        String version = "4.1.0";
        byte[] neu = BridgeUpdaterTest.daten(version, "bridge");
        int block = (neu.length + 1) / 2;
        String hash = sha256(neu);
        var ziel = ordner.toPath().resolve(JarEmpfaenger.dateinameFuer("bridge", version));
        if ("ziel".equals(fehler)) {
            java.nio.file.Files.createDirectories(ziel);
            java.nio.file.Files.write(ziel.resolve("vorher"), alt);
        } else {
            java.nio.file.Files.write(ziel, alt);
        }
        empfaenger.empfangeMeta(new Protokoll.UpdateMeta("bridge", version, neu.length, hash, block, 2));
        byte[] erster = java.util.Arrays.copyOfRange(neu, 0, block);
        if ("hash".equals(fehler)) {
            erster[0] ^= 1;
        }
        empfaenger.empfangeBlock(new Protokoll.UpdateBlock("bridge", 0, erster));
        if ("abbruch".equals(fehler)) {
            empfaenger.abbrechen();
        } else {
            empfaenger.empfangeBlock(new Protokoll.UpdateBlock("bridge",
                    "luecke".equals(fehler) ? 2 : "doppelt".equals(fehler) ? 0 : 1,
                    java.util.Arrays.copyOfRange(neu, block, neu.length)));
            empfaenger.empfangeFertig(new Protokoll.UpdateFertig("bridge",
                    "version".equals(fehler) ? "alte-version" : version, hash, neu.length));
        }
        assertTrue(quittungen.stream().noneMatch(Protokoll.UpdateQuittung::erfolg));
        if (!"abbruch".equals(fehler)) {
            assertTrue(quittungen.stream().anyMatch(q -> !q.erfolg()));
        }
        assertArrayEquals(alt, java.nio.file.Files.readAllBytes("ziel".equals(fehler) ? ziel.resolve("vorher") : ziel));
        assertEquals(0, teile());
        if ("ziel".equals(fehler)) {
            java.nio.file.Files.delete(ziel.resolve("vorher"));
            java.nio.file.Files.delete(ziel);
        }
        empfaenger.empfangeMeta(new Protokoll.UpdateMeta("bridge", version, neu.length, hash, block, 2));
        empfaenger.empfangeBlock(new Protokoll.UpdateBlock("bridge", 0, java.util.Arrays.copyOfRange(neu, 0, block)));
        empfaenger.empfangeBlock(new Protokoll.UpdateBlock("bridge", 1, java.util.Arrays.copyOfRange(neu, block, neu.length)));
        empfaenger.empfangeFertig(new Protokoll.UpdateFertig("bridge", version, hash, neu.length));
        assertTrue(quittungen.getLast().erfolg());
        assertArrayEquals(neu, java.nio.file.Files.readAllBytes(ziel));
    }

    @Test
    void fristSchliesstTeildateiUndQuittiertGenauEinmal() throws Exception {
        byte[] daten = BridgeUpdaterTest.daten("v4.7.0", "bridge");
        var meta = new Protokoll.UpdateMeta("bridge", "v4.7.0", daten.length, sha256(daten), 30000, 1);
        empfaenger.empfangeMeta(meta);
        empfaenger.empfangeBlock(new Protokoll.UpdateBlock("bridge", 0, daten));
        assertEquals(1, teile());
        empfaenger.pruefeFrist(System.nanoTime() + java.util.concurrent.TimeUnit.MINUTES.toNanos(2));
        empfaenger.empfangeFertig(new Protokoll.UpdateFertig("bridge", meta.version(), meta.sha256(), daten.length));
        assertEquals(0, teile());
        assertEquals(List.of(new Protokoll.UpdateQuittung("bridge", "v4.7.0", false)), quittungen);
        assertFalse(Files.exists(ordner.toPath().resolve(JarEmpfaenger.dateinameFuer("bridge", "v4.7.0"))));
    }

    @Test
    void aeltererOderUngueltigerDownloadVeraendertLaufendenPushNicht() throws Exception {
        byte[] neu = BridgeUpdaterTest.daten("v4.7.0", "bridge");
        byte[] alt = BridgeUpdaterTest.daten("v4.6.4", "bridge");
        var meta = new Protokoll.UpdateMeta("bridge", "v4.7.0", neu.length, sha256(neu), 30000, 1);
        empfaenger.empfangeMeta(meta);
        empfaenger.empfangeBlock(new Protokoll.UpdateBlock("bridge", 0, neu));
        for (String version : List.of("v4.6.4", "v4.7.0", "v4.7.1")) {
            org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                    () -> empfaenger.stelleBereit("bridge", version, alt, sha256(alt)));
        }
        assertEquals(1, teile());
        assertTrue(quittungen.isEmpty());
        empfaenger.empfangeFertig(new Protokoll.UpdateFertig("bridge", meta.version(), meta.sha256(), neu.length));
        assertEquals(List.of(new Protokoll.UpdateQuittung("bridge", "v4.7.0", true)), quittungen);
        assertTrue(empfaenger.istBereit("bridge", "v4.7.0", meta.sha256()));
    }

    @Test
    void identischerDownloadErfuelltPushUndErneutesMetaOhneNeuschreiben() throws Exception {
        byte[] daten = BridgeUpdaterTest.daten("v4.7.0", "bridge");
        var meta = new Protokoll.UpdateMeta("bridge", "v4.7.0", daten.length, sha256(daten), 30000, 1);
        empfaenger.empfangeMeta(meta);
        empfaenger.stelleBereit("bridge", meta.version(), daten, meta.sha256());
        var ziel = ordner.toPath().resolve(JarEmpfaenger.dateinameFuer("bridge", meta.version()));
        var zeit = Files.setLastModifiedTime(ziel, java.nio.file.attribute.FileTime.fromMillis(123456000)).toFile();
        long vorher = zeit.lastModified();
        empfaenger.empfangeFertig(new Protokoll.UpdateFertig("bridge", meta.version(), meta.sha256(), daten.length));
        empfaenger.empfangeMeta(meta);
        assertEquals(0, teile());
        assertEquals(2, quittungen.size());
        assertTrue(quittungen.stream().allMatch(Protokoll.UpdateQuittung::erfolg));
        assertEquals(vorher, zeit.lastModified());
    }

    @Test
    void zwischenzeitlichNeuereUmbenannteJarGewinntAuchNachEmpfaengerwechsel() throws Exception {
        byte[] daten = BridgeUpdaterTest.daten("v4.7.0", "bridge");
        var meta = new Protokoll.UpdateMeta("bridge", "v4.7.0", daten.length, sha256(daten), 30000, 1);
        empfaenger.empfangeMeta(meta);
        empfaenger.empfangeBlock(new Protokoll.UpdateBlock("bridge", 0, daten));
        var anderer = new JarEmpfaenger(ordner, "Umbenannt.jar", "bridge",
                org.mockito.Mockito.mock(JarEmpfaenger.Rueckmeldung.class));
        byte[] neu = BridgeUpdaterTest.daten("v4.7.1", "bridge");
        anderer.stelleBereit("bridge", "v4.7.1", neu, sha256(neu));
        empfaenger.empfangeFertig(new Protokoll.UpdateFertig("bridge", meta.version(), meta.sha256(), daten.length));
        assertEquals(List.of(new Protokoll.UpdateQuittung("bridge", "v4.7.0", false)), quittungen);
        assertArrayEquals(neu, Files.readAllBytes(ordner.toPath().resolve("Umbenannt.jar")));
        assertFalse(Files.exists(ordner.toPath().resolve(JarEmpfaenger.dateinameFuer("bridge", meta.version()))));
        assertEquals(0, teile());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"fremd", "falsche-api", "doppelt", "anderer-hash", "geladen"})
    void konflikthafteZieleBleibenUnveraendert(String fall) throws Exception {
        var ziel = ordner.toPath().resolve(JarEmpfaenger.dateinameFuer("bridge", "v4.7.0"));
        byte[] daten = BridgeUpdaterTest.daten("v4.7.0", "bridge");
        byte[] alt = switch (fall) {
            case "fremd" -> new byte[]{1, 2, 3};
            case "falsche-api" -> BridgeUpdaterTest.daten("v4.6.4", "bridge-1.21");
            case "anderer-hash" -> java.util.Arrays.copyOf(daten, daten.length + 1);
            default -> BridgeUpdaterTest.daten("v4.6.4", "bridge");
        };
        Files.write(ziel, alt);
        if (fall.equals("doppelt")) {
            Files.write(ordner.toPath().resolve("Andere.jar"), alt);
        }
        if (fall.equals("geladen")) {
            empfaenger.geladen("v4.7.1");
        }
        org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                () -> empfaenger.stelleBereit("bridge", "v4.7.0", daten, sha256(daten)));
        empfaenger.empfangeMeta(new Protokoll.UpdateMeta("bridge", "v4.7.0", daten.length, sha256(daten), 30000, 1));
        assertEquals(List.of(new Protokoll.UpdateQuittung("bridge", "v4.7.0", false)), quittungen);
        assertArrayEquals(alt, Files.readAllBytes(ziel));
        assertEquals(0, teile());
    }
}
