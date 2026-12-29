package de.lightrixx.punish.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;

public final class DateiSicherung {

    private static final Logger LOG = LoggerFactory.getLogger(DateiSicherung.class);

    private DateiSicherung() {
    }

    /**
     * Übernimmt einen Altordner als geprüfte Kopie. Bei einem Fehler darf der Aufrufer
     * den Zielordner erst nach einem erfolgreichen Wiederanlauf verwenden.
     */
    public static boolean uebernehmeLegacyOrdner(Path quelle, Path ziel) throws IOException {
        return uebernehmeLegacyOrdner(quelle, ziel, Files::copy);
    }

    @FunctionalInterface
    interface DateiAktion {
        void ausfuehren(Path quelle, Path ziel) throws IOException;
    }

    static synchronized boolean uebernehmeLegacyOrdner(Path quelle, Path ziel, DateiAktion kopie) throws IOException {
        Path alt = quelle.toAbsolutePath().normalize();
        Path neu = ziel.toAbsolutePath().normalize();
        if (alt.equals(neu) || Files.notExists(alt, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        if (!istFreiesZiel(neu)) {
            return false;
        }
        if (!Files.isDirectory(alt, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Altordner ist kein lesbarer Datenordner: " + alt);
        }
        Path eltern = neu.getParent();
        if (alt.startsWith(neu) || neu.startsWith(alt)) {
            throw new IOException("Altordner und Ziel überlappen: " + alt + ", " + neu);
        }
        Files.createDirectories(eltern);
        if (eltern.toRealPath().startsWith(alt.toRealPath())) {
            throw new IOException("Ziel liegt im Altordner: " + neu);
        }
        // Ein neuer Start ignoriert unvollständige Kopien. Nur der atomar aktivierte
        // Zielordner enthält das Protokoll und kann Daten für den weiteren Start liefern.
        Path zwischenstand = Files.createTempDirectory(eltern, "." + neu.getFileName() + "-uebernahme-");
        try {
            List<Path> inventar = ordnerInventar(alt);
            int dateien = 0;
            for (Path relativ : inventar) {
                Path von = alt.resolve(relativ);
                Path nach = zwischenstand.resolve(relativ);
                if (Files.isDirectory(von, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectory(nach);
                } else if (Files.isRegularFile(von, LinkOption.NOFOLLOW_LINKS)) {
                    kopie.ausfuehren(von, nach);
                    erzwingeDateiStand(nach);
                    dateien++;
                } else {
                    throw new IOException("Eintrag im Altordner ist keine reguläre Datei: " + von);
                }
            }
            if (!inventar.equals(ordnerInventar(alt)) || !inventar.equals(ordnerInventar(zwischenstand))) {
                throw new IOException("Dateiliste hat sich während der Ordnerübernahme geändert: " + alt);
            }
            for (Path relativ : inventar) {
                Path von = alt.resolve(relativ);
                Path nach = zwischenstand.resolve(relativ);
                boolean verzeichnis = Files.isDirectory(von, LinkOption.NOFOLLOW_LINKS);
                if (verzeichnis ? !Files.isDirectory(nach, LinkOption.NOFOLLOW_LINKS)
                        : !Files.isRegularFile(von, LinkOption.NOFOLLOW_LINKS)
                        || !Files.isRegularFile(nach, LinkOption.NOFOLLOW_LINKS)
                        || Files.mismatch(von, nach) != -1) {
                    throw new IOException("Kopie stimmt nicht mit Altbestand überein: " + von);
                }
            }
            Path protokoll = Files.writeString(zwischenstand.resolve(".punishsystem-legacy-uebernahme"),
                    "Quelle: " + alt + "\nGeprüfte Dateien: " + dateien + "\n",
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            erzwingeDateiStand(protokoll);
            if (!istFreiesZiel(neu)) {
                throw new IOException("Zielordner wurde während der Übernahme befüllt: " + neu);
            }
            Files.deleteIfExists(neu);
            aktiviereOrdner(zwischenstand, neu,
                    (von, nach) -> Files.move(von, nach, StandardCopyOption.ATOMIC_MOVE));
            LOG.info("Datenordner {} als geprüfte Kopie nach {} übernommen.", alt, neu);
            return true;
        } finally {
            raeumeOrdnerkopieAuf(zwischenstand);
        }
    }

    static void aktiviereOrdner(Path kopie, Path ziel, DateiAktion verschieben) throws IOException {
        beiDateisperre(kopie, ziel, (von, nach) -> {
            if (!Files.isDirectory(von, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Die geprüfte Ordnerkopie fehlt: " + von);
            }
            if (!Files.notExists(nach, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Ziel der Ordnerübernahme ist nicht mehr frei: " + nach);
            }
            verschieben.ausfuehren(von, nach);
        });
    }

    /** Ersetzt eine vorhandene UTF-8-Datei nur bei unverändertem Ausgangsstand. */
    public static void ersetzeTextdatei(Path temporaer, Path ziel, String vorher) throws IOException {
        ersetzeTextdatei(temporaer, ziel, vorher, (von, nach) -> {
            try {
                Files.move(von, nach, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                LOG.warn("Atomarer Austausch für {} nicht unterstützt, verwende Dateiersatz.", nach.getFileName());
                Files.move(von, nach, StandardCopyOption.REPLACE_EXISTING);
            }
        });
    }

    static void ersetzeTextdatei(Path temporaer, Path ziel, String vorher, DateiAktion verschieben) throws IOException {
        beiDateisperre(temporaer, ziel, (von, nach) -> {
            if (!Files.isRegularFile(von, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Die vorbereitete Textdatei fehlt: " + von);
            }
            pruefeAusgangsstand(nach, vorher);
            verschieben.ausfuehren(von, nach);
        });
    }

    private static void pruefeAusgangsstand(Path ziel, String vorher) throws IOException {
        // Auch bei unerwartet großen Fremddateien bleibt der Speicherbedarf begrenzt.
        try (var leser = Files.newBufferedReader(ziel)) {
            char[] block = new char[8192];
            int position = 0;
            int gelesen;
            while ((gelesen = leser.read(block)) != -1) {
                for (int i = 0; i < gelesen; i++) {
                    if (position >= vorher.length() || vorher.charAt(position++) != block[i]) {
                        throw new IOException("Datei wurde während des Abgleichs geändert: " + ziel.getFileName());
                    }
                }
            }
            if (position != vorher.length()) {
                throw new IOException("Datei wurde während des Abgleichs gekürzt: " + ziel.getFileName());
            }
        }
    }

    // Windows kann das Umbenennen einer gerade geprüften Datei oder Kopie kurzzeitig sperren.
    // Die Aktion prüft den Zielzustand deshalb vor jedem erneuten Versuch.
    private static void beiDateisperre(Path quelle, Path ziel, DateiAktion aktion) throws IOException {
        for (int versuch = 0; ; versuch++) {
            try {
                aktion.ausfuehren(quelle, ziel);
                return;
            } catch (AccessDeniedException gesperrt) {
                if (versuch >= 4) {
                    throw gesperrt;
                }
                try {
                    Thread.sleep(25L << versuch);
                } catch (InterruptedException abbruch) {
                    Thread.currentThread().interrupt();
                    gesperrt.addSuppressed(abbruch);
                    throw gesperrt;
                }
            }
        }
    }

    private static boolean istFreiesZiel(Path ziel) throws IOException {
        if (Files.notExists(ziel, LinkOption.NOFOLLOW_LINKS)) {
            return true;
        }
        if (!Files.isDirectory(ziel, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Ziel ist kein Datenordner: " + ziel);
        }
        try (var eintraege = Files.list(ziel)) {
            return eintraege.findAny().isEmpty();
        }
    }

    private static List<Path> ordnerInventar(Path ordner) throws IOException {
        try (var pfade = Files.walk(ordner)) {
            return pfade.filter(pfad -> !pfad.equals(ordner)).map(ordner::relativize).sorted().toList();
        }
    }

    private static void erzwingeDateiStand(Path datei) throws IOException {
        try (var kanal = FileChannel.open(datei, StandardOpenOption.WRITE)) {
            kanal.force(true);
        }
    }

    private static void raeumeOrdnerkopieAuf(Path kopie) {
        if (Files.notExists(kopie, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (var pfade = Files.walk(kopie)) {
            for (Path pfad : pfade.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(pfad);
            }
        } catch (IOException | java.io.UncheckedIOException e) {
            LOG.warn("Temporäre Ordnerkopie {} konnte nicht vollständig entfernt werden.", kopie, e);
        }
    }

    static String quarantaeneSchluessel(String quelle, Map<String, Object> daten, Map<String, Object> quarantaene) {
        String ziel = "quarantaene|" + quelle;
        int nummer = 2;
        while (daten.containsKey(ziel) || quarantaene.containsKey(ziel)) {
            ziel = "quarantaene" + nummer++ + "|" + quelle;
        }
        return ziel;
    }

    record ShardPfade(Map<UUID, File> dateien, Set<UUID> gesperrt) {
        ShardPfade() {
            this(Map.of(), Set.of());
        }

        void pruefeSchreibzugriff(UUID uuid) {
            if (gesperrt.contains(uuid)) {
                throw new IllegalStateException("Spielerdatei ist bis zur Reparatur schreibgeschützt: " + dateien.get(uuid));
            }
        }

        File dateiFuer(File ordner, UUID uuid) {
            pruefeSchreibzugriff(uuid);
            return dateien.getOrDefault(uuid, new File(ordner, uuid + ".yml"));
        }
    }

    record ShardStand<T>(ConcurrentHashMap<UUID, List<T>> eintraege,
                         ConcurrentHashMap<UUID, List<Object>> rohdaten, ShardPfade pfade) {}

    static <T> ShardStand<T> ladeSpielerdateien(File ordner, Map<UUID, List<T>> bisher,
            Map<UUID, List<Object>> bisherRoh, BiFunction<File, List<Object>, List<T>> lesen) {
        var eintraege = new ConcurrentHashMap<UUID, List<T>>();
        var rohdaten = new ConcurrentHashMap<UUID, List<Object>>();
        Map<UUID, File> pfade = new HashMap<>();
        Set<UUID> gesperrt = new HashSet<>();
        File[] dateien = ordner.listFiles((dir, name) -> name.endsWith(".yml"));
        if (dateien == null && !Files.notExists(ordner.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalStateException("Spielerordner konnte nicht gelesen werden: " + ordner);
        }
        if (dateien != null) {
            for (File datei : dateien) {
                String name = datei.getName();
                String text = name.substring(0, name.length() - 4);
                UUID uuid;
                try {
                    uuid = UUID.fromString(text);
                } catch (IllegalArgumentException fremderName) {
                    continue;
                }
                if (!uuid.toString().equalsIgnoreCase(text)) {
                    continue;
                }
                if (pfade.putIfAbsent(uuid, datei) != null) {
                    gesperrt.add(uuid);
                    LOG.error("Mehrere Spielerdateien für {} in {}.", uuid, ordner);
                }
            }
        }
        for (var shard : pfade.entrySet()) {
            UUID uuid = shard.getKey();
            File datei = shard.getValue();
            if (!gesperrt.contains(uuid) && Files.isRegularFile(datei.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                List<Object> roh = new ArrayList<>();
                try {
                    List<T> liste = lesen.apply(datei, roh);
                    if (liste != null) {
                        if (!liste.isEmpty()) {
                            eintraege.put(uuid, List.copyOf(liste));
                        }
                        if (!roh.isEmpty()) {
                            rohdaten.put(uuid, List.copyOf(roh));
                        }
                        continue;
                    }
                } catch (RuntimeException e) {
                    LOG.error("Spielerdatei {} konnte nicht gelesen werden.", datei, e);
                }
            }
            gesperrt.add(uuid);
            LOG.error("Spielerdatei {} ist bis zur Reparatur schreibgeschützt. Letzter gelesener Bestand bleibt erhalten.", datei);
            if (bisher.containsKey(uuid)) {
                eintraege.put(uuid, bisher.get(uuid));
            }
            if (bisherRoh.containsKey(uuid)) {
                rohdaten.put(uuid, bisherRoh.get(uuid));
            }
        }
        return new ShardStand<>(eintraege, rohdaten, new ShardPfade(Map.copyOf(pfade), Set.copyOf(gesperrt)));
    }

    public static void entferneMitSicherung(Path quelle, Path backup) throws IOException {
        java.util.Objects.requireNonNull(quelle, "Die Quelldatei darf nicht null sein.");
        java.util.Objects.requireNonNull(backup, "Die Sicherungsdatei darf nicht null sein.");
        // Ohne bestätigte Sicherung bleibt die Originaldatei erhalten. Der
        // Aufrufer kann damit auch seinen Speicherstand zurücknehmen.
        SpeicherTransaktion.sichereDatei(quelle);
        SpeicherTransaktion.sichereDatei(backup);
        Files.move(quelle, backup);
    }

    static void begrenzeLoeschsicherungen(File datei) {
        Runnable rotation = () -> {
            StoreLock.LOCK.writeLock().lock();
            try {
                File[] backups = datei.getAbsoluteFile().getParentFile().listFiles((dir, name) ->
                        name.startsWith(datei.getName() + ".deleted-") && name.endsWith(".bak"));
                if (backups == null || backups.length <= 20) {
                    return;
                }
                java.util.Arrays.sort(backups, Comparator.comparingLong(File::lastModified));
                for (int i = 0; i < backups.length - 20; i++) {
                    Files.deleteIfExists(backups[i].toPath());
                }
            } catch (IOException e) {
                LOG.warn("Löschsicherungen für {} konnten nicht begrenzt werden.", datei, e);
            } finally {
                StoreLock.LOCK.writeLock().unlock();
            }
        };
        if (!SpeicherTransaktion.verzoegere(rotation)) {
            rotation.run();
        }
    }

    public static boolean aktualisiereKonfiguration(Path ziel, String vorher, String nachher) throws IOException {
        java.util.Objects.requireNonNull(ziel, "Die Konfigurationsdatei darf nicht null sein.");
        java.util.Objects.requireNonNull(vorher, "Der bisherige Inhalt darf nicht null sein.");
        java.util.Objects.requireNonNull(nachher, "Der neue Inhalt darf nicht null sein.");
        if (vorher.equals(nachher)) {
            return false;
        }
        pruefeAusgangsstand(ziel, vorher);
        Path temporaer = Files.createTempFile(ziel.toAbsolutePath().getParent(), ziel.getFileName() + ".", ".tmp");
        try {
            Files.writeString(temporaer, nachher, java.nio.charset.StandardCharsets.UTF_8);
            try (var kanal = java.nio.channels.FileChannel.open(temporaer, java.nio.file.StandardOpenOption.WRITE)) {
                kanal.force(true);
            }
            Path backup = ziel.resolveSibling(ziel.getFileName() + ".vor-config-update.bak");
            SpeicherTransaktion.sichereDatei(ziel);
            SpeicherTransaktion.sichereDatei(backup);
            Files.copy(ziel, backup, StandardCopyOption.REPLACE_EXISTING);
            ersetzeTextdatei(temporaer, ziel, vorher);
            return true;
        } finally {
            Files.deleteIfExists(temporaer);
        }
    }

    public static int snapshotOrdnerFuerBoot(File ordner) {
        if (ordner == null || !ordner.isDirectory()) {
            return 0;
        }
        int anzahl = sichereYmlDateien(ordner);
        File config = new File(ordner, "config");
        if (config.isDirectory()) {
            anzahl += sichereYmlDateien(config);
        }
        for (String name : List.of("warns", "verstoesse", "notizen", "nummern")) {
            File shards = new File(ordner, name);
            if (shards.isDirectory()) {
                anzahl += sichereYmlDateien(shards);
            }
        }
        File history = new File(ordner, "history");
        if (history.isDirectory()) {
            anzahl += sichereYmlDateien(history);
            File archiv = new File(history, "archive");
            if (archiv.isDirectory()) {
                anzahl += sichereYmlDateien(archiv);
            }
        }
        return anzahl;
    }

    private static int sichereYmlDateien(File ordner) {
        File[] dateien = ordner.listFiles((dir, name) ->
                name.toLowerCase(Locale.ROOT).endsWith(".yml")
                        && !name.equalsIgnoreCase("chatfilter-pruefung.yml"));
        if (dateien == null) {
            return 0;
        }
        int anzahl = 0;
        for (File datei : dateien) {
            if (!datei.isFile() || datei.length() == 0) {
                continue;
            }
            try {
                Path ziel = datei.toPath();
                Path neu = ziel.resolveSibling(datei.getName() + ".pre-boot.bak");
                Path alt = ziel.resolveSibling(datei.getName() + ".pre-boot.bak.1");
                SpeicherTransaktion.sichereDatei(neu);
                if (Files.exists(neu)) {
                    SpeicherTransaktion.sichereDatei(alt);
                    Files.move(neu, alt, StandardCopyOption.REPLACE_EXISTING);
                }
                Files.copy(ziel, neu, StandardCopyOption.REPLACE_EXISTING);
                anzahl++;
            } catch (IOException e) {
                LOG.warn("Boot-Backup für {} fehlgeschlagen.", datei.getName(), e);
            }
        }
        return anzahl;
    }
}
