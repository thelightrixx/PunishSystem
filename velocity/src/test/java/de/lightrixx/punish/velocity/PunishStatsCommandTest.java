package de.lightrixx.punish.velocity;

import de.lightrixx.punish.command.PunishStatsCommand;
import de.lightrixx.punish.core.BefehlsSender;
import de.lightrixx.punish.core.Konfiguration;
import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.core.SpielerVerzeichnis;
import de.lightrixx.punish.model.HistoryEntry;
import de.lightrixx.punish.model.HistoryType;
import de.lightrixx.punish.model.ReportRecord;
import de.lightrixx.punish.model.ReportStatus;
import de.lightrixx.punish.service.HistoryService;
import de.lightrixx.punish.service.MessageService;
import de.lightrixx.punish.service.ProtectionService;
import de.lightrixx.punish.service.ReportService;
import de.lightrixx.punish.storage.PlayerCache;
import de.lightrixx.punish.util.TimeParser;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PunishStatsCommandTest {

    private static final long TAG = 24L * 60L * 60L * 1000L;

    private MessageService messageService;
    private HistoryService historyService;
    private PunishStatsCommand befehl;

    @BeforeEach
    void aufsetzen() {
        messageService = Mockito.mock(MessageService.class);
        historyService = Mockito.mock(HistoryService.class);
        var config = Mockito.mock(Konfiguration.class);
        var protection = Mockito.mock(ProtectionService.class);
        var playerCache = Mockito.mock(PlayerCache.class);
        var verzeichnis = Mockito.mock(SpielerVerzeichnis.class);
        when(messageService.komponenteOhnePraefix(anyString(), anyMap()))
                .thenReturn(Component.text("zeile"));
        befehl = new PunishStatsCommand(messageService, config, protection, playerCache,
                verzeichnis, historyService, Mockito.mock(ReportService.class), new TimeParser());
    }

    private static HistoryEntry eintrag(long id, HistoryType typ, String staff,
                                        long alterMillis) {
        return new HistoryEntry(id, typ, staff, "Steve", "Grund",
                System.currentTimeMillis() - alterMillis, null, true);
    }

    @Test
    void zeitraumFiltertAlteEintraegeUndAggregiertProStaff() {
        mitVerlauf(List.of(
                eintrag(1, HistoryType.BAN, "ModA", TAG),
                eintrag(2, HistoryType.MUTE, "ModB", TAG),
                eintrag(3, HistoryType.BAN, "ModA", 10 * TAG)));

        befehl.ausfuehren(Mockito.mock(BefehlsSender.class), new String[]{"7d"});

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> captor = ArgumentCaptor.forClass(Map.class);
        verify(messageService, Mockito.times(2)).komponenteOhnePraefix(
                eq(MessageKeys.PUNISH_STATS_ZEILE), captor.capture());
        List<Map<String, String>> zeilen = captor.getAllValues();
        assertEquals(2, zeilen.size());
        Map<String, String> erster = zeilen.getFirst();
        assertEquals("ModA", erster.get("staff"));
        assertEquals("1", erster.get("banns"));
        assertEquals("1", zeilen.get(1).get("mutes"));
    }

    @Test
    void ipBannsZaehlenWieAndereIpStrafenZurTeamstatistik() {
        mitVerlauf(List.of(
                eintrag(1, HistoryType.BAN_IP, "ModA", TAG),
                eintrag(2, HistoryType.IP_MUTE, "ModA", TAG),
                eintrag(3, HistoryType.IP_TIMEOUT, "ModA", TAG),
                eintrag(4, HistoryType.UNBAN_IP, "ModA", TAG)));

        befehl.ausfuehren(Mockito.mock(BefehlsSender.class), new String[]{"7d"});

        verify(messageService).komponenteOhnePraefix(eq(MessageKeys.PUNISH_STATS_ZEILE),
                eq(Map.of("staff", "ModA", "banns", "1", "mutes", "1", "timeouts", "1",
                        "warns", "0", "verstoesse", "0", "reports", "0")));
    }

    @Test
    void ungueltigerZeitraumMeldetFehler() {
        befehl.ausfuehren(Mockito.mock(BefehlsSender.class), new String[]{"7x", "ModA"});
        verify(messageService).senden(Mockito.any(), eq(MessageKeys.PUNISH_STATS_ZEITRAUM_UNGUELTIG),
                anyMap());
    }

    @Test
    void blockKopfEnthaeltPrefix() {
        var config = Mockito.mock(Konfiguration.class);
        when(config.praefix()).thenReturn("<dark_gray>[<red>PunishSystem<dark_gray>]");
        when(config.nachricht(MessageKeys.PUNISH_STATS_KOPF))
                .thenReturn("<gold>Team-Statistik <gray>(<white><zeitraum><gray>)");
        when(config.nachricht(MessageKeys.PUNISH_STATS_ZEILE))
                .thenReturn("<white><staff> <gray>| <white><banns> Bans");
        MessageService echteNachrichten = new MessageService(config);
        var echterBefehl = new PunishStatsCommand(echteNachrichten, config,
                Mockito.mock(ProtectionService.class), Mockito.mock(PlayerCache.class),
                Mockito.mock(SpielerVerzeichnis.class), historyService, null, new TimeParser());
        mitVerlauf(List.of(eintrag(1, HistoryType.BAN, "ModA", TAG)));
        BefehlsSender sender = Mockito.mock(BefehlsSender.class);
        when(sender.abstandsSchluessel()).thenReturn("test:prefix");

        echterBefehl.ausfuehren(sender, new String[]{"7d"});

        ArgumentCaptor<Component> captor = ArgumentCaptor.forClass(Component.class);
        verify(sender, Mockito.atLeastOnce()).nachricht(captor.capture());
        String kopf = captor.getAllValues().stream()
                .map(zeile -> MiniMessage.miniMessage().serialize(zeile))
                .filter(zeile -> zeile.contains("Team-Statistik"))
                .findFirst()
                .orElseThrow();
        assertTrue(kopf.contains("PunishSystem"), "Blockkopf ohne Prefix: " + kopf);
    }

    @Test
    void teilstandNenntFehlendeQuelleUndZeigtVorhandeneReports() {
        var config = Mockito.mock(Konfiguration.class);
        when(config.praefix()).thenReturn("PS");
        when(config.nachricht(MessageKeys.PUNISH_STATS_KOPF)).thenReturn("Übersicht %zeitraum%");
        when(config.nachricht(MessageKeys.PUNISH_STATS_ZEILE)).thenReturn("%staff% %banns% %reports%");
        var reports = Mockito.mock(ReportService.class);
        when(reports.alle()).thenReturn(List.of(new ReportRecord(1, UUID.randomUUID(), "Ziel", UUID.randomUUID(),
                "Spieler", "Grund", "lobby", 10L, ReportStatus.ERLEDIGT, "Team", 20L, "")));
        Mockito.doThrow(new IllegalStateException("Speicherfehler"))
                .when(historyService).fuerJedenSeit(Mockito.anyLong(), Mockito.any());
        var befehl = new PunishStatsCommand(new MessageService(config), config,
                Mockito.mock(ProtectionService.class), Mockito.mock(PlayerCache.class),
                Mockito.mock(SpielerVerzeichnis.class), historyService, reports, new TimeParser());
        var sender = Mockito.mock(BefehlsSender.class);
        when(sender.abstandsSchluessel()).thenReturn("test:teilstand");

        befehl.ausfuehren(sender, new String[]{"all"});

        var nachrichten = ArgumentCaptor.forClass(Component.class);
        verify(sender, Mockito.atLeastOnce()).nachricht(nachrichten.capture());
        var text = MiniMessage.miniMessage().serialize(Component.empty().children(nachrichten.getAllValues()));
        assertTrue(text.contains("Teilstand") && text.contains("Verlauf fehlt"), text);
        assertTrue(text.contains("Team unbekannt 1"), text);
    }
    private void mitVerlauf(List<HistoryEntry> eintraege) {
        Mockito.doAnswer(aufruf -> {
            long grenze = aufruf.getArgument(0);
            Consumer<HistoryEntry> auswertung = aufruf.getArgument(1);
            eintraege.stream().filter(e -> e.zeitstempel() >= grenze).forEach(auswertung);
            return null;
        }).when(historyService).fuerJedenSeit(Mockito.anyLong(), Mockito.any());
    }
}
