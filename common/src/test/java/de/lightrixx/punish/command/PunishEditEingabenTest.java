package de.lightrixx.punish.command;

import de.lightrixx.punish.util.TimeParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PunishEditEingabenTest {

    private final PunishEditEingaben eingaben = new PunishEditEingaben(new TimeParser());

    @Test
    void expliziteUngueltigeDauerWirdGemeldet() {
        var felder = eingaben.parseFelder(
                new String[]{"Ziel", "1", "grund=Neu", "dauer=irgendwann"}, 2);

        assertTrue(felder.dauerUngueltig());
        assertEquals("irgendwann", felder.dauerRoh());
        assertEquals("Neu", felder.grund());
    }

    @Test
    void daueraehnlicherGrundBleibtOhneExplizitesFeldGrund() {
        var felder = eingaben.parseFelder(
                new String[]{"Ziel", "1", "2fa Verstoß"}, 2);

        assertFalse(felder.dauerUngueltig());
        assertEquals("2fa Verstoß", felder.grund());
    }

    @Test
    void gueltigeDauerWirdAlsMillisUebernommen() {
        var felder = eingaben.parseFelder(
                new String[]{"Ziel", "1", "dauer=1h30m", "grund=Neu"}, 2);

        assertEquals(90L * 60_000L, felder.dauerMillis());
        assertFalse(felder.dauerUngueltig());
        assertEquals("Neu", felder.grund());
    }
}
