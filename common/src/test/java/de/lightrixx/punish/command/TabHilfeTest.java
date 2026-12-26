package de.lightrixx.punish.command;

import de.lightrixx.punish.core.AuftragsPlaner;
import de.lightrixx.punish.core.BefehlsSender;
import de.lightrixx.punish.core.Konfiguration;
import de.lightrixx.punish.core.OnlineSpieler;
import de.lightrixx.punish.service.BanService;
import de.lightrixx.punish.service.MessageService;
import de.lightrixx.punish.service.ProtectionService;
import de.lightrixx.punish.storage.PlayerCache;
import de.lightrixx.punish.util.TabHinweis;
import de.lightrixx.punish.util.TimeParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class TabHilfeTest {
    @Test
    void ipBestaetigungBindetAdresseKontenGrundUndAbsender() {
        var verzeichnis = mock(de.lightrixx.punish.core.SpielerVerzeichnis.class);
        var config = mock(Konfiguration.class);
        when(config.ipGeteiltBestaetigungAb()).thenReturn(1);
        when(config.ipGeteiltBlockAb()).thenReturn(5);
        var sender = mock(BefehlsSender.class);
        when(sender.abstandsSchluessel()).thenReturn("mod");
        when(sender.hatRecht(anyString())).thenReturn(true);
        when(sender.name()).thenReturn("Team");
        var kick = mock(de.lightrixx.punish.service.KickService.class);
        var befehl = new KickIpCommand(mock(MessageService.class), config,
                mock(ProtectionService.class), mock(PlayerCache.class), kick, verzeichnis);
        UUID id = UUID.randomUUID();
        when(verzeichnis.onlineSpieler()).thenReturn(List.of(
                new OnlineSpieler(id, "Alex", "192.0.2.7", false)));
        String[] vorschau = {"Alex", "Text"};
        String[] bestaetigung = {"Alex", "confirm", "Text"};
        befehl.ausfuehren(sender, vorschau);
        when(verzeichnis.onlineSpieler()).thenReturn(List.of(
                new OnlineSpieler(id, "Alex", "192.0.2.8", false)));
        befehl.ausfuehren(sender, bestaetigung);
        verifyNoInteractions(kick);
        befehl.ausfuehren(sender, vorschau);
        when(verzeichnis.onlineSpieler()).thenReturn(List.of(
                new OnlineSpieler(UUID.randomUUID(), "Alex", "192.0.2.8", false)));
        befehl.ausfuehren(sender, bestaetigung);
        befehl.ausfuehren(sender, vorschau);
        befehl.ausfuehren(sender, new String[]{"Alex", "confirm", "Anders"});
        befehl.ausfuehren(sender, vorschau);
        when(sender.abstandsSchluessel()).thenReturn("anderer");
        befehl.ausfuehren(sender, bestaetigung);
        verifyNoInteractions(kick);
        when(sender.abstandsSchluessel()).thenReturn("mod");
        befehl.ausfuehren(sender, bestaetigung);
        befehl.ausfuehren(sender, bestaetigung);
        verify(kick, times(1)).kickenIp(eq("192.0.2.8"), eq("Text"), any(), any(), eq(false));
    }

    @Test
    void ipTabBeachtetRechtUndPositionDerDauer() {
        var config = mock(Konfiguration.class);
        when(config.dauerListe("ban-ip")).thenReturn(List.of("7d", "perm"));
        when(config.ipGeteiltBestaetigungAb()).thenReturn(2);
        var sender = mock(BefehlsSender.class);
        var befehl = new BanIpCommand(mock(MessageService.class), config, mock(ProtectionService.class),
                mock(PlayerCache.class), mock(de.lightrixx.punish.service.IpBanService.class),
                mock(TimeParser.class), mock(AuftragsPlaner.class),
                mock(de.lightrixx.punish.core.SpielerVerzeichnis.class));
        var erste = befehl.vervollstaendigen(sender, new String[]{"Alex", ""});
        assertFalse(erste.contains("perm"));
        assertTrue(erste.contains("confirm"));
        assertEquals(List.of("7d"), befehl.vervollstaendigen(sender, new String[]{"Alex", "confirm", "7"}));
        assertEquals("/banall 7d confirm erst -s confirm dann --global",
                PunishCommand.massenBestaetigung("banall",
                        new String[]{"7d", "erst", "-s", "confirm", "dann", "--global"}));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void kickIpSchlaegtAdressenNurMitDemSichtrechtVor(boolean darfIpSehen) {
        var verzeichnis = mock(de.lightrixx.punish.core.SpielerVerzeichnis.class);
        when(verzeichnis.onlineSpieler()).thenReturn(List.of(
                new OnlineSpieler(UUID.randomUUID(), "Notch", "192.0.2.7", false)));
        var sender = mock(BefehlsSender.class);
        when(sender.hatRecht(de.lightrixx.punish.core.Permissions.PUNISH_ALTS.node()))
                .thenReturn(darfIpSehen);
        var befehl = new KickIpCommand(mock(MessageService.class), mock(Konfiguration.class),
                mock(ProtectionService.class), mock(PlayerCache.class),
                mock(de.lightrixx.punish.service.KickService.class), verzeichnis);

        List<String> vorschlaege = befehl.vervollstaendigen(sender, new String[]{""});

        assertEquals(darfIpSehen, vorschlaege.contains("192.0.2.7"));
        assertTrue(vorschlaege.contains("Notch"));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"mute", "timeout"})
    void zeitbegrenzteMassenstrafenSchlagenKeinPermanentVor(String art) {
        var config = mock(Konfiguration.class);
        when(config.dauerListe(art)).thenReturn(List.of("1h", "perm", "permanent", "perma"));
        var messages = mock(MessageService.class);
        var schutz = mock(ProtectionService.class);
        var cache = mock(PlayerCache.class);
        var planer = mock(AuftragsPlaner.class);
        var verzeichnis = mock(de.lightrixx.punish.core.SpielerVerzeichnis.class);
        PunishCommand befehl = art.equals("mute")
                ? new MuteAllCommand(messages, config, schutz, cache,
                        mock(de.lightrixx.punish.service.MuteService.class), new TimeParser(), planer, verzeichnis)
                : new TimeoutAllCommand(messages, config, schutz, cache,
                        mock(de.lightrixx.punish.service.TimeoutService.class), new TimeParser(), planer, verzeichnis);

        assertEquals(List.of("1h"), befehl.vervollstaendigen(sender(), new String[]{""}));
    }

    @Test
    void teile_behaeltNachgestelltesLeerzeichen() {
        assertArrayEquals(new String[]{""}, TabHinweis.teile(null));
        assertArrayEquals(new String[]{""}, TabHinweis.teile(""));
        assertArrayEquals(new String[]{"Notch"}, TabHinweis.teile("Notch"));
        assertArrayEquals(new String[]{"Notch", ""}, TabHinweis.teile("Notch "));
        assertArrayEquals(new String[]{"Notch", "7d", ""}, TabHinweis.teile("Notch 7d "));
        assertArrayEquals(new String[]{"Notch", "7d"}, TabHinweis.teile("Notch  7d"));
    }

    @Test
    void praefixFuer_gibtRestBisLeerzeichen() {
        assertEquals("", TabHinweis.praefixFuer(null));
        assertEquals("", TabHinweis.praefixFuer("Notch"));
        assertEquals("Notch ", TabHinweis.praefixFuer("Notch 7"));
        assertEquals("Notch 7d ", TabHinweis.praefixFuer("Notch 7d Che"));
    }

    @Test
    void hatGrundBegonnen_erstAbZweitemGrundToken() {
        assertFalse(TabHinweis.hatGrundBegonnen(new String[]{"Notch", "7d", "Che"}, 2));
        assertTrue(TabHinweis.hatGrundBegonnen(new String[]{"Notch", "7d", "Cheating", ""}, 2));
        assertFalse(TabHinweis.hatGrundBegonnen(new String[]{"confirm", "Che"}, 1));
        assertTrue(TabHinweis.hatGrundBegonnen(new String[]{"confirm", "Cheating", ""}, 1));
    }

    @Test
    void filtere_behaeltReihenfolgeOhneSortierung() {
        List<String> eingabe = List.of("10m", "1h", "7d");
        assertEquals(List.of("10m", "1h", "7d"), TabHinweis.filtere(eingabe, ""));
        assertEquals(List.of("10m", "1h"), TabHinweis.filtere(eingabe, "1"));
        assertTrue(TabHinweis.filtere(eingabe, "x").isEmpty());
    }

    private BefehlsSender sender() {
        BefehlsSender sender = mock(BefehlsSender.class);
        when(sender.hatRecht(anyString())).thenReturn(true);
        when(sender.istSpieler()).thenReturn(false);
        when(sender.name()).thenReturn("Konsole");
        return sender;
    }

    private BanCommand banBefehl() {
        MessageService messages = mock(MessageService.class);
        Konfiguration config = mock(Konfiguration.class, withSettings().defaultAnswer(CALLS_REAL_METHODS));
        when(config.tabGrundListe()).thenReturn(List.of("Cheating", "Spamming"));
        when(config.grundListe("ban")).thenReturn(List.of("Cheating"));
        when(config.tabDauerListe()).thenReturn(List.of("7d"));
        when(config.dauerListe("ban")).thenReturn(List.of("7d"));
        when(config.empfohleneDauer("ban", "Cheating")).thenReturn("30d");
        when(config.bekannteServer()).thenReturn(List.of("lobby"));
        ProtectionService schutz = mock(ProtectionService.class);
        when(schutz.istOnlineGeschuetzt(any())).thenReturn(false);
        PlayerCache cache = mock(PlayerCache.class);
        when(cache.alleNamen()).thenReturn(List.of());
        when(cache.alle()).thenReturn(List.of());
        de.lightrixx.punish.core.SpielerVerzeichnis verzeichnis =
                mock(de.lightrixx.punish.core.SpielerVerzeichnis.class);
        when(verzeichnis.onlineSpieler()).thenReturn(List.of(
                new OnlineSpieler(UUID.randomUUID(), "Notch", "1.2.3.4", false),
                new OnlineSpieler(UUID.randomUUID(), "Herobrine", "5.6.7.8", false)));
        return new BanCommand(messages, config, schutz, cache, mock(BanService.class),
                mock(TimeParser.class), mock(AuftragsPlaner.class), verzeichnis);
    }

    @Test
    void ban_schlaegtSpielerAnErsterStelleVor() {
        List<String> vorschlaege = banBefehl().vervollstaendigen(sender(), new String[]{"No"});
        assertTrue(vorschlaege.contains("Notch"), "Spieler mit Prefix No erwartet");
        assertFalse(vorschlaege.contains("Herobrine"));
    }

    @Test
    void ban_schlaegtGrundAnDritterStelleVor() {
        List<String> vorschlaege = banBefehl().vervollstaendigen(sender(), new String[]{"Notch", "7d", "Che"});
        assertTrue(vorschlaege.contains("Cheating"));
    }

    @Test
    void ban_nachFertigemGrundNurNochFlags() {
        List<String> vorschlaege = banBefehl()
                .vervollstaendigen(sender(), new String[]{"Notch", "7d", "Cheating", ""});
        assertFalse(vorschlaege.contains("Cheating"), "Grund darf nicht erneut vorgeschlagen werden");
        assertTrue(vorschlaege.contains("--global"));
        assertTrue(vorschlaege.contains("-s"));
    }

    @Test
    void ban_tooltipZeigtEmpfohleneDauerUndKategorien() {
        assertEquals("Empf. Dauer: 30d",
                banBefehl().tooltipFuer("Cheating", new String[]{"Notch", "7d", "Che"}));
        assertEquals("Spieler", banBefehl().tooltipFuer("Notch", new String[]{"No"}));
        assertEquals("Dauer", banBefehl().tooltipFuer("7d", new String[]{"Notch", "7"}));
        assertEquals("Gültigkeit: ganzes Netzwerk",
                banBefehl().tooltipFuer("--global", new String[]{"Notch", "7d", "Cheating", ""}));
        assertEquals("Still: keine Broadcasts",
                banBefehl().tooltipFuer("-s", new String[]{"Notch", "7d", "Cheating", ""}));
        assertEquals("Grund",
                banBefehl().tooltipFuer("Spamming", new String[]{"Notch", "7d", "Spa"}));
    }
}
