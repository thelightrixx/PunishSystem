package de.lightrixx.punish.bridge.gui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DialogWerteTest {
    @Test
    void nurUnterstuetzteServerOeffnenDialoge() {
        assertFalse(DialogWerte.unterstuetzt("1.21"));
        assertFalse(DialogWerte.unterstuetzt("1.21.5"));
        assertTrue(DialogWerte.unterstuetzt("1.21.8"));
        assertTrue(DialogWerte.unterstuetzt("1.21.11"));
        assertTrue(DialogWerte.unterstuetzt("26.1.2"));
    }

    @Test
    void auswahlBleibtImErlaubtenBereich() {
        assertEquals("23h", DialogWerte.dauer("Stunden", 23));
        assertEquals("52w", DialogWerte.dauer("Wochen", 52));
        assertThrows(IllegalArgumentException.class, () -> DialogWerte.dauer("Minuten", 60));
        assertThrows(IllegalArgumentException.class, () -> DialogWerte.dauer("Tage", 0));
        assertThrows(IllegalArgumentException.class, () -> DialogWerte.dauer("unbekannt", 1));
    }

    @Test
    void bearbeitenBehaeltDenServerAuchBeiKurzflags() {
        for (String name : java.util.List.of("lobby", "server", "survival-2")) {
            String flag = de.lightrixx.punish.model.ServerScope.server(name).alsFlag();
            assertEquals(name, DialogWerte.bereich(flag));
        }
        assertEquals("Global", DialogWerte.bereich("--global"));
    }

    @Test
    void freitextDarfKeineOptionenSetzen() {
        assertTrue(DialogWerte.grund("Spam im Lobby-Chat"));
        assertFalse(DialogWerte.grund("--global"));
        assertFalse(DialogWerte.grund("Spam --server=lobby trotz Warnung"));
        assertFalse(DialogWerte.grund("Spam -s"));
        assertFalse(DialogWerte.grund("Spam level=high"));
    }
}
