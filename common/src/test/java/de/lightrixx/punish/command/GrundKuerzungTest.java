package de.lightrixx.punish.command;

import de.lightrixx.punish.model.NoteRecord;
import de.lightrixx.punish.model.WarnRecord;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GrundKuerzungTest {

    private static final String EMOJI = "\uD83D\uDE00";

    @Test
    void grundKuerzungZerschneidetKeinSurrogatpaar() {
        String zuLang = "x".repeat(255) + EMOJI + "y";

        assertTrue(PunishCommand.wurdeGekuerzt(zuLang));

        String gekuerzt = PunishCommand.normalisiereGrund(zuLang);
        assertEquals(256, gekuerzt.codePointCount(0, gekuerzt.length()));
        assertEquals(257, gekuerzt.length());
        assertEquals("x".repeat(255) + EMOJI, gekuerzt);
        assertTrue(Character.isLowSurrogate(gekuerzt.charAt(gekuerzt.length() - 1)));
    }

    @Test
    void grundMitGenauMaximalenCodepointsBleibtUnveraendert() {
        String eingabe = EMOJI.repeat(256);

        assertFalse(PunishCommand.wurdeGekuerzt(eingabe));
        assertEquals(eingabe, PunishCommand.normalisiereGrund(eingabe));
    }

    @Test
    void asciiGrenzeBleibtBei256Zeichen() {
        String gekuerzt = PunishCommand.normalisiereGrund("x".repeat(300));

        assertEquals(256, gekuerzt.length());
    }

    @Test
    void notizVorschauZerschneidetKeinSurrogatpaar() {
        NoteRecord notiz = new NoteRecord(1, "Ziel", EMOJI.repeat(50), "Mod", 1L);

        String vorschau = PunishNoteCommand.vorschau(notiz);

        assertEquals(41, vorschau.codePointCount(0, vorschau.length()));
        assertTrue(Character.isLowSurrogate(vorschau.charAt(vorschau.length() - 2)));
        assertTrue(vorschau.endsWith("…"));
    }

    @Test
    void warnVorschauZerschneidetKeinSurrogatpaar() {
        WarnRecord warn = new WarnRecord(1, "Ziel", EMOJI.repeat(50), "Mod", 1L);

        String vorschau = WarnCommand.vorschau(warn);

        assertEquals(41, vorschau.codePointCount(0, vorschau.length()));
        assertTrue(Character.isLowSurrogate(vorschau.charAt(vorschau.length() - 2)));
        assertTrue(vorschau.endsWith("…"));
    }
}
