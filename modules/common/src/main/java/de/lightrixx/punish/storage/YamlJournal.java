package de.lightrixx.punish.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Vor jeder Mutation wird der vorherige Dateiinhalt einmal gesichert.
 * Die atomare Umbenennung des Ordners bestätigt die ganze Aktion. Ein offener
 * Ordner bleibt auch bei Abbruch der Wiederherstellung erneut abspielbar.
 */
public final class YamlJournal {

    private static final Logger LOG = LoggerFactory.getLogger(YamlJournal.class);
    private static final String OFFEN = ".punish-aktion-offen";
    private static final String FERTIG = ".punish-aktion-fertig-";
    private final Path basis;
    private final Path offen;
    private final Set<Path> gesichert = new HashSet<>();
    private boolean aktiv;

    YamlJournal(Path ordner) {
        this.basis = ordner.toAbsolutePath().normalize();
        this.offen = basis.resolve(OFFEN);
    }

    boolean aktiv() { return aktiv; }

    void sichern(Path ziel) throws IOException {
        Path datei = pruefen(ziel.toAbsolutePath().normalize());
        if (gesichert.contains(datei)) { return; }
        if (!aktiv) {
            Files.createDirectory(offen);
            aktiv = true;
            syncOrdner(basis);
        }
        Path temp = Files.createTempFile(offen, "stand-", ".tmp");
        long groesse = Files.notExists(datei, LinkOption.NOFOLLOW_LINKS) ? -1 : Files.size(datei);
        try (var ausgabe = new DataOutputStream(Files.newOutputStream(temp))) {
            ausgabe.writeUTF(basis.relativize(datei).toString());
            ausgabe.writeLong(groesse);
            if (groesse >= 0 && Files.copy(datei, ausgabe) != groesse) {
                throw new IOException("Datei während der Sicherung geändert: " + datei);
            }
        }
        syncDatei(temp);
        Files.move(temp, offen.resolve(gesichert.size() + ".stand"), StandardCopyOption.ATOMIC_MOVE);
        syncOrdner(offen);
        gesichert.add(datei);
    }

    private Path pruefen(Path datei) throws IOException {
        if (!datei.startsWith(basis) || datei.equals(basis)
                || !datei.getFileName().toString().matches(".+\\.yml(?:\\.bak\\.\\d+|\\.deleted-[\\w-]+\\.bak|\\.vor-config-update\\.bak|\\.pre-boot\\.bak(?:\\.1)?|\\.corrupt-[\\w-]+)?")) {
            throw new IOException("Unzulässiges Ziel im YAML-Journal: " + datei);
        }
        for (Path teil = datei; !teil.equals(basis); teil = teil.getParent()) {
            if (Files.isSymbolicLink(teil) || teil.equals(offen)) {
                throw new IOException("Unzulässige Verknüpfung im YAML-Journal: " + teil);
            }
        }
        if (!Files.notExists(datei, LinkOption.NOFOLLOW_LINKS)
                && !Files.isRegularFile(datei, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Keine reguläre YAML-Datei: " + datei);
        }
        return datei;
    }

    public static void wiederherstellen(Path ordner) {
        var journal = new YamlJournal(ordner);
        try {
            if (!Files.notExists(journal.offen, LinkOption.NOFOLLOW_LINKS)) {
                journal.aktiv = true;
                journal.zuruecknehmen();
                LOG.warn("Unterbrochene YAML-Speicheraktion vor dem Laden zurückgenommen.");
            }
            try (var inhalt = Files.list(journal.basis)) {
                inhalt.filter(p -> p.getFileName().toString().matches(FERTIG + "[0-9a-f-]{36}"))
                        .forEach(YamlJournal::aufraeumen);
            }
        } catch (IOException e) {
            throw new IllegalStateException("YAML-Wiederherstellung fehlgeschlagen. Offene Aktion und Sicherung prüfen.", e);
        }
    }

    void zuruecknehmen() {
        if (!aktiv) { return; }
        try {
            if (!Files.isDirectory(offen, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Ungültiges Journalverzeichnis " + offen);
            }
            var dateien = new ArrayList<Path>();
            try (var inhalt = Files.list(offen)) {
                for (Path p : inhalt.toList()) {
                    if (!Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) {
                        throw new IOException("Ungültiger Journaleintrag " + p);
                    }
                    String name = p.getFileName().toString();
                    if (name.matches("stand-\\d+\\.tmp")) { continue; }
                    if (!name.matches("\\d+\\.stand")) { throw new IOException("Fremde Datei im Journal " + p); }
                    dateien.add(p);
                }
            }
            for (int i = 0; i < dateien.size(); i++) {
                wiederhole(offen.resolve(i + ".stand"));
            }
            abschliessen();
        } catch (IOException e) {
            throw new IllegalStateException("Offene YAML-Aktion konnte nicht zurückgenommen werden.", e);
        }
    }

    private void wiederhole(Path eintrag) throws IOException {
        try (var eingabe = new DataInputStream(Files.newInputStream(eintrag))) {
            Path ziel = pruefen(basis.resolve(eingabe.readUTF()).normalize());
            long groesse = eingabe.readLong();
            if (groesse == -1 && eingabe.read() == -1) {
                Files.deleteIfExists(ziel);
            } else {
                if (groesse < 0) { throw new IOException("Ungültige Dateilänge in " + eintrag); }
                Path temp = Files.createTempFile(ziel.getParent(), "wiederherstellung-", ".tmp");
                try {
                    if (Files.copy(eingabe, temp, StandardCopyOption.REPLACE_EXISTING) != groesse) {
                        throw new IOException("Unvollständige Sicherung " + eintrag);
                    }
                    syncDatei(temp);
                    Files.move(temp, ziel, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(temp);
                }
            }
            syncOrdner(ziel.getParent());
        }
    }

    void abschliessen() {
        if (!aktiv) { return; }
        Path fertig = basis.resolve(FERTIG + UUID.randomUUID());
        try {
            Files.move(offen, fertig, StandardCopyOption.ATOMIC_MOVE);
            aktiv = false;
        } catch (IOException e) {
            throw new IllegalStateException("YAML-Aktion konnte nicht bestätigt werden.", e);
        }
        syncOrdner(basis);
        aufraeumen(fertig);
    }

    private static void aufraeumen(Path fertig) {
        if (!Files.isDirectory(fertig, LinkOption.NOFOLLOW_LINKS)) { return; }
        try {
            try (var inhalt = Files.list(fertig)) {
                for (Path p : inhalt.toList()) {
                    if (Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)
                            && p.getFileName().toString().matches("\\d+\\.stand|stand-\\d+\\.tmp")) {
                        Files.delete(p);
                    }
                }
            }
            Files.delete(fertig);
        } catch (IOException e) {
            LOG.warn("Abgeschlossene YAML-Sicherung konnte nicht entfernt werden: {}", fertig, e);
        }
    }

    private static void syncDatei(Path datei) throws IOException {
        try (FileChannel kanal = FileChannel.open(datei, StandardOpenOption.WRITE)) {
            kanal.force(true);
        }
    }

    private static void syncOrdner(Path ordner) {
        // Verzeichniskanäle sind z. B. unter Windows nicht verfügbar.
        try (FileChannel kanal = FileChannel.open(ordner, StandardOpenOption.READ)) {
            kanal.force(true);
        } catch (IOException | UnsupportedOperationException e) {
            LOG.debug("Verzeichnissynchronisierung für {} nicht verfügbar.", ordner, e);
        }
    }
}
