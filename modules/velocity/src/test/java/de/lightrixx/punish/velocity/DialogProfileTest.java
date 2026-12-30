package de.lightrixx.punish.velocity;

import de.lightrixx.punish.net.DialogProfil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DialogProfileTest {
    @Test
    void filterBleibenSpielerbezogenUndUeberstehenNeustart(@TempDir Path ordner) {
        UUID id = UUID.randomUUID();
        var p = new DialogProfil("Fälle", "Stunden", 8, false, false, false, true, false, "Aktueller Server");
        new DialogProfile(ordner).speichern(id, p);
        var neu = new DialogProfile(ordner);
        assertEquals(p, neu.profil(id));
        assertFalse(neu.anzeigen(id, "report-neu"));
        assertFalse(neu.anzeigen(id, "chatfilter-treffer"));
        assertTrue(neu.anzeigen(id, "mute"));
        assertTrue(neu.anzeigen(UUID.randomUUID(), "report-neu"));
        assertThrows(IllegalArgumentException.class, () -> DialogProfil.lesen(p.kodiert().replace("|8|", "|999|")));
    }
}
