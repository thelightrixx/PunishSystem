package de.lightrixx.punish.velocity;

import de.lightrixx.punish.command.PardonCommand;
import de.lightrixx.punish.command.PunishUndoCommand;
import de.lightrixx.punish.core.AuftragsPlaner;
import de.lightrixx.punish.core.BefehlsSender;
import de.lightrixx.punish.core.Konfiguration;
import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.core.OfflineVerzeichnis;
import de.lightrixx.punish.core.SpielerVerzeichnis;
import de.lightrixx.punish.model.BanRecord;
import de.lightrixx.punish.model.CachedPlayer;
import de.lightrixx.punish.model.HistoryEreignis;
import de.lightrixx.punish.model.HistoryType;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.model.VerstossStufe;
import de.lightrixx.punish.service.AutoBannService;
import de.lightrixx.punish.service.BanKickHelper;
import de.lightrixx.punish.service.BanService;
import de.lightrixx.punish.service.BroadcastService;
import de.lightrixx.punish.service.HistoryService;
import de.lightrixx.punish.service.MessageService;
import de.lightrixx.punish.service.ProtectionService;
import de.lightrixx.punish.service.VerstossService;
import de.lightrixx.punish.service.WarnService;
import de.lightrixx.punish.storage.BanRepository;
import de.lightrixx.punish.storage.HistoryRepository;
import de.lightrixx.punish.storage.IoExecutor;
import de.lightrixx.punish.storage.LogWriter;
import de.lightrixx.punish.storage.PlayerCache;
import de.lightrixx.punish.storage.VerstossRepository;
import de.lightrixx.punish.storage.WarnRepository;
import de.lightrixx.punish.util.TimeParser;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SanktionenRegressionTest {
    @TempDir File daten;
    private final UUID spieler = UUID.randomUUID();
    private final ServerScope scope = ServerScope.unbekannt();
    private final IoExecutor io = new IoExecutor();
    private final SnakeYamlSpeicher yaml = new SnakeYamlSpeicher();
    private final Konfiguration config = mock(Konfiguration.class);
    private final ProtectionService schutz = mock(ProtectionService.class);
    private final SpielerVerzeichnis online = mock(SpielerVerzeichnis.class);
    private final AuftragsPlaner planer = mock(AuftragsPlaner.class);
    private final MessageService nachricht = mock(MessageService.class);
    private final BroadcastService broadcast = mock(BroadcastService.class);
    private final List<HistoryEreignis> ereignisse = new ArrayList<>();
    private BanRepository bannRepo;
    private BanService bann;
    private VerstossRepository verstossRepo;
    private VerstossService verstoss;
    private HistoryService history;
    private WarnService warn;

    @BeforeEach void vorbereiten() {
        when(config.limitSnapshot()).thenReturn(new Konfiguration.LimitSnapshot(3, "7d"));
        when(config.standardScope()).thenReturn(ServerScope.global());
        when(config.serverName()).thenReturn("unbekannt");
        when(config.standardGrund(anyString())).thenReturn("Automatisch %anzahl% %grund%");
        when(config.verstossStufenPunkte(any())).thenAnswer(a -> a.getArgument(0, VerstossStufe.class).standardPunkte());
        when(config.verstossStufenDauerMillis(any())).thenAnswer(a -> a.getArgument(0, VerstossStufe.class).standardDauerMillis());
        when(planer.istGeschlossen()).thenReturn(true);
        when(online.darfDirektAusfuehren()).thenReturn(true);
        LogWriter log = mock(LogWriter.class);
        BanKickHelper kick = mock(BanKickHelper.class);
        history = new HistoryService(new HistoryRepository(daten, yaml, io));
        history.ereignisBeobachterHinzufuegen(ereignisse::add);
        bannRepo = new BanRepository(daten, yaml, io);
        bann = new BanService(bannRepo, history, broadcast, log, schutz, kick, online);
        verstossRepo = new VerstossRepository(daten, yaml, io);
        AutoBannService auto = new AutoBannService(planer, bannRepo, config, new TimeParser(),
                history, broadcast, log, schutz, verstossRepo, nachricht, kick, online);
        verstoss = new VerstossService(verstossRepo, bann, auto, config, history, broadcast, log, nachricht, planer, schutz, online);
        warn = new WarnService(new WarnRepository(daten, yaml, io), history, broadcast, log, nachricht, planer, online);
        warn.mitEskalation(config, verstoss);
    }

    @AfterEach void schliessen() {
        assertTrue(io.herunterfahren(10, TimeUnit.SECONDS));
    }

    @Test void abgewiesenerErstloginBleibtNachNeustartOhneIpAufhebbar() {
        var cache = new PlayerCache(daten, yaml, io, mock(OfflineVerzeichnis.class));
        UUID vorab = UUID.nameUUIDFromBytes("OfflinePlayer:Probe".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        cache.aktualisieren(new CachedPlayer(vorab, "Probe", "unbekannt", System.currentTimeMillis()));
        assertTrue(bann.permabann(vorab, "Probe", "Grund", "Mod", ServerScope.global(), "lobby"));
        var client = mock(com.velocitypowered.api.proxy.Player.class);
        when(client.getUniqueId()).thenReturn(spieler);
        when(client.getUsername()).thenReturn("Probe");
        when(client.getRemoteAddress()).thenReturn(new java.net.InetSocketAddress("192.0.2.1", 5555));
        var listener = new StrafListener(mock(com.velocitypowered.api.proxy.ProxyServer.class),
                mock(org.slf4j.Logger.class), cache, bann, mock(de.lightrixx.punish.service.IpBanService.class),
                mock(de.lightrixx.punish.service.TimeoutService.class), mock(de.lightrixx.punish.service.MuteService.class),
                mock(AutoBannService.class), mock(VelocityKonfiguration.class), nachricht, planer, bannRepo,
                mock(BrueckenKanal.class));
        var event = new com.velocitypowered.api.event.connection.LoginEvent(client);
        listener.onLogin(event);
        assertFalse(event.getResult().isAllowed());
        var neu = new PlayerCache(daten, yaml, io, mock(OfflineVerzeichnis.class));
        neu.laden();
        assertEquals(spieler, neu.findenNachName("Probe").orElseThrow().uuid());
        assertEquals("unbekannt", neu.finden(spieler).orElseThrow().letzteIp());
        assertTrue(bann.finden(spieler, ServerScope.global()).isPresent());
        var pardon = new PardonCommand(nachricht, config, schutz, neu, bann, planer, online);
        var mod = mock(BefehlsSender.class);
        when(mod.name()).thenReturn("Mod");
        pardon.ausfuehren(mod, new String[]{"Probe", "--global"});
        assertTrue(bann.finden(spieler, ServerScope.global()).isEmpty());
    }

    @Test void heraufstufenErwecktKeinenAbgelaufenenVerstoss() {
        long erstellt = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(40);
        File ordner = new File(daten, "verstoesse");
        assertTrue(ordner.mkdir());
        yaml.speichern(Map.of("verstoesse", List.of(Map.of("nummer", 1, "spieler-name", "Probe",
                "grund", "Alt", "ausfuehrer", "Team", "erstellt-am", erstellt, "stufe", "low"))),
                new File(ordner, spieler + ".yml"));
        verstossRepo.laden();
        var alterStand = verstossRepo.finden(spieler).getFirst();
        assertFalse(alterStand.istAktiv(System.currentTimeMillis(), VerstossStufe.LOW.standardDauerMillis()));
        assertFalse(verstoss.bearbeiten(spieler, "Probe", 1, "Alt", VerstossStufe.HIGH, "Team"));
        assertTrue(verstoss.findeVerstoesse(spieler).isEmpty());
        assertFalse(verstoss.istAutoBannAktiv(spieler));
    }

    @Test void konkurrierenderPardonLaesstDenErsatzbannBestehen() throws Exception {
        PlayerCache cache = new PlayerCache(daten, yaml, io, mock(OfflineVerzeichnis.class));
        cache.aktualisieren(new CachedPlayer(spieler, "Probe", "unbekannt", System.currentTimeMillis()));
        assertTrue(bann.permabann(spieler, "Probe", "Erster Bann", "Team", scope, "unbekannt"));
        verstossRepo.hinzufuegen(spieler, "Probe", "Alt", "Team", VerstossStufe.HIGH);
        BanService pausiert = spy(bann);
        CountDownLatch vorEntbannen = new CountDownLatch(1);
        CountDownLatch weiter = new CountDownLatch(1);
        doAnswer(aufruf -> {
            Object ergebnis = aufruf.callRealMethod();
            vorEntbannen.countDown();
            assertTrue(weiter.await(5, TimeUnit.SECONDS));
            return ergebnis;
        }).when(pausiert).finden(spieler, scope);
        PardonCommand pardon = new PardonCommand(nachricht, config, schutz, cache, pausiert, planer, online);
        pardon.setVerstossService(verstoss);
        BefehlsSender team = mock(BefehlsSender.class);
        when(team.name()).thenReturn("Team-A");
        when(team.hatRecht(anyString())).thenReturn(true);

        try (var pool = Executors.newSingleThreadExecutor()) {
            var erster = pool.submit(() -> pardon.ausfuehren(team, new String[]{"Probe", "--unbekannt"}));
            try {
                if (erster.isDone()) { erster.get(); }
                assertTrue(vorEntbannen.await(5, TimeUnit.SECONDS));
                assertTrue(bann.entbannen(spieler, "Probe", "Team-B", scope, "unbekannt", false));
                verstoss.autoBannErneutPruefen(spieler, "Probe", "Team-B");
                assertTrue(verstoss.istAutoBannAktiv(spieler));
            } finally {
                weiter.countDown();
            }
            erster.get(5, TimeUnit.SECONDS);
        }
        assertTrue(verstoss.istAutoBannAktiv(spieler));
        assertTrue(ereignisse.stream().noneMatch(e -> e.eintrag().ausfuehrer().equals("Team-A")));
        verify(nachricht, never()).senden(eq(team), eq(MessageKeys.PARDON_AUTO_HINWEIS), anyMap());
    }

    @Test void nachgeholteWarnEskalationBehaeltUrspruenglichenAutorUndSilentStatus() {
        when(config.warnEskalationAktiv()).thenReturn(true);
        when(config.warnEskalationsStufeFuer(3)).thenReturn(Optional.of(VerstossStufe.LOW));
        warn.hinzufuegen(spieler, "Probe", "Erster", "Team-A");
        warn.hinzufuegen(spieler, "Probe", "Zweiter", "Team-A");
        when(schutz.istGeschuetzt(spieler, ProtectionService.IgnoreTyp.VERSTOSS)).thenReturn(true);
        warn.hinzufuegen(spieler, "Probe", "Eigentlicher Auslöser", "Team-A", true);
        assertTrue(verstossRepo.finden(spieler).isEmpty());
        when(schutz.istGeschuetzt(spieler, ProtectionService.IgnoreTyp.VERSTOSS)).thenReturn(false);
        warn.hinzufuegen(spieler, "Probe", "Späterer Grund", "Team-B", false);
        var nachgeholt = ereignisse.stream().filter(e -> e.eintrag().typ() == HistoryType.VERSTOSS_ADD).findFirst().orElseThrow();
        assertTrue(nachgeholt.silent());
        assertEquals("Team-A", nachgeholt.eintrag().ausfuehrer());
        assertTrue(nachgeholt.eintrag().grund().contains("Eigentlicher Auslöser"));
        verify(broadcast).senden(eq(MessageKeys.BROADCAST_VERSTOSS_ADD),
                argThat(werte -> "Eigentlicher Auslöser".equals(werte.get("warn-grund"))), eq(true));
    }

    @Test void direkterPardonBehandeltAutoBannAblaufGenauEinmal() {
        verstossRepo.hinzufuegen(spieler, "Probe", "Bestand", "Team", VerstossStufe.HIGH);
        long jetzt = System.currentTimeMillis();
        assertTrue(bannRepo.bannenWennFrei(new BanRecord(spieler, "Probe", "Auto", "Team", jetzt - 2000, jetzt - 1000, true)));
        assertFalse(bann.entbannen(spieler, "Probe", "Team", scope, "unbekannt", false));
        assertTrue(bannRepo.finden(spieler, scope).isEmpty());
        assertEquals(0, verstoss.punkte(spieler));
        assertEquals(1, ereignisse.stream().filter(e -> e.eintrag().typ() == HistoryType.AUTO_BANN_EXPIRED).count());
    }

    @Test void faelligerResetVorEditUndNeubewertung() {
        verstossRepo.hinzufuegen(spieler, "Probe", "Bestand", "Team", VerstossStufe.HIGH);
        long jetzt = System.currentTimeMillis();
        assertTrue(bannRepo.bannenWennFrei(new BanRecord(spieler, "Probe", "Auto", "Team", jetzt - 2000, jetzt, true)));
        assertFalse(verstoss.bearbeiten(spieler, "Probe", 1, "Neuer Grund", "Team"));
        assertEquals(0, verstoss.autoBannErneutPruefenFuerAlle("System"));
        verstoss.hinzufuegen(spieler, "Probe", "Neu", "Team", VerstossStufe.LOW);
        verstoss.autoBannErneutPruefen(spieler, "Probe", "System");
        assertEquals(1, verstoss.punkte(spieler));
        assertEquals(1, ereignisse.stream().filter(e -> e.eintrag().typ() == HistoryType.RESET).count());
        var neu = new BanRepository(daten, yaml, io);
        neu.laden();
        assertTrue(neu.alleFuer(spieler).isEmpty());
    }

    @Test void undoTrifftDenGespeichertenAutomatischenBannMitDemScopeDesVerlaufs() {
        var cache = new PlayerCache(daten, yaml, io, mock(OfflineVerzeichnis.class));
        cache.aktualisieren(new CachedPlayer(spieler, "Probe", "unbekannt", System.currentTimeMillis()));
        verstoss.hinzufuegen(spieler, "Probe", "Test", "Team", VerstossStufe.HIGH);
        assertTrue(verstoss.istAutoBannAktiv(spieler));
        var pardon = new PardonCommand(nachricht, config, schutz, cache, bann, planer, online);
        pardon.setVerstossService(verstoss);
        var undo = new PunishUndoCommand(nachricht, config, schutz, cache, online,
                history, warn, Map.of("pardon", pardon));
        var mod = mock(BefehlsSender.class);
        when(mod.name()).thenReturn("Team");
        when(mod.hatRecht(anyString())).thenReturn(true);
        undo.ausfuehren(mod, new String[]{"Probe"});
        assertTrue(bannRepo.alleFuer(spieler).isEmpty());
        assertEquals(HistoryType.PARDON, ereignisse.getLast().eintrag().typ());
        assertEquals(ServerScope.global(), ereignisse.getLast().eintrag().scopeAlsObjekt());
        assertEquals(3, verstoss.punkte(spieler));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void punkteabbauErkenntNeueUndHistorischeAutoBanns(boolean alt) {
        var geltung = alt ? ServerScope.unbekannt() : ServerScope.global();
        var lokal = ServerScope.server("lobby");
        assertTrue(bann.permabann(spieler, "Probe", "Grund", "Team", lokal, "lobby"));
        verstossRepo.hinzufuegen(spieler, "Probe", "Bestand", "Team", VerstossStufe.HIGH);
        long jetzt = System.currentTimeMillis();
        assertTrue(bannRepo.bannenWennFrei(
                new BanRecord(spieler, "Probe", "Auto", "Team", jetzt, jetzt + 60000L, true, geltung)));
        assertTrue(verstoss.istAutoBannAktiv(spieler));
        assertTrue(verstoss.entfernen(spieler, "Probe", 1, "Team"));
        assertTrue(bann.finden(spieler, geltung).isEmpty());
        assertTrue(bann.finden(spieler, lokal).isPresent());
        assertFalse(verstoss.istAutoBannAktiv(spieler));
    }

    @Test void lokalerBannBleibtBeiNetzweiterSchwelleErhalten() {
        var lobby = ServerScope.server("lobby");
        assertTrue(bann.permabann(spieler, "Probe", "Grund", "Team", lobby, "lobby"));
        var vorher = bann.finden(spieler, lobby);
        verstoss.hinzufuegen(spieler, "Probe", "Test", "Team", VerstossStufe.HIGH);
        assertTrue(bann.findeWirksam(spieler, "survival").orElseThrow().autoBann());
        assertTrue(bann.finden(spieler, ServerScope.global()).orElseThrow().autoBann());
        assertEquals(vorher, bann.finden(spieler, lobby));
    }

    @Test void stillerPardonMitStillerNeubewertung() {
        PlayerCache cache = new PlayerCache(daten, yaml, io, mock(OfflineVerzeichnis.class));
        cache.aktualisieren(new CachedPlayer(spieler, "Probe", "unbekannt", System.currentTimeMillis()));
        assertTrue(bann.permabann(spieler, "Probe", "Grund", "Team", ServerScope.global(), "lobby"));
        verstoss.hinzufuegen(spieler, "Probe", "Test", "Team", VerstossStufe.HIGH);
        var befehl = new PardonCommand(nachricht, config, schutz, cache, bann, planer, online);
        befehl.setVerstossService(verstoss);
        var mod = mock(BefehlsSender.class);
        when(mod.name()).thenReturn("Team");
        when(mod.hatRecht(anyString())).thenReturn(true);
        ereignisse.clear();
        befehl.ausfuehren(mod, new String[]{"Probe", "--global", "-s"});
        assertEquals(List.of(HistoryType.PARDON, HistoryType.AUTO_BANN),
                ereignisse.stream().map(e -> e.eintrag().typ()).toList());
        assertTrue(ereignisse.stream().allMatch(HistoryEreignis::silent));
    }

    @Test void zweiBlockierteSchwellenUeberstehenNeustartUndWerdenEinmalNachgeholt() {
        when(config.warnEskalationAktiv()).thenReturn(true);
        when(config.warnEskalationsStufeFuer(3)).thenReturn(Optional.of(VerstossStufe.LOW));
        when(config.warnEskalationsStufeFuer(5)).thenReturn(Optional.of(VerstossStufe.MEDIUM));
        when(schutz.istGeschuetzt(spieler, ProtectionService.IgnoreTyp.VERSTOSS)).thenReturn(true);
        for (int i = 1; i <= 5; i++) {
            warn.hinzufuegen(spieler, "Probe", "Grund:" + i, "Team-" + i, i == 3);
        }
        assertEquals(0, verstoss.punkte(spieler));
        when(schutz.istGeschuetzt(spieler, ProtectionService.IgnoreTyp.VERSTOSS)).thenReturn(false);
        for (int i = 6; i <= 7; i++) {
            var neu = new WarnRepository(daten, yaml, io);
            neu.laden();
            var dienst = new WarnService(neu, broadcast);
            dienst.mitEskalation(config, verstoss);
            dienst.hinzufuegen(spieler, "Probe", "Weiter", "Team-" + i);
            assertEquals(3, verstoss.punkte(spieler));
        }
        assertEquals(List.of("Team-3", "Team-5"), verstossRepo.finden(spieler).stream()
                .map(de.lightrixx.punish.model.VerstossRecord::ausfuehrer).toList());
        verify(broadcast).senden(eq(MessageKeys.BROADCAST_VERSTOSS_ADD),
                argThat(m -> "Grund:3".equals(m.get("warn-grund"))), eq(true));
        verify(broadcast).senden(eq(MessageKeys.BROADCAST_VERSTOSS_ADD),
                argThat(m -> "Grund:5".equals(m.get("warn-grund"))), eq(false));
    }

    @Test void ersatzmeldungEnthaeltPunktestandUndGrenze() {
        when(config.warnEskalationAktiv()).thenReturn(true);
        when(config.warnEskalationsStufeFuer(1)).thenReturn(Optional.of(VerstossStufe.LOW));
        warn.hinzufuegen(spieler, "Probe", "Spam", "Team");
        verify(broadcast).senden(eq(MessageKeys.BROADCAST_VERSTOSS_ADD), argThat(m ->
                "1".equals(m.get("punkte")) && "3".equals(m.get("max"))), eq(false));
    }
}
