package de.lightrixx.punish.velocity;

import de.lightrixx.punish.storage.IoExecutor;
import de.lightrixx.punish.storage.SpeicherTransaktion;
import de.lightrixx.punish.storage.YamlJournal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class YamlJournalEchtTest {

    @TempDir Path ordner;

    @Test
    void neustartNachJedemSchrittSiehtNurDenBestaetigtenStand() throws Exception {
        for (int schritt = 1; schritt <= 3; schritt++) {
            Path basis = Files.createDirectory(ordner.resolve("abbruch-" + schritt));
            Files.writeString(basis.resolve("bans.yml"), "alt: 1\n");
            Files.writeString(basis.resolve("bans.yml.bak.1"), "alt: 0\n");
            Process kind = new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(), "-cp",
                    System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                    YamlJournalEchtTest.class.getName(), basis.toString(), String.valueOf(schritt))
                    .redirectErrorStream(true).redirectOutput(basis.resolve("prozess.log").toFile()).start();
            try {
                assertTrue(kind.waitFor(30, TimeUnit.SECONDS));
                assertEquals(73, kind.exitValue(), () -> {
                    try { return Files.readString(basis.resolve("prozess.log")); }
                    catch (java.io.IOException e) { throw new IllegalStateException(e); }
                });
            } finally {
                if (kind.isAlive()) { kind.destroyForcibly(); }
            }
            YamlJournal.wiederherstellen(basis);
            YamlJournal.wiederherstellen(basis);
            if (schritt < 3) {
                assertEquals("alt: 1\n", Files.readString(basis.resolve("bans.yml")));
                assertEquals("alt: 0\n", Files.readString(basis.resolve("bans.yml.bak.1")));
                assertFalse(Files.exists(basis.resolve("history/eintrag.yml")));
            } else {
                var yaml = new SnakeYamlSpeicher();
                assertEquals(Map.of("neu", 1), yaml.laden(basis.resolve("bans.yml").toFile()));
                assertEquals(Map.of("neu", 2), yaml.laden(basis.resolve("history/eintrag.yml").toFile()));
            }
        }
    }

    /** Nur im Kindprozess. Ohne Shutdown-Hook oder finally-Blöcke enden. */
    public static void main(String[] args) {
        Path basis = Path.of(args[0]);
        int schritt = Integer.parseInt(args[1]);
        var io = new IoExecutor(basis);
        var yaml = new SnakeYamlSpeicher();
        SpeicherTransaktion.ausfuehren(io, () -> {
            io.ausfuehren(() -> {
                yaml.speichern(Map.of("neu", 1), basis.resolve("bans.yml").toFile());
                if (schritt == 1) { Runtime.getRuntime().halt(73); }
            });
            io.ausfuehren(() -> {
                yaml.speichern(Map.of("neu", 2), basis.resolve("history/eintrag.yml").toFile());
                if (schritt == 2) { Runtime.getRuntime().halt(73); }
            });
            return null;
        });
        Runtime.getRuntime().halt(73);
    }
}
