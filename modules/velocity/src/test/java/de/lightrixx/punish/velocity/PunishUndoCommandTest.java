package de.lightrixx.punish.velocity;

import de.lightrixx.punish.command.PunishCommand;
import de.lightrixx.punish.command.PunishUndoCommand;
import de.lightrixx.punish.core.BefehlsSender;
import de.lightrixx.punish.core.Konfiguration;
import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.core.SpielerVerzeichnis;
import de.lightrixx.punish.model.HistoryEntry;
import de.lightrixx.punish.model.HistoryType;
import de.lightrixx.punish.service.HistoryService;
import de.lightrixx.punish.service.MessageService;
import de.lightrixx.punish.service.ProtectionService;
import de.lightrixx.punish.service.WarnService;
import de.lightrixx.punish.storage.PlayerCache;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.AdditionalMatchers;
import org.mockito.Mockito;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PunishUndoCommandTest {

    private static final java.util.UUID STEVE = java.util.UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final java.util.UUID ALEX = java.util.UUID.fromString("00000000-0000-0000-0000-000000000002");

    private MessageService messageService;
    private HistoryService historyService;
    private BefehlsSender sender;
    private PunishCommand pardon;
    private PunishCommand unmute;
    private PunishCommand warn;
    private PlayerCache playerCache;
    private WarnService warnService;
    private PunishUndoCommand befehl;

    @BeforeEach
    void aufsetzen() {
        messageService = Mockito.mock(MessageService.class);
        historyService = Mockito.mock(HistoryService.class);
        when(historyService.schluesselFuer(any())).thenAnswer(a -> java.util.Optional.of(
                ((HistoryEntry) a.getArgument(0)).ziel().equals("Alex") ? ALEX : STEVE));
        when(historyService.findeSpielerHistory(any(), org.mockito.ArgumentMatchers.anyInt()))
                .thenAnswer(a -> historyService.findeAlle().stream().filter(e ->
                        (e.ziel().equals("Alex") ? ALEX : STEVE).equals(a.getArgument(0))).toList());
        var config = Mockito.mock(Konfiguration.class);
        var protection = Mockito.mock(ProtectionService.class);
        playerCache = Mockito.mock(PlayerCache.class);
        var verzeichnis = Mockito.mock(SpielerVerzeichnis.class);
        warnService = Mockito.mock(WarnService.class);
        sender = Mockito.mock(BefehlsSender.class);
        pardon = Mockito.mock(PunishCommand.class);
        unmute = Mockito.mock(PunishCommand.class);
        warn = Mockito.mock(PunishCommand.class);

        when(sender.name()).thenReturn("ModA");
        when(sender.hatRecht(anyString())).thenReturn(true);
        when(pardon.hatRecht(any(), any())).thenReturn(true);
        when(unmute.hatRecht(any(), any())).thenReturn(true);
        when(warn.hatRecht(any(), any())).thenReturn(true);

        Map<String, PunishCommand> ziele = new LinkedHashMap<>();
        ziele.put("pardon", pardon);
        ziele.put("unmute", unmute);
        ziele.put("warn", warn);
        befehl = new PunishUndoCommand(messageService, config, protection, playerCache,
                verzeichnis, historyService, warnService, ziele);
    }

    private static HistoryEntry eintrag(long id, HistoryType typ, String ausfuehrer, String ziel,
                                        String grund) {
        return new HistoryEntry(id, typ, ausfuehrer, ziel, grund,
                System.currentTimeMillis(), null, true);
    }

    @Test
    void banWirdUeberPardonZurueckgenommen() {
        when(historyService.findeAlle())
                .thenReturn(List.of(eintrag(1, HistoryType.BAN, "ModA", "Steve", "Cheating")));

        befehl.ausfuehren(sender, new String[0]);

        verify(pardon).ausfuehren(org.mockito.ArgumentMatchers.argThat(s -> s != sender
                && s.name().equals(sender.name()) && s.istSpieler() == sender.istSpieler()
                && java.util.Objects.equals(s.spielerUuid(), sender.spielerUuid())),
                AdditionalMatchers.aryEq(new String[]{STEVE.toString(), "--unbekannt"}));
        verify(warn, never()).ausfuehren(any(), any());
    }

    @Test
    void fremdeAktionWirdNichtZurueckgenommen() {
        when(historyService.findeAlle())
                .thenReturn(List.of(eintrag(1, HistoryType.BAN, "ModB", "Steve", "Cheating")));

        befehl.ausfuehren(sender, new String[0]);

        verify(messageService).senden(eq(sender), eq(MessageKeys.PUNISH_UNDO_KEINE), anyMap());
        verify(pardon, never()).ausfuehren(any(), any());
    }

    @Test
    void kickIstNichtUmkehrbar() {
        when(historyService.findeAlle())
                .thenReturn(List.of(eintrag(1, HistoryType.KICK, "ModA", "Steve", "AFK")));

        befehl.ausfuehren(sender, new String[0]);

        verify(messageService).senden(eq(sender), eq(MessageKeys.PUNISH_UNDO_NICHT), anyMap());
        verify(pardon, never()).ausfuehren(any(), any());
    }

    @Test
    void fehlendesZielRechtBlockiertDelegation() {
        when(historyService.findeAlle())
                .thenReturn(List.of(eintrag(1, HistoryType.BAN, "ModA", "Steve", "Cheating")));
        when(pardon.hatRecht(any(), any())).thenReturn(false);

        befehl.ausfuehren(sender, new String[0]);

        verify(messageService).senden(sender, MessageKeys.KEIN_RECHT);
        verify(pardon, never()).ausfuehren(any(), any());
    }

    @Test
    void neuesteAktionGewinnt() {
        when(historyService.findeAlle()).thenReturn(List.of(
                eintrag(1, HistoryType.BAN, "ModA", "Steve", "Cheating"),
                eintrag(2, HistoryType.MUTE, "ModA", "Alex", "Spam")));

        befehl.ausfuehren(sender, new String[0]);

        verify(unmute).ausfuehren(org.mockito.ArgumentMatchers.argThat(s -> s != sender
                && s.name().equals(sender.name()) && s.istSpieler() == sender.istSpieler()
                && java.util.Objects.equals(s.spielerUuid(), sender.spielerUuid())),
                AdditionalMatchers.aryEq(new String[]{ALEX.toString(), "--unbekannt"}));
    }

    @Test
    void spielerFilterWaehltPassendeAktion() {
        when(historyService.findeAlle()).thenReturn(List.of(
                eintrag(1, HistoryType.BAN, "ModA", "Steve", "Cheating"),
                eintrag(2, HistoryType.BAN, "ModA", "Alex", "Spam")));

        befehl.ausfuehren(sender, new String[]{"Steve"});

        verify(pardon).ausfuehren(org.mockito.ArgumentMatchers.argThat(s -> s != sender
                && s.name().equals(sender.name()) && s.istSpieler() == sender.istSpieler()
                && java.util.Objects.equals(s.spielerUuid(), sender.spielerUuid())),
                AdditionalMatchers.aryEq(new String[]{STEVE.toString(), "--unbekannt"}));
    }
    @Test
    void undoBehaeltUrspruenglichenServerScope() {
        when(historyService.findeAlle()).thenReturn(List.of(new HistoryEntry(
                1L, HistoryType.BAN, "ModA", "Steve", "Test", System.currentTimeMillis(),
                null, true, "survival", "lobby")));
        befehl.ausfuehren(sender, new String[0]);
        verify(pardon).ausfuehren(org.mockito.ArgumentMatchers.argThat(s -> s != sender
                && s.name().equals(sender.name()) && s.istSpieler() == sender.istSpieler()
                && java.util.Objects.equals(s.spielerUuid(), sender.spielerUuid())),
                AdditionalMatchers.aryEq(new String[]{STEVE.toString(), "--survival"}));
    }

    @Test
    void undoWaehltBeiGleichemGrundKeineVerwarnungEinesAnderenModerators() {
        var uuid = STEVE;
        var eintrag = eintrag(1L, HistoryType.WARN_ADD, "ModA", "Steve", "Spam");
        when(historyService.findeAlle()).thenReturn(List.of(eintrag));
        when(playerCache.istFrischeNamensZuordnung("Steve")).thenReturn(true);
        when(playerCache.finden(uuid)).thenReturn(java.util.Optional.of(
                new de.lightrixx.punish.model.CachedPlayer(uuid, "Steve", "unbekannt", eintrag.zeitstempel())));
        when(warnService.findeWarns(uuid)).thenReturn(List.of(
                new de.lightrixx.punish.model.WarnRecord(2, "Steve", "Spam", "ModB", eintrag.zeitstempel()),
                new de.lightrixx.punish.model.WarnRecord(1, "Steve", "Spam", "ModA", eintrag.zeitstempel() - 10L)));

        befehl.ausfuehren(sender, new String[0]);

        verify(warn).ausfuehren(org.mockito.ArgumentMatchers.argThat(s -> s != sender
                && s.name().equals(sender.name()) && s.istSpieler() == sender.istSpieler()
                && java.util.Objects.equals(s.spielerUuid(), sender.spielerUuid())), AdditionalMatchers.aryEq(new String[]{"delete", STEVE.toString(), "1"}));
    }
}
