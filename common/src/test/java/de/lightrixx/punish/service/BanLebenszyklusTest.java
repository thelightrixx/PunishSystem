package de.lightrixx.punish.service;

import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.core.SpielerVerzeichnis;
import de.lightrixx.punish.model.HistoryType;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.storage.BanRepository;
import de.lightrixx.punish.storage.IoExecutor;
import de.lightrixx.punish.storage.LogWriter;
import de.lightrixx.punish.storage.YamlSpeicher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.File;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BanLebenszyklusTest {
    private final UUID spieler = UUID.randomUUID();
    private final ServerScope lobby = ServerScope.server("lobby");
    private final IoExecutor io = new IoExecutor();
    private final ProtectionService schutz = mock(ProtectionService.class);
    private final HistoryService verlauf = mock(HistoryService.class);
    private final BroadcastService meldungen = mock(BroadcastService.class);
    private final BanKickHelper kick = mock(BanKickHelper.class);
    private BanService dienst;

    @BeforeEach
    void vorbereiten(@TempDir File daten) {
        dienst = new BanService(new BanRepository(daten, mock(YamlSpeicher.class), io),
                verlauf, meldungen, mock(LogWriter.class), schutz, kick, mock(SpielerVerzeichnis.class));
    }

    @AfterEach
    void schliessen() {
        assertTrue(io.herunterfahren(5, TimeUnit.SECONDS));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void dauerUndGeltungsbereichBleibenBeiDoppelterVergabeErhalten(boolean permanent) {
        assertTrue(permanent
                ? dienst.permabann(spieler, "Ziel", "Spam", "Team", lobby, " Lobby ", true)
                : dienst.bannen(spieler, "Ziel", 600_000L, "Spam", "Team", lobby, " Lobby ", true));
        var bann = dienst.finden(spieler, lobby).orElseThrow();
        assertEquals(permanent, bann.istPermanent());
        if (!permanent) {
            assertEquals(600_000L, bann.ablaufAm() - bann.erstelltAm());
        }
        assertTrue(dienst.istAktivGebanntFuer(spieler, "lobby"));
        assertFalse(dienst.istAktivGebanntFuer(spieler, "survival"));
        assertFalse(dienst.permabann(spieler, "Ziel", "Anders", "Team", lobby, "lobby"));
        assertEquals(bann, dienst.finden(spieler, lobby).orElseThrow());
        verify(verlauf).hinzufuegenDauerhaft(permanent ? HistoryType.PERMABANN : HistoryType.BAN,
                "Team", spieler, "Ziel", "Spam", bann.ablaufAm(), lobby, "lobby", true);
        verify(meldungen).senden(eq(permanent ? MessageKeys.BROADCAST_PERMABANN : MessageKeys.BROADCAST_BAN),
                anyMap(), eq(true));
        verifyNoMoreInteractions(meldungen, verlauf);
    }

    @Test
    void veralteteVorschauKannBearbeitetenBannNichtAufheben() {
        assertTrue(dienst.bannen(spieler, "Ziel", 600_000L, "Alt", "Team", lobby, "lobby"));
        var alt = dienst.finden(spieler, lobby).orElseThrow();
        var neu = dienst.bearbeitenPermanent(spieler, "Ziel", "Neu", "Team", lobby, "lobby", false, alt)
                .orElseThrow();
        assertTrue(dienst.aufheben(alt, "Ziel", "Team", "lobby", false, null).isEmpty());
        assertTrue(dienst.bearbeiten(spieler, "Ziel", 80_000L, "Veraltet", "Team", lobby, "lobby", false, alt)
                .isEmpty());
        assertEquals(neu, dienst.finden(spieler, lobby).orElseThrow());
        var zeitbann = dienst.bearbeiten(spieler, "Ziel", 80_000L, null, "Team", lobby, "lobby", false, neu)
                .orElseThrow();
        assertEquals("Neu", zeitbann.grund());
        assertEquals(80_000L, zeitbann.ablaufAm() - zeitbann.erstelltAm());
        assertTrue(dienst.entbannen(spieler, "Ziel", "Team", lobby, "lobby"));
        assertTrue(dienst.finden(spieler, lobby).isEmpty());
    }

    @Test
    void massenaufhebungBrauchtPassendeFreigabeUndRespektiertDenServer() {
        var anderer = ServerScope.server("survival");
        assertTrue(dienst.permabann(spieler, "Ziel", "A", "Team", lobby, "lobby"));
        assertTrue(dienst.permabann(spieler, "Ziel", "B", "Team", anderer, "lobby"));
        assertTrue(dienst.entbannenAlle("Grund", "Team", "lobby", lobby, false,
                liste -> liste.size() == 2).isEmpty());
        assertTrue(dienst.finden(spieler, lobby).isPresent());
        assertEquals(1, dienst.entbannenAlle("Grund", "Team", "lobby", lobby));
        assertTrue(dienst.finden(spieler, lobby).isEmpty());
        assertTrue(dienst.finden(spieler, anderer).isPresent());
        assertEquals(1, dienst.entbannenAlle("Grund", "Team"));
        assertEquals(0, dienst.entbannenAlle("Grund", "Team"));
    }

    @Test
    void schutzfehlerUndUeberlaufErzeugenKeineStrafe() {
        assertFalse(dienst.bannen(spieler, "Ziel", Long.MAX_VALUE, "Spam", "Team"));
        assertFalse(dienst.bannen(spieler, "Ziel", 0L, "Spam", "Team"));
        when(schutz.istGeschuetzt(spieler, ProtectionService.IgnoreTyp.BAN))
                .thenThrow(new IllegalStateException("Keine Verbindung"));
        assertFalse(dienst.permabann(spieler, "Ziel", "Spam", "Team"));
        assertFalse(dienst.bannen(spieler, "Ziel", 600_000L, "Spam", "Team"));
        assertTrue(dienst.alleBannsFuerTab().isEmpty());
        verifyNoInteractions(verlauf, kick, meldungen);
    }
}
