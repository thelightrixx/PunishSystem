package de.lightrixx.punish.velocity;

import de.lightrixx.punish.storage.SpeicherTransaktion;
import de.lightrixx.punish.storage.YamlSpeicher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.representer.Representer;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class SnakeYamlSpeicher implements YamlSpeicher {
    private final boolean sicherungen;

    public SnakeYamlSpeicher() {
        this(true);
    }

    SnakeYamlSpeicher(boolean sicherungen) {
        this.sicherungen = sicherungen;
    }

    private static final Logger LOG = LoggerFactory.getLogger(SnakeYamlSpeicher.class);
    private static final int CODE_POINT_LIMIT = 32 * 1024 * 1024;
    private static final long MAX_DATEIGROESSE = 64L * 1024L * 1024L;
    private static final int MAX_CORRUPT_BACKUPS = 20;

    private static LoaderOptions loaderOptionen() {
        LoaderOptions optionen = new LoaderOptions();
        optionen.setAllowDuplicateKeys(false);
        optionen.setMaxAliasesForCollections(50);
        optionen.setCodePointLimit(CODE_POINT_LIMIT);
        return optionen;
    }

    @Override
    public Map<String, Object> laden(File datei) {
        return ladenMitStatus(datei).daten();
    }

    @Override
    public LadeStatus ladenMitStatus(File datei) {
        Objects.requireNonNull(datei, "Die Datei darf nicht null sein.");
        raeumeTemporaerAuf(datei);
        Path pfad = datei.toPath();
        try {
            return new LadeStatus(leseMapping(pfad), true, false);
        } catch (NoSuchFileException e) {
            if (!sicherungen || java.util.stream.IntStream.rangeClosed(1, 3)
                    .allMatch(stufe -> Files.notExists(backupPfad(datei, stufe)))) {
                return new LadeStatus(Map.of(), false, false);
            }
            return repariereUnterSperre(datei);
        } catch (IOException | RuntimeException e) {
            LOG.error("Die Datei {} enthält kein lesbares YAML-Mapping.", datei.getAbsolutePath(), e);
            return sicherungen ? repariereUnterSperre(datei) : new LadeStatus(Map.of(), true, true);
        }
    }

    private LadeStatus repariereUnterSperre(File datei) {
        Path ziel = datei.toPath();
        try (var kanal = java.nio.channels.FileChannel.open(ziel.resolveSibling(datei.getName() + ".lock"),
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE);
             var sperre = kanal.tryLock()) {
            if (sperre == null) {
                throw new IOException("Exklusiver Zugriff auf YAML-Datei belegt: " + ziel);
            }
            // Ein anderer Schreiber kann den ersten Lesefehler inzwischen behoben haben.
            LadeStatus aktuell = ladenOhneWiederherstellung(datei);
            if (aktuell.dateiVorhanden() && !aktuell.fehler()) {
                return aktuell;
            }
            if (aktuell.fehler()) {
                backupErstellen(datei);
            }
            return wiederherstellen(datei, aktuell.dateiVorhanden());
        } catch (IOException | RuntimeException e) {
            LOG.error("YAML-Datei {} konnte nicht sicher wiederhergestellt werden.", datei, e);
            return new LadeStatus(Map.of(), datei.exists(), true);
        }
    }

    /** Liest den Dateistand für die Migration ohne Cleanup, Sicherung oder Wiederherstellung. */
    @Override
    public LadeStatus ladenOhneWiederherstellung(File datei) {
        Objects.requireNonNull(datei, "Die Datei darf nicht null sein.");
        try {
            return new LadeStatus(leseMapping(datei.toPath()), true, false);
        } catch (NoSuchFileException e) {
            // Der reguläre Start könnte die Sicherung laden. Ihr Inhalt darf beim
            // Wechsel auf SQL nicht als bestätigter Leerstand verloren gehen.
            for (int stufe = 1; stufe <= 3; stufe++) {
                if (!Files.notExists(backupPfad(datei, stufe), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    return new LadeStatus(Map.of(), false, true);
                }
            }
            return new LadeStatus(Map.of(), false, false);
        } catch (IOException | RuntimeException e) {
            return new LadeStatus(Map.of(), true, true);
        }
    }

    private static Map<String, Object> leseMapping(Path pfad) throws IOException {
        if (Files.size(pfad) > MAX_DATEIGROESSE) {
            throw new IOException("YAML-Datei überschreitet das Größenlimit: " + pfad);
        }
        var optionen = loaderOptionen();
        var ausgabe = new DumperOptions();
        Object geladen = new Yaml(new SafeConstructor(optionen), new Representer(ausgabe), ausgabe, optionen)
                .load(Files.readString(pfad, StandardCharsets.UTF_8));
        if (!(geladen instanceof Map<?, ?> karte)) {
            throw new IOException("Ein YAML-Mapping wurde erwartet: " + pfad);
        }
        Map<String, Object> ergebnis = new LinkedHashMap<>();
        for (Map.Entry<?, ?> eintrag : karte.entrySet()) {
            String schluessel = String.valueOf(eintrag.getKey());
            if (eintrag.getKey() == null || ergebnis.containsKey(schluessel)) {
                throw new IOException("Mehrdeutiger YAML-Schlüssel: " + pfad);
            }
            ergebnis.put(schluessel, eintrag.getValue());
        }
        return ergebnis;
    }

    @Override
    public void speichern(Map<String, Object> daten, File datei) {
        Objects.requireNonNull(daten, "Die Daten dürfen nicht null sein.");
        Objects.requireNonNull(datei, "Die Datei darf nicht null sein.");
        Path ziel = datei.toPath().toAbsolutePath();
        Path eltern = ziel.getParent();
        Path temporaer = null;
        try {
            String text = new Yaml(new SafeConstructor(loaderOptionen())).dump(daten);
            Files.createDirectories(eltern);
            temporaer = Files.createTempFile(eltern, datei.getName() + ".", ".tmp");
            Files.writeString(temporaer, text, StandardCharsets.UTF_8);
            forceDatei(temporaer);
            Path sperrDatei = ziel.resolveSibling(datei.getName() + ".lock");
            try (var lockKanal = java.nio.channels.FileChannel.open(sperrDatei,
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE);
                 var sperre = lockKanal.tryLock()) {
                if (sperre == null) {
                    throw new IOException("Exklusiver Zugriff auf YAML-Datei belegt: " + ziel);
                }
                SpeicherTransaktion.sichereDatei(ziel);
                rotiereBackup(datei);
                ersetzeDatei(temporaer, ziel);
            }
            syncVerzeichnis(eltern);
        } catch (IOException | RuntimeException e) {
            LOG.error("Die Datei {} konnte nicht gespeichert werden.", datei.getAbsolutePath(), e);
            throw new IllegalStateException("YAML-Datei konnte nicht gespeichert werden: "
                    + datei.getAbsolutePath(), e);
        } finally {
            if (temporaer != null) {
                try {
                    Files.deleteIfExists(temporaer);
                } catch (IOException loeschfehler) {
                    LOG.warn("Temporärdatei konnte nicht gelöscht werden: {}", temporaer, loeschfehler);
                }
            }
        }
    }

    private static void ersetzeDatei(Path temporaer, Path ziel) throws IOException {
        try {
            Files.move(temporaer, ziel, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            LOG.warn("Atomarer Dateiersatz für {} nicht unterstützt, verwende REPLACE_EXISTING.", ziel);
            Files.move(temporaer, ziel, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void kopiereAtomar(Path quelle, Path ziel) throws IOException {
        Path temporaer = Files.createTempFile(ziel.toAbsolutePath().getParent(), ziel.getFileName() + ".", ".tmp");
        try {
            Files.copy(quelle, temporaer, StandardCopyOption.REPLACE_EXISTING);
            forceDatei(temporaer);
            SpeicherTransaktion.sichereDatei(ziel);
            // Ein misslungener Ersatz darf die bisherige Sicherung nicht antasten.
            Files.move(temporaer, ziel, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            syncVerzeichnis(ziel.toAbsolutePath().getParent());
        } finally {
            Files.deleteIfExists(temporaer);
        }
    }

    private static void forceDatei(Path pfad) throws IOException {
        try (java.nio.channels.FileChannel kanal = java.nio.channels.FileChannel.open(pfad,
                java.nio.file.StandardOpenOption.WRITE)) {
            kanal.force(true);
        }
    }

    private static void syncVerzeichnis(Path verzeichnis) {
        if (verzeichnis == null) {
            return;
        }
        try (java.nio.channels.FileChannel kanal = java.nio.channels.FileChannel.open(verzeichnis,
                java.nio.file.StandardOpenOption.READ)) {
            kanal.force(true);
        } catch (Exception e) {
            LOG.debug("Verzeichnis-sync für {} fehlgeschlagen.", verzeichnis, e);
        }
    }

    private static void raeumeTemporaerAuf(File datei) {
        try {
            Path eltern = datei.toPath().getParent();
            if (eltern == null || !Files.isDirectory(eltern)) {
                return;
            }
            long grenze = System.currentTimeMillis() - 300000L;
            try (java.util.stream.Stream<Path> stream = Files.list(eltern)) {
                stream.filter(p -> {
                    String name = p.getFileName().toString();
                    return name.startsWith(datei.getName() + ".") && name.endsWith(".tmp");
                }).forEach(p -> {
                    try {
                        if (Files.getLastModifiedTime(p).toMillis() > grenze) {
                            return;
                        }
                        Files.deleteIfExists(p);
                        LOG.warn("Verwaiste Temporärdatei {} gelöscht.", p);
                    } catch (Exception e) {
                        LOG.debug("Verwaiste Temporärdatei {} konnte nicht gelöscht werden.", p, e);
                    }
                });
            }
            Path legacy = datei.toPath().resolveSibling(datei.getName() + ".tmp");
            if (Files.exists(legacy)) {
                try {
                    if (Files.getLastModifiedTime(legacy).toMillis() <= grenze) {
                        Files.deleteIfExists(legacy);
                        LOG.warn("Verwaiste Legacy-Temporärdatei {} gelöscht.", legacy);
                    }
                } catch (Exception e) {
                    LOG.debug("Legacy-Temporärdatei {} konnte nicht gelöscht werden.", legacy, e);
                }
            }
        } catch (Exception e) {
            LOG.debug("Temporär-Cleanup für {} übersprungen.", datei, e);
        }
    }

    private LadeStatus wiederherstellen(File datei, boolean beschaedigt) {
        if (sicherungen) {
            for (int stufe = 1; stufe <= 3; stufe++) {
                Path backup = backupPfad(datei, stufe);
                LadeStatus kandidat = ladenOhneWiederherstellung(backup.toFile());
                if (kandidat.fehler()) {
                    LOG.warn("YAML-Sicherung {} ist beschädigt und wird übersprungen.", backup);
                    continue;
                }
                if (!kandidat.dateiVorhanden()) {
                    continue;
                }
                try {
                    kopiereAtomar(backup, datei.toPath());
                    LOG.warn("Die Datei {} wurde aus {} wiederhergestellt ({} Einträge).",
                            datei.getAbsolutePath(), backup.getFileName(), kandidat.daten().size());
                    return kandidat;
                } catch (IOException e) {
                    LOG.error("Wiederherstellung von {} aus {} fehlgeschlagen.", datei, backup, e);
                    return new LadeStatus(Map.of(), beschaedigt, true);
                }
            }
        }
        return new LadeStatus(Map.of(), beschaedigt, beschaedigt);
    }

    private void backupErstellen(File datei) throws IOException {
        if (!sicherungen) {
            return;
        }
        Path backup = datei.toPath().resolveSibling(
                datei.getName() + ".corrupt-" + System.currentTimeMillis() + "-" + java.util.UUID.randomUUID());
        kopiereAtomar(datei.toPath(), backup);
        LOG.warn("Backup der beschädigten Datei unter {} erstellt.", backup);
        Runnable rotation = () -> rotiereCorruptBackups(datei);
        if (!SpeicherTransaktion.verzoegere(rotation)) {
            rotation.run();
        }
    }

    private void rotiereCorruptBackups(File datei) {
        try {
            Path eltern = datei.toPath().getParent();
            if (eltern == null) {
                return;
            }
            java.util.List<Path> corrupt;
            try (java.util.stream.Stream<Path> stream = Files.list(eltern)) {
                corrupt = stream.filter(p -> p.getFileName().toString()
                        .startsWith(datei.getName() + ".corrupt-"))
                        .sorted((a, b) -> {
                            try {
                                return Long.compare(Files.getLastModifiedTime(b).toMillis(),
                                        Files.getLastModifiedTime(a).toMillis());
                            } catch (Exception e) {
                                return 0;
                            }
                        }).toList();
            }
            if (corrupt.size() > MAX_CORRUPT_BACKUPS) {
                for (int i = MAX_CORRUPT_BACKUPS; i < corrupt.size(); i++) {
                    try {
                        Files.deleteIfExists(corrupt.get(i));
                    } catch (Exception e) {
                        LOG.warn("Altes .corrupt-Backup {} konnte nicht gelöscht werden.", corrupt.get(i), e);
                    }
                }
            }
        } catch (Exception e) {
            LOG.warn("Corrupt-Rotation für {} fehlgeschlagen.", datei, e);
        }
    }

    private void rotiereBackup(File datei) throws IOException {
        if (!sicherungen) {
            return;
        }
        LadeStatus aktuell = ladenOhneWiederherstellung(datei);
        if (!aktuell.dateiVorhanden()) {
            return;
        }
        if (aktuell.fehler()) {
            backupErstellen(datei);
            return;
        }

        List<Path> gueltig = new ArrayList<>(2);
        for (int stufe = 1; stufe <= 3 && gueltig.size() < 2; stufe++) {
            Path backup = backupPfad(datei, stufe);
            LadeStatus status = ladenOhneWiederherstellung(backup.toFile());
            if (status.dateiVorhanden() && !status.fehler()) {
                gueltig.add(backup);
            }
        }
        for (int index = gueltig.size() - 1; index >= 0; index--) {
            Path quelle = gueltig.get(index);
            Path ziel = backupPfad(datei, index + 2);
            if (!quelle.equals(ziel)) {
                kopiereAtomar(quelle, ziel);
            }
        }
        kopiereAtomar(datei.toPath(), backupPfad(datei, 1));
    }

    private static Path backupPfad(File datei, int stufe) {
        return datei.toPath().resolveSibling(datei.getName() + ".bak." + stufe);
    }
}
