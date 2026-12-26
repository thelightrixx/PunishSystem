package de.lightrixx.punish.velocity;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ReloadTeilfehlerRegressionTest {

    @Test
    void fehlerImRepoWirdGesammeltUndBrichtDenReloadNichtAb() {
        List<String> teilfehler = new ArrayList<>();
        VelocityReloadBefehl.ladeRepo(teilfehler, "Erster", () -> {
        });
        VelocityReloadBefehl.ladeRepo(teilfehler, "Kaputt", () -> {
            throw new IllegalStateException("Testfehler");
        });
        VelocityReloadBefehl.ladeRepo(teilfehler, "Letzter", () -> {
        });
        assertEquals(List.of("Kaputt"), teilfehler);
    }
    @Test
    void reloadLaedtAuchFreezesVorDemBridgeSync() {
        var planer = org.mockito.Mockito.mock(de.lightrixx.punish.core.AuftragsPlaner.class);
        org.mockito.Mockito.doAnswer(inv -> {
            inv.getArgument(0, Runnable.class).run();
            return null;
        }).when(planer).aufgabeAsync(org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doAnswer(inv -> {
            inv.getArgument(0, Runnable.class).run();
            return null;
        }).when(planer).aufgabe(org.mockito.ArgumentMatchers.any());
        var freezes = org.mockito.Mockito.mock(de.lightrixx.punish.storage.FreezeRepository.class);
        var kanal = org.mockito.Mockito.mock(BrueckenKanal.class);
        var cache = org.mockito.Mockito.mock(de.lightrixx.punish.storage.PlayerCache.class);
        var config = org.mockito.Mockito.mock(VelocityKonfiguration.class);
        org.mockito.Mockito.when(config.ipAufbewahrungTage()).thenReturn(180);
        var meldungen = org.mockito.Mockito.mock(de.lightrixx.punish.service.MessageService.class);
        var mutes = org.mockito.Mockito.mock(de.lightrixx.punish.storage.MuteRepository.class);
        org.mockito.Mockito.doThrow(new IllegalStateException("Fehler beim Aufräumen"))
                .when(mutes).entferneAbgelaufene(org.mockito.ArgumentMatchers.anyLong());
        org.mockito.Mockito.when(kanal.textNeuLadenAnAlle()).thenReturn(true);
        var reload = new VelocityReloadBefehl(
                meldungen,
                config,
                org.mockito.Mockito.mock(de.lightrixx.punish.service.ProtectionService.class),
                cache, planer,
                org.mockito.Mockito.mock(de.lightrixx.punish.storage.BanRepository.class),
                org.mockito.Mockito.mock(de.lightrixx.punish.storage.IpBanRepository.class),
                mutes,
                org.mockito.Mockito.mock(de.lightrixx.punish.storage.TimeoutRepository.class),
                org.mockito.Mockito.mock(de.lightrixx.punish.storage.VerstossRepository.class),
                null, null, null,
                org.mockito.Mockito.mock(de.lightrixx.punish.storage.HistoryRepository.class),
                org.mockito.Mockito.mock(de.lightrixx.punish.service.AutoBannService.class),
                null, null, null);
        reload.setFreezeRepository(freezes);
        reload.setBrueckenKanal(kanal);

        var sender = org.mockito.Mockito.mock(de.lightrixx.punish.core.BefehlsSender.class);
        reload.ausfuehren(sender, new String[0]);

        var reihenfolge = org.mockito.Mockito.inOrder(freezes, cache, kanal);
        reihenfolge.verify(cache).setAllowNeverSeen(false);
        reihenfolge.verify(freezes).laden();
        reihenfolge.verify(cache).setIpRetentionTage(180);
        reihenfolge.verify(cache).laden();
        reihenfolge.verify(kanal).mutePushAnAlle();
        org.mockito.Mockito.verify(meldungen).senden(sender,
                de.lightrixx.punish.core.MessageKeys.RELOAD_TEILWEISE,
                java.util.Map.of("detail", "Mute-Cleanup"));
    }
}
