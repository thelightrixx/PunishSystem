package de.lightrixx.punish.velocity;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class UpdateStagingTest {

    private static final String LAUFEND = "v4.1.1";
    private static final String UPDATE = "v4.2.0";

    @Test
    void schreibtNurVormerkungUndErkenntIdentischeWiederholung(@TempDir Path ordner) throws Exception {
        byte[] original = jar(LAUFEND);
        Path jar = Files.write(ordner.resolve("umbenannt.jar"), original);
        byte[] update = jar(UPDATE);

        Path bereit = vormerken(jar, update, UPDATE);
        Path auftrag = bereit.resolveSibling("install.txt");
        byte[] vorher = Files.readAllBytes(auftrag);

        assertEquals(bereit, vormerken(jar, update, UPDATE));
        assertArrayEquals(vorher, Files.readAllBytes(auftrag));
        assertArrayEquals(original, Files.readAllBytes(jar));
        assertEquals("update-pending", bereit.getParent().getFileName().toString());
        assertArrayEquals(update, Files.readAllBytes(bereit));
        assertEquals("v4.2.0 für umbenannt.jar", ProxyUpdateStaging.pendingStatus(jar));
    }

    @Test
    void quellversionUndDateinameMuessenZumAuftragPassen(@TempDir Path ordner) throws Exception {
        byte[] original = jar(LAUFEND);
        Path jar = Files.write(ordner.resolve("umbenannt.jar"), original);
        assertThrows(IOException.class, () -> vormerken(jar, jar(UPDATE), "../böse:version"));
        assertThrows(IOException.class, () -> vormerken(jar, jar("v4.2.1"), UPDATE));
        assertThrows(IOException.class, () -> ProxyUpdateStaging.bereiteVor(jar, jar(UPDATE), UPDATE, "v4.0.0"));
        assertArrayEquals(original, Files.readAllBytes(jar));
        assertFalse(Files.exists(ordner.resolve("update-pending/install.txt")));
    }

    @Test
    void startHookInstalliertMitSicherungUndIstWiederholbar(@TempDir Path ordner) throws Exception {
        byte[] original = jar(LAUFEND);
        Path jar = Files.write(ordner.resolve("PunishSystem v4.1.1-(velocity).jar"), original);
        byte[] update = jar(UPDATE);
        Path bereit = vormerken(jar, update, UPDATE);
        Path updates = bereit.getParent();

        assertEquals(0, startHook(updates));
        assertArrayEquals(update, Files.readAllBytes(jar));
        assertArrayEquals(original, Files.readAllBytes(updates.resolve("previous.jar.bak")));
        assertFalse(Files.exists(bereit));
        assertFalse(Files.exists(updates.resolve("install.txt")));
        assertEquals(0, startHook(updates));
        assertArrayEquals(original, Files.readAllBytes(updates.resolve("previous.jar.bak")));
        try (var dateien = Files.list(ordner)) {
            assertEquals(1, dateien.filter(p -> p.getFileName().toString().endsWith(".jar")).count());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"hash", "datei-fehlt", "pfad", "sicherung", "sperre"})
    void startHookBrichtOhneAustauschAb(String fehler, @TempDir Path ordner) throws Exception {
        byte[] original = jar(LAUFEND);
        Path jar = Files.write(ordner.resolve("PunishSystemVelocity.jar"), original);
        Path bereit = vormerken(jar, jar(UPDATE), UPDATE);
        Path updates = bereit.getParent();
        Path auftrag = updates.resolve("install.txt");
        Files.writeString(ordner.resolve("starte-testproxy.sh"), "touch gestartet\n");
        switch (fehler) {
            case "hash" -> Files.write(bereit, new byte[]{9});
            case "datei-fehlt" -> Files.delete(bereit);
            case "pfad" -> Files.writeString(auftrag, Files.readString(auftrag)
                    .replace("PunishSystemVelocity.jar\n", "../fremdes-plugin.jar\n"));
            case "sicherung" -> Files.createDirectory(updates.resolve("previous.jar.bak"));
            case "sperre" -> Files.createDirectory(updates.resolve("install.lock"));
            default -> throw new AssertionError(fehler);
        }

        assertEquals(1, startHook(updates, "sh", "starte-testproxy.sh"));
        assertArrayEquals(original, Files.readAllBytes(jar));
        assertTrue(Files.exists(auftrag));
        assertFalse(Files.exists(ordner.resolve("gestartet")));
        assertEquals("sperre".equals(fehler), Files.exists(updates.resolve("install.lock")));
    }

    @Test
    void startHookVollendetSicherungNachBereitsErsetzterJar(@TempDir Path ordner) throws Exception {
        byte[] basis = jar(LAUFEND);
        Path jar = Files.write(ordner.resolve("umbenannt.jar"), basis);
        byte[] update = jar(UPDATE);
        Path bereit = vormerken(jar, update, UPDATE);
        Path updates = bereit.getParent();
        Path sicherung = Files.write(updates.resolve("previous.jar.bak"), jar("v4.0.0"));
        Path puffer = Files.write(updates.resolve(".previous-" + UpdateVerteilung.hashStill(basis) + "-"
                + UpdateVerteilung.hashStill(update) + ".part"), basis);
        Files.write(jar, update);

        assertEquals(0, startHook(updates));
        assertArrayEquals(update, Files.readAllBytes(jar));
        assertArrayEquals(basis, Files.readAllBytes(sicherung));
        assertFalse(Files.exists(puffer));
        assertFalse(Files.exists(bereit));
        assertFalse(Files.exists(updates.resolve("install.txt")));
    }

    @Test
    void fehlgeschlagenerTauschErhaeltLetzteSicherungUndIstWiederholbar(@TempDir Path ordner) throws Exception {
        byte[] basis = jar(LAUFEND);
        Path jar = Files.write(ordner.resolve("umbenannt.jar"), basis);
        byte[] update = jar(UPDATE);
        Path bereit = vormerken(jar, update, UPDATE);
        Path updates = bereit.getParent();
        byte[] alt = jar("v4.0.0");
        Path sicherung = Files.write(updates.resolve("previous.jar.bak"), alt);
        String skript = updates.getFileName() + "/apply-update.sh";

        assertEquals(1, fuehreShellAus(ordner, List.of("-c", """
                mv() { return 1; }
                . "$0"
                """, skript)));
        assertArrayEquals(alt, Files.readAllBytes(sicherung));
        assertArrayEquals(basis, Files.readAllBytes(jar));
        assertArrayEquals(update, Files.readAllBytes(bereit));

        assertEquals(0, startHook(updates));
        assertArrayEquals(basis, Files.readAllBytes(sicherung));
        assertArrayEquals(update, Files.readAllBytes(jar));
    }

    @Test
    void startHookErhaeltZwischenzeitlichErsetzteJar(@TempDir Path ordner) throws Exception {
        Path jar = Files.write(ordner.resolve("umbenannt.jar"), jar(LAUFEND));
        Path bereit = vormerken(jar, jar(UPDATE), UPDATE);
        byte[] manuell = jar("v4.3.0");
        Files.write(jar, manuell);
        assertThrows(IOException.class, () -> ProxyUpdateStaging.pendingStatus(jar));

        assertEquals(1, startHook(bereit.getParent()));
        assertArrayEquals(manuell, Files.readAllBytes(jar));
        assertTrue(Files.exists(bereit.resolveSibling("install.txt")));
    }

    @Test
    void aeltererAuftragVerdraengtNeuereVormerkungNicht(@TempDir Path ordner) throws Exception {
        Path jar = Files.write(ordner.resolve("umbenannt.jar"), jar(LAUFEND));
        byte[] neu = jar("v4.3.0");
        Path bereit = vormerken(jar, neu, "v4.3.0");
        Path auftrag = bereit.resolveSibling("install.txt");
        byte[] vorher = Files.readAllBytes(auftrag);

        assertThrows(IOException.class, () -> vormerken(jar, jar(UPDATE), UPDATE));
        assertThrows(IOException.class, () -> ProxyUpdateStaging.pruefeVorVerteilung(jar, LAUFEND));
        assertArrayEquals(vorher, Files.readAllBytes(auftrag));
        assertArrayEquals(neu, Files.readAllBytes(bereit));
    }

    @Test
    void neuerAuftragSchaltetErstNachFertigemKandidatenUm(@TempDir Path ordner) throws Exception {
        Path jar = Files.write(ordner.resolve("umbenannt.jar"), jar(LAUFEND));
        Path bereit = vormerken(jar, jar(UPDATE), UPDATE);
        Path auftrag = bereit.resolveSibling("install.txt");
        byte[] vorher = Files.readAllBytes(auftrag);
        byte[] naechstes = jar("v4.3.0");
        Path blockiert = Files.createDirectory(bereit.resolveSibling(
                "PunishSystemVelocity-v4.3.0-" + UpdateVerteilung.hashStill(naechstes) + "-velocity.jar"));

        assertThrows(IOException.class, () -> vormerken(jar, naechstes, "v4.3.0"));
        assertArrayEquals(vorher, Files.readAllBytes(auftrag));
        assertTrue(Files.isRegularFile(bereit));
        Files.delete(blockiert);

        Path neu = vormerken(jar, naechstes, "v4.3.0");
        assertArrayEquals(naechstes, Files.readAllBytes(neu));
        assertFalse(Files.exists(bereit));
        assertEquals("v4.3.0 für umbenannt.jar", ProxyUpdateStaging.pendingStatus(jar));
    }

    @Test
    void stagingRespektiertStartSperre(@TempDir Path ordner) throws Exception {
        Path jar = Files.write(ordner.resolve("umbenannt.jar"), jar(LAUFEND));
        Path updates = Files.createDirectory(ordner.resolve("update-pending"));
        Path sperre = Files.createDirectory(updates.resolve("install.lock"));

        assertThrows(IOException.class, () -> vormerken(jar, jar(UPDATE), UPDATE));
        assertFalse(Files.exists(updates.resolve("install.txt")));
        assertTrue(Files.isDirectory(sperre));
    }

    @Test
    void altauftragWirdNurNachErneutemAbgleichUebernommen(@TempDir Path ordner) throws Exception {
        Path jar = Files.write(ordner.resolve("umbenannt.jar"), jar(LAUFEND));
        Path updates = Files.createDirectory(ordner.resolve("update-pending"));
        Path alt = Files.write(updates.resolve("PunishSystemVelocity-v4.2.0-velocity.jar"), jar(UPDATE));
        byte[] update = Files.readAllBytes(alt);
        Path auftrag = Files.writeString(updates.resolve("install.txt"), jar.getFileName() + "\n"
                + alt.getFileName() + "\n" + UpdateVerteilung.hashStill(update) + "\n");
        byte[] vorher = Files.readAllBytes(auftrag);

        assertThrows(IOException.class, () -> vormerken(jar, jar("v4.3.0"), "v4.3.0"));
        assertArrayEquals(vorher, Files.readAllBytes(auftrag));
        assertEquals(1, startHookNachEinrichtung(ordner));
        assertArrayEquals(vorher, Files.readAllBytes(auftrag));

        Path bereit = vormerken(jar, update, UPDATE);
        assertEquals(0, startHook(updates));
        assertFalse(Files.exists(alt));
        assertFalse(Files.exists(bereit));
        assertArrayEquals(update, Files.readAllBytes(jar));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void startHookStartetProxyImUrspruenglichenOrdner(boolean mitUpdate, @TempDir Path ordner) throws Exception {
        Path jar = Files.write(ordner.resolve("PunishSystemVelocity.jar"), jar(LAUFEND));
        byte[] erwartet = jar(mitUpdate ? UPDATE : LAUFEND);
        if (mitUpdate) {
            vormerken(jar, erwartet, UPDATE);
        } else {
            ProxyUpdateStaging.richteStartHookEin(ordner);
        }

        Files.writeString(ordner.resolve("starte-testproxy.sh"), """
                test "$PUNISH_UPDATE_START_HOOK" = 1 &&
                    test "$1" = 'Argument mit Leerzeichen' && touch gestartet
                """);
        assertEquals(0, startHook(ordner.resolve("update-pending"), "sh", "starte-testproxy.sh",
                "Argument mit Leerzeichen"));
        assertTrue(Files.isRegularFile(ordner.resolve("gestartet")));
        assertArrayEquals(erwartet, Files.readAllBytes(jar));
    }

    private static byte[] jar(String version) throws IOException {
        return UpdateTestJar.baue("velocity", version);
    }

    private static Path vormerken(Path jar, byte[] daten, String version) throws IOException {
        return ProxyUpdateStaging.bereiteVor(jar, daten, version, LAUFEND);
    }

    private static int startHookNachEinrichtung(Path ordner) throws Exception {
        ProxyUpdateStaging.richteStartHookEin(ordner);
        return startHook(ordner.resolve("update-pending"));
    }

    private static int startHook(Path updates, String... befehl) throws Exception {
        var argumente = new ArrayList<>(List.of(updates.getFileName() + "/apply-update.sh"));
        argumente.addAll(List.of(befehl));
        return fuehreShellAus(updates.getParent(), argumente);
    }

    private static int fuehreShellAus(Path ordner, List<String> befehl) throws Exception {
        Path shell = System.getProperty("os.name").startsWith("Windows")
                ? Path.of(System.getenv().getOrDefault("ProgramFiles", "C:\\Program Files"), "Git", "bin", "bash.exe")
                : Path.of("/bin/sh");
        Assumptions.assumeTrue(Files.isExecutable(shell), "POSIX-Shell benötigt");
        var argumente = new ArrayList<>(List.of(shell.toString()));
        argumente.addAll(befehl);
        var prozess = new ProcessBuilder(argumente).directory(ordner.toFile()).redirectErrorStream(true).start();
        try {
            assertTrue(prozess.waitFor(30, TimeUnit.SECONDS), "Start-Hook hängt.");
            String ausgabe = new String(prozess.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(prozess.exitValue() == 0 || prozess.exitValue() == 1,
                    "Shell konnte den Start-Hook nicht ausführen: " + ausgabe);
            return prozess.exitValue();
        } finally {
            prozess.destroyForcibly();
        }
    }
}
