package de.lightrixx.punish.command;

import de.lightrixx.punish.core.AuftragsPlaner;
import de.lightrixx.punish.core.BefehlsSender;
import de.lightrixx.punish.core.Konfiguration;
import de.lightrixx.punish.core.SpielerVerzeichnis;
import de.lightrixx.punish.model.BanRecord;
import de.lightrixx.punish.model.CachedPlayer;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.service.*;
import de.lightrixx.punish.storage.BanRepository;
import de.lightrixx.punish.storage.LogWriter;
import de.lightrixx.punish.storage.PlayerCache;
import de.lightrixx.punish.util.TimeParser;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BefehlszeitpunktTest {
    private final UUID uuid = UUID.randomUUID();
    private final Konfiguration config = mock(Konfiguration.class);
    private final MessageService texte = mock(MessageService.class);
    private final ProtectionService schutz = mock(ProtectionService.class);
    private final PlayerCache spieler = mock(PlayerCache.class);
    private final SpielerVerzeichnis verzeichnis = mock(SpielerVerzeichnis.class);
    private final BefehlsSender sender = mock(BefehlsSender.class);
    private final BanService banns = mock(BanService.class);

    private final BanRepository speicher = mock(BanRepository.class);

    private BanService dienst() {
        when(config.standardScope()).thenReturn(ServerScope.global());
        when(sender.hatRecht(anyString())).thenReturn(true);
        when(sender.name()).thenReturn("Team");
        when(texte.komponente(anyString(), anyMap())).thenReturn(net.kyori.adventure.text.Component.empty());
        return new BanService(speicher, mock(HistoryService.class), mock(BroadcastService.class),
                mock(LogWriter.class), schutz, mock(BanKickHelper.class), verzeichnis);
    }

    @Test
    void banAllBindetAuswahlUndVerbrauchtVorschau() {
        when(config.bestaetigungBanAll()).thenReturn(true);
        when(config.banMaxMinuten()).thenReturn(100L);
        var befehl = new BanAllCommand(texte, config, schutz, spieler, dienst(),
                new TimeParser(), mock(AuftragsPlaner.class), verzeichnis);
        var ziel = new de.lightrixx.punish.core.OnlineSpieler(uuid, "Alex", "", false);
        when(verzeichnis.onlineSpieler()).thenReturn(java.util.List.of(ziel));
        String[] vorschau = {"1h", "Grund"};
        String[] ja = {"1h", "confirm", "Grund"};
        befehl.ausfuehren(sender, ja);
        befehl.ausfuehren(sender, vorschau);
        when(verzeichnis.onlineSpieler()).thenReturn(java.util.List.of());
        befehl.ausfuehren(sender, ja);
        verify(speicher, never()).bannenAlleWennFrei(any());
        when(verzeichnis.onlineSpieler()).thenReturn(java.util.List.of(ziel));
        befehl.ausfuehren(sender, vorschau);
        befehl.ausfuehren(sender, ja);
        befehl.ausfuehren(sender, ja);
        verify(speicher).bannenAlleWennFrei(argThat(liste -> liste.size() == 1
                && liste.iterator().next().spielerUuid().equals(uuid)));
    }

    @Test
    void pardonAllErkenntErsatzMitSelberUuidUndSelbemScope() {
        when(config.bestaetigungPardonAll()).thenReturn(true);
        var befehl = new PardonAllCommand(texte, config, schutz, spieler, dienst(),
                mock(AuftragsPlaner.class), verzeichnis);
        String[] vorschau = {"Grund"};
        String[] ja = {"confirm", "Grund"};
        when(speicher.alle()).thenReturn(java.util.List.of(ban("alt")));
        befehl.ausfuehren(sender, vorschau);
        when(speicher.alle()).thenReturn(java.util.List.of(ban("neu")));
        befehl.ausfuehren(sender, ja);
        verify(speicher, never()).alleEntbannen();
        befehl.ausfuehren(sender, vorschau);
        befehl.ausfuehren(sender, ja);
        befehl.ausfuehren(sender, ja);
        verify(speicher).alleEntbannen();
    }

    @Test
    void kickAllOhnePassendeVorschauTrenntNiemanden() {
        dienst();
        when(config.bestaetigungKickAll()).thenReturn(true);
        when(verzeichnis.darfDirektAusfuehren()).thenReturn(true);
        var ziel = new de.lightrixx.punish.core.OnlineSpieler(uuid, "Alex", "", false);
        when(verzeichnis.onlineSpieler()).thenReturn(java.util.List.of(ziel));
        var kicks = new KickService(config, mock(HistoryService.class), mock(BroadcastService.class),
                mock(LogWriter.class), schutz, verzeichnis);
        var befehl = new KickAllCommand(texte, config, schutz, spieler, kicks, verzeichnis);
        befehl.ausfuehren(sender, new String[]{"confirm", "Grund"});
        verify(verzeichnis, never()).trennen(any(), any());
        befehl.ausfuehren(sender, new String[]{"Grund"});
        befehl.ausfuehren(sender, new String[]{"confirm", "Grund"});
        verify(verzeichnis).trennen(eq(uuid), any());
    }

    @Test
    void bestaetigungVerbrauchtNurDiePassendeVorschau() {
        var befehl = new BanAllCommand(texte, config, schutz, spieler, banns,
                new TimeParser(), mock(AuftragsPlaner.class), verzeichnis);
        when(sender.hatRecht(anyString())).thenReturn(true);
        String[] vorschau = {"1h", "Grund"};
        String[] bestaetigung = {"1h", "confirm", "Grund"};
        var scope = ServerScope.global();
        var gruppe = java.util.List.of(uuid);
        var andere = java.util.List.of(UUID.randomUUID());
        assertFalse(befehl.massenFreigegeben(sender, vorschau, scope, false, "Grund", gruppe));
        assertFalse(befehl.massenFreigegeben(sender, bestaetigung, scope, false, "Grund", andere));
        assertFalse(befehl.massenFreigegeben(sender, vorschau, scope, false, "Grund", gruppe));
        assertFalse(befehl.massenFreigegeben(sender, bestaetigung, ServerScope.server("lobby"), false, "Grund", gruppe));
        assertFalse(befehl.massenFreigegeben(sender, vorschau, scope, false, "Grund", gruppe));
        org.junit.jupiter.api.Assertions.assertTrue(
                befehl.massenFreigegeben(sender, bestaetigung, scope, false, "Grund", gruppe));
        assertFalse(befehl.massenFreigegeben(sender, bestaetigung, scope, false, "Grund", gruppe));
    }

    @Test
    void ersatzbannWirdNachWartenderSchutzpruefungNichtBearbeitet() {
        var original = ban("Original");
        var ersatz = ban("Ersatz");
        when(banns.finden(uuid, ServerScope.global())).thenReturn(Optional.of(original), Optional.of(ersatz));
        when(sender.hatRecht(anyString())).thenReturn(true);
        when(schutz.pruefeSchutzSofort(uuid, ProtectionService.IgnoreTyp.BAN))
                .thenReturn(Optional.of(ProtectionService.SchutzErgebnis.NICHT_GESCHUETZT));
        edit().ausfuehren(sender, new String[]{"ban", "Alex", "grund=Korrektur", "--global"});
        assertKeineBearbeitung();
    }

    @Test
    void waehrendAntwortDerSchutzpruefungEntzogenesRechtStopptEdit() {
        when(banns.finden(uuid, ServerScope.global())).thenReturn(Optional.of(ban("Original")));
        var recht = new AtomicBoolean(true);
        when(sender.hatRecht(anyString())).thenAnswer(aufruf -> recht.get());
        when(schutz.pruefeSchutzSofort(uuid, ProtectionService.IgnoreTyp.BAN)).thenAnswer(aufruf -> {
            recht.set(false);
            return Optional.of(ProtectionService.SchutzErgebnis.NICHT_GESCHUETZT);
        });
        edit().ausfuehren(sender, new String[]{"ban", "Alex", "grund=Korrektur", "--global"});
        assertKeineBearbeitung();
    }

    private PunishEditCommand edit() {
        when(config.standardScope()).thenReturn(ServerScope.global());
        when(spieler.istFrischeNamensZuordnung("Alex")).thenReturn(true);
        when(spieler.findenNachName("Alex")).thenReturn(Optional.of(
                new CachedPlayer(uuid, "Alex", "unbekannt", System.currentTimeMillis())));
        return new PunishEditCommand(texte, config, schutz, spieler, mock(VerstossService.class),
                mock(WarnService.class), mock(NoteService.class), banns, mock(MuteService.class),
                mock(TimeoutService.class), mock(IpBanService.class), mock(IpMuteService.class),
                mock(IpTimeoutService.class), new TimeParser(), mock(AuftragsPlaner.class), verzeichnis);
    }

    private BanRecord ban(String grund) {
        return new BanRecord(uuid, "Alex", grund, "Team", 1L, null, false, ServerScope.global());
    }

    private void assertKeineBearbeitung() {
        assertFalse(mockingDetails(banns).getInvocations().stream()
                .anyMatch(aufruf -> aufruf.getMethod().getName().startsWith("bearbeiten")));
    }
}
