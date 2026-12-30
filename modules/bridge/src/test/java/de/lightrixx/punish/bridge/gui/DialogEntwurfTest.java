package de.lightrixx.punish.bridge.gui;

import de.lightrixx.punish.bridge.gui.GuiSitzung.Aktion;
import de.lightrixx.punish.net.DialogProfil;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DialogEntwurfTest {
    @Test
    void vorschauZeigtWirkungUndBefehlNurAufWunsch() {
        var d = new DialogEntwurf("Alex", Aktion.MUTE, "Minuten");
        d.eingabe.grund("Spam");
        d.eingabe.scope("--survival");
        assertTrue(d.regler("Minuten", 30));
        assertEquals("", d.pruefen());
        String klartext = d.vorschau(DialogProfil.STANDARD.details());
        assertTrue(klartext.contains("Stummschalten"));
        assertTrue(klartext.contains("30 Minuten"));
        assertTrue(klartext.contains("survival"));
        assertFalse(klartext.contains("/mute"));
        assertTrue(d.vorschau(true).endsWith("/mute Alex 30m Spam --survival"));
        assertEquals(klartext, d.vorschau(false));
    }

    @Test
    void erweiterteDauerUndRueckkehrZumReglerErhaltenDieEingaben() {
        var d = new DialogEntwurf("Alex", Aktion.BAN, "Tage");
        d.eingabe.grund("Griefing");
        d.regler("Tage", 7);
        d.freieZeit("1d12h");
        d.eingabe.silent(true);
        assertEquals("", d.pruefen());
        assertTrue(d.vorschau(true).endsWith("/ban Alex 1d12h Griefing --global -s"));
        assertThrows(IllegalArgumentException.class, () -> d.freieZeit("1h --lobby"));
        d.freieZeit("");
        assertEquals("", d.pruefen());
        assertTrue(d.vorschau(true).endsWith("/ban Alex 7d Griefing --global -s"));
    }

    @Test
    void vorlagenSetzenDieDauerNurWennVorgegeben() {
        var d = new DialogEntwurf("Alex", Aktion.MUTE, "Minuten");
        d.vorlage("Spam", "1h30m");
        assertEquals("1h30m", d.frei());
        d.vorlage("Werbung", "1h");
        assertEquals("", d.frei());
        d.vorlage("Chatwerbung", "");
        assertEquals("", d.pruefen());
        assertTrue(d.vorschau(false).contains("1 Stunde"));
        assertEquals("mute Alex 1h Chatwerbung --global", d.eingabe.baueZeile());
    }

    @Test
    void einheitenwechselFordertNurBeiKuerzungEineNeueEingabe() {
        var d = new DialogEntwurf("Alex", Aktion.MUTE, "Minuten");
        assertFalse(d.regler("Stunden", 30));
        assertEquals(23, d.wert());
        assertTrue(d.regler("Minuten", 10));
        assertThrows(IllegalArgumentException.class, () -> d.regler("Tage", 100));
    }

    @Test
    void warnungHatKeineDauerUndDerGrundKannKeineOptionenSetzen() {
        var d = new DialogEntwurf("Alex", Aktion.WARN, "Tage");
        assertFalse(d.pruefen().isEmpty());
        d.eingabe.grund("Spam -s");
        assertFalse(d.pruefen().isEmpty());
        d.eingabe.grund("Spam");
        assertEquals("", d.pruefen());
        assertFalse(d.vorschau(false).contains("Dauer"));
        assertTrue(d.vorschau(true).endsWith("/warn add Alex Spam"));
    }
}
