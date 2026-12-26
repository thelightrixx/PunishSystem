package de.lightrixx.punish.bridge.chatfilter;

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
import java.util.List;
import java.util.Map;

/** Gemeinsame Wiederherstellung für lokale Text- und Modellziele, auch außerhalb des Pluginordners. */
public final class ChatfilterDateisatz {

    private static final Logger LOG = LoggerFactory.getLogger(ChatfilterDateisatz.class);
    private static final String JOURNAL = ".chatfilter-dateisatz-offen";
    private static final String NEU = ".chatfilter-neu-";
    private static final String ALT = ".chatfilter-alt-";
    public static final Object SPERRE = new Object();

    private record Wechsel(Path ziel, Path neu, Path alt) {
    }

    private ChatfilterDateisatz() {
    }

    public static Path teilDatei(Path ziel) throws IOException {
        Path ordner = ziel.toAbsolutePath().normalize().getParent();
        Files.createDirectories(ordner);
        return Files.createTempFile(ordner, NEU, ".part");
    }

    public static void uebernehmen(Path datenOrdner, Map<Path, Path> dateien) throws IOException {
        synchronized (SPERRE) {
            Path journal = datenOrdner.toAbsolutePath().normalize().resolve(JOURNAL);
            wiederherstellenIntern(journal);
            var wechsel = new ArrayList<Wechsel>();
            try {
                for (var eintrag : dateien.entrySet()) {
                    Path ziel = eintrag.getKey().toAbsolutePath().normalize();
                    Path neu = eintrag.getValue();
                    pruefeZiel(ziel);
                    Path alt = Files.exists(ziel, LinkOption.NOFOLLOW_LINKS)
                            ? Files.createTempFile(ziel.getParent(), ALT, ".part") : null;
                    wechsel.add(new Wechsel(ziel, neu, alt));
                    if (alt != null) {
                        Files.copy(ziel, alt, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
                        synchronisiere(alt);
                    }
                    synchronisiere(neu);
                }
                schreibeJournal(journal, wechsel);
                try {
                    for (Wechsel datei : wechsel) {
                        Files.move(datei.neu(), datei.ziel(),
                                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    }
                    Files.delete(journal);
                } catch (IOException | RuntimeException e) {
                    try {
                        wiederherstellenIntern(journal);
                    } catch (IOException | RuntimeException rueckfall) {
                        e.addSuppressed(rueckfall);
                    }
                    throw e;
                }
            } finally {
                // Bei blockierter Wiederherstellung bleiben die Sicherungen für den nächsten Start erreichbar.
                if (Files.notExists(journal, LinkOption.NOFOLLOW_LINKS)) {
                    raeumeAuf(wechsel);
                }
            }
        }
    }

    public static void wiederherstellen(Path datenOrdner) throws IOException {
        synchronized (SPERRE) {
            wiederherstellenIntern(datenOrdner.toAbsolutePath().normalize().resolve(JOURNAL));
        }
    }

    private static void schreibeJournal(Path journal, List<Wechsel> wechsel) throws IOException {
        Files.createDirectories(journal.getParent());
        Path temp = Files.createTempFile(journal.getParent(), ".chatfilter-journal-", ".part");
        try {
            try (var ausgabe = new DataOutputStream(Files.newOutputStream(temp))) {
                ausgabe.writeInt(wechsel.size());
                for (Wechsel datei : wechsel) {
                    ausgabe.writeUTF(datei.ziel().toString());
                    ausgabe.writeUTF(datei.neu().getFileName().toString());
                    ausgabe.writeUTF(datei.alt() == null ? "" : datei.alt().getFileName().toString());
                }
            }
            synchronisiere(temp);
            Files.move(temp, journal, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            loescheTemporaer(temp);
        }
    }

    private static void wiederherstellenIntern(Path journal) throws IOException {
        if (Files.notExists(journal, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        if (!Files.isRegularFile(journal, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Ungültiges Chatfilter-Journal: " + journal);
        }
        List<Wechsel> wechsel = new ArrayList<>();
        try (var eingabe = new DataInputStream(Files.newInputStream(journal))) {
            int anzahl = eingabe.readInt();
            if (anzahl < 1 || anzahl > 6) {
                throw new IOException("Ungültige Anzahl im Chatfilter-Journal: " + anzahl);
            }
            for (int i = 0; i < anzahl; i++) {
                Path ziel = Path.of(eingabe.readUTF());
                if (!ziel.isAbsolute() || !ziel.normalize().equals(ziel) || ziel.getParent() == null) {
                    throw new IOException("Ungültiges Ziel im Chatfilter-Journal: " + ziel);
                }
                Path neu = liesTeilpfad(ziel, eingabe.readUTF(), NEU);
                String alt = eingabe.readUTF();
                wechsel.add(new Wechsel(ziel, neu, alt.isEmpty() ? null : liesTeilpfad(ziel, alt, ALT)));
            }
            if (eingabe.read() != -1) {
                throw new IOException("Überzählige Daten im Chatfilter-Journal.");
            }
        }
        IOException fehler = null;
        for (Wechsel datei : wechsel) {
            try {
                stelleAltesZielWiederHer(datei);
            } catch (IOException e) {
                if (fehler == null) {
                    fehler = new IOException("Ein Chatfilter-Dateisatz konnte nicht wiederhergestellt werden.", e);
                } else {
                    fehler.addSuppressed(e);
                }
            }
        }
        if (fehler != null) {
            throw fehler;
        }
        Files.delete(journal);
        raeumeAuf(wechsel);
        LOG.warn("Unterbrochene Chatfilter-Dateiübernahme zurückgenommen.");
    }

    private static void stelleAltesZielWiederHer(Wechsel datei) throws IOException {
        pruefeZiel(datei.ziel());
        if (datei.alt() == null) {
            Files.deleteIfExists(datei.ziel());
            return;
        }
        if (!Files.isRegularFile(datei.alt(), LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Chatfilter-Sicherung fehlt: " + datei.alt());
        }
        if (Files.isRegularFile(datei.ziel()) && Files.mismatch(datei.ziel(), datei.alt()) == -1) {
            return;
        }
        Path temp = teilDatei(datei.ziel());
        try {
            Files.copy(datei.alt(), temp, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
            synchronisiere(temp);
            Files.move(temp, datei.ziel(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            loescheTemporaer(temp);
        }
    }

    private static Path liesTeilpfad(Path ziel, String name, String praefix) throws IOException {
        if (!name.matches(java.util.regex.Pattern.quote(praefix) + "[0-9]+\\.part")) {
            throw new IOException("Ungültiger temporärer Name im Chatfilter-Journal.");
        }
        return ziel.resolveSibling(name);
    }

    private static void pruefeZiel(Path ziel) throws IOException {
        if (!Files.notExists(ziel, LinkOption.NOFOLLOW_LINKS)
                && !Files.isRegularFile(ziel, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Chatfilter-Ziel ist keine reguläre Datei: " + ziel);
        }
    }

    private static void synchronisiere(Path datei) throws IOException {
        try (var kanal = FileChannel.open(datei, StandardOpenOption.WRITE)) {
            kanal.force(true);
        }
    }

    private static void raeumeAuf(List<Wechsel> wechsel) {
        for (Wechsel datei : wechsel) {
            loescheTemporaer(datei.neu());
            if (datei.alt() != null) {
                loescheTemporaer(datei.alt());
            }
        }
    }

    public static void loescheTemporaer(Path datei) {
        try {
            Files.deleteIfExists(datei);
        } catch (IOException e) {
            LOG.warn("Temporäre Chatfilter-Datei konnte nicht entfernt werden: {}", datei, e);
        }
    }
}
