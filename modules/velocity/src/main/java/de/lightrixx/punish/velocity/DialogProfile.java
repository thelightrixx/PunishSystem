package de.lightrixx.punish.velocity;

import de.lightrixx.punish.net.DialogProfil;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

final class DialogProfile {
    private final Map<UUID, DialogProfil> profile = new ConcurrentHashMap<>();
    private final Path datei;

    DialogProfile(Path ordner) {
        datei = ordner.resolve("dialoge.properties");
        if (Files.notExists(datei)) { return; }
        var daten = new Properties();
        try (var in = Files.newInputStream(datei)) {
            daten.load(in);
            for (String id : daten.stringPropertyNames()) {
                profile.put(UUID.fromString(id), DialogProfil.lesen(daten.getProperty(id)));
            }
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalStateException("Fehler beim Laden von " + datei, e);
        }
    }

    boolean vorhanden(UUID id) {
        return profile.containsKey(id);
    }

    DialogProfil profil(UUID id) {
        return profile.getOrDefault(id, DialogProfil.STANDARD);
    }

    boolean anzeigen(UUID id, String typ) {
        var p = profil(id);
        if (typ.startsWith("report-")) { return p.reports(); }
        if (typ.startsWith("chatfilter-")) { return p.filter(); }
        return typ.startsWith("version-") || p.strafen();
    }

    synchronized void speichern(UUID id, DialogProfil profil) {
        Properties daten = new Properties();
        profile.forEach((uuid, p) -> daten.setProperty(uuid.toString(), p.kodiert()));
        daten.setProperty(id.toString(), profil.kodiert());
        try {
            Files.createDirectories(datei.getParent());
            Path temp = datei.resolveSibling("dialoge.properties.tmp");
            try (var out = Files.newOutputStream(temp)) {
                daten.store(out, "PunishSystem");
            }
            Files.move(temp, datei, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            profile.put(id, profil);
        } catch (IOException e) {
            throw new UncheckedIOException("Profil konnte nicht gespeichert werden.", e);
        }
    }
}
