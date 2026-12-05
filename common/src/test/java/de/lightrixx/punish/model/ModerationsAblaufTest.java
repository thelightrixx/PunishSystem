package de.lightrixx.punish.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ModerationsAblaufTest {

    @Test
    void gueltigkeitEndetExaktUndOhneUeberlauf() {
        var warn = new WarnRecord(1, "Steve", "Test", "Mod", 1000);
        var verstoss = new VerstossRecord(1, "Steve", "Test", "Mod", 1000);
        for (long jetzt : new long[]{1099, 1100, Long.MAX_VALUE}) {
            assertEquals(jetzt < 1100, warn.istAktiv(jetzt, 100));
            assertEquals(jetzt < 1100, verstoss.istAktiv(jetzt, 100));
            assertTrue(warn.istAktiv(jetzt, 0));
            assertTrue(verstoss.istAktiv(jetzt, 0));
            assertTrue(warn.istAktiv(jetzt, Long.MAX_VALUE));
            assertTrue(verstoss.istAktiv(jetzt, Long.MAX_VALUE));
        }
    }
}
