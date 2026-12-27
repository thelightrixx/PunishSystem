package de.lightrixx.punish.bridge;

import de.lightrixx.punish.net.Protokoll;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BridgeBefehlVorschlagTest {

    private static CommandSender senderMitRecht(String recht) {
        CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission(anyString())).thenAnswer(aufruf ->
                recht.equals(aufruf.getArgument(0)));
        return sender;
    }

    @Test
    void editVerwendetTypUndPositionBeiAliasenUndFeldnamen() {
        var sender = senderMitRecht("punish.edit");
        var edit = new BridgeBefehlWeiterleitung(mock(KanalClient.class), "punish-edit", "punish.edit", true);
        assertEquals(List.of(), edit.vorschlaege(sender, new String[]{"ban", "Alex", "level="}));
        assertEquals(List.of("--unbekannt"), edit.vorschlaege(sender, new String[]{"ban", "Alex", "--unb"}));
        assertEquals(List.of(), edit.vorschlaege(sender, new String[]{"notiz", "Alex", ""}));
        assertEquals(List.of("text="), edit.vorschlaege(sender, new String[]{"notiz", "Alex", "1", "te"}));
        assertEquals(List.of(), edit.vorschlaege(sender, new String[]{"warn", "Alex", "1", "--"}));
        org.junit.jupiter.api.Assertions.assertTrue(edit.vorschlaege(sender,
                new String[]{"violation", "Alex", "1", "stufe="}).contains("stufe=medium"));
    }

    @Test
    void unfreezeZeigtNurAktiveTrefferUndDenUnbekanntenScope() {
        var sender = senderMitRecht("punish.unfreeze");
        var befehl = new BridgeBefehlWeiterleitung(mock(KanalClient.class), "unfreeze", "punish.unfreeze", false);
        var cache = new FreezeCache();
        cache.setze(new Protokoll.FreezeEintrag(UUID.randomUUID(), "Alex", "", "", 1, Long.MAX_VALUE, "global"));
        cache.setze(new Protokoll.FreezeEintrag(UUID.randomUUID(), "Ada", "", "", 1, 2, "global"));
        befehl.mitFreezeCache(cache);
        assertEquals(List.of("Alex"), befehl.vorschlaege(sender, new String[]{"A"}));
        assertEquals(List.of("--unbekannt"), befehl.vorschlaege(sender, new String[]{"Alex", "--unb"}));
    }

    @Test
    void offlineTrefferDuplizierenKeineGeschuetztenUndLesenNamenNurEinmal() {
        var sender = senderMitRecht("punish.mute");
        var mute = new BridgeBefehlWeiterleitung(mock(KanalClient.class), "mute", "punish.mute", true);
        var team = mock(org.bukkit.entity.Player.class);
        when(team.getName()).thenReturn("TeamName");
        when(team.hasPermission("punish.ignore.mute")).thenReturn(true);
        var offline = mock(org.bukkit.OfflinePlayer.class);
        when(offline.getName()).thenReturn("TeaTime");
        try (var bukkit = org.mockito.Mockito.mockStatic(org.bukkit.Bukkit.class)) {
            bukkit.when(org.bukkit.Bukkit::getOnlinePlayers).thenReturn(List.of(team));
            bukkit.when(org.bukkit.Bukkit::getOfflinePlayers)
                    .thenReturn(new org.bukkit.OfflinePlayer[]{team, offline});
            for (int i = 0; i < 10; i++) {
                assertEquals(List.of("TeaTime"), mute.vorschlaege(sender, new String[]{"tea"}));
            }
            org.mockito.Mockito.verify(offline).getName();
            bukkit.verify(org.bukkit.Bukkit::getOfflinePlayers);
        }
    }

    @Test
    void fehlerBeiSchutzpruefungBlendetSpielerAus() {
        var sender = senderMitRecht("punish.mute");
        var mute = new BridgeBefehlWeiterleitung(mock(KanalClient.class), "mute", "punish.mute", true);
        var ziel = mock(org.bukkit.entity.Player.class);
        when(ziel.getName()).thenReturn("TeamName");
        when(ziel.hasPermission(anyString())).thenThrow(new IllegalStateException());
        try (var bukkit = org.mockito.Mockito.mockStatic(org.bukkit.Bukkit.class)) {
            bukkit.when(org.bukkit.Bukkit::getOnlinePlayers).thenReturn(List.of(ziel));
            assertEquals(List.of(), mute.vorschlaege(sender, new String[]{"Te"}));
        }
    }

    @Test
    void warteAufBestaetigungNurBeiAktiverPflicht() {
        var config = mock(BridgeKonfiguration.class);
        when(config.grundListe("mute")).thenReturn(List.of("Spam"));
        var mute = new BridgeBefehlWeiterleitung(mock(KanalClient.class), "mute-all",
                "punish.muteall", true, config);
        var sender = senderMitRecht("punish.muteall");
        assertEquals(List.of("Spam"), mute.vorschlaege(sender, new String[]{"7d", "Sp"}));
        assertEquals(List.of(), mute.vorschlaege(sender, new String[]{"7d", "co"}));
        when(config.bestaetigungMuteAll()).thenReturn(true);
        assertEquals(List.of("confirm"), mute.vorschlaege(sender, new String[]{"7d", "co"}));
        assertEquals(List.of("Spam"), mute.vorschlaege(sender, new String[]{"7d", "confirm", "Sp"}));
        when(config.dauerListe("mute-ip")).thenReturn(List.of("7d"));
        var ip = new BridgeBefehlWeiterleitung(mock(KanalClient.class), "mute-ip", "", true, config);
        assertEquals(List.of("7d"), ip.vorschlaege(sender, new String[]{"Alex", "confirm", "7"}));
    }

    @Test
    void nurAufrufbareVorlagenUndErlaubteUnterbefehle() {
        var config = mock(BridgeKonfiguration.class);
        when(config.vorlagen()).thenReturn(List.of(
                new de.lightrixx.punish.core.Konfiguration.Vorlage("mute", "Spam", "1h"),
                new de.lightrixx.punish.core.Konfiguration.Vorlage("ban", "Spoof", "2h"),
                new de.lightrixx.punish.core.Konfiguration.Vorlage("mute", "Spuk", "falsch"),
                new de.lightrixx.punish.core.Konfiguration.Vorlage("mute", "Spam im Chat", "2d")));
        var kanal = mock(KanalClient.class);
        var vorlagen = new BridgeBefehlWeiterleitung(kanal, "punish", "", true, config);
        assertEquals(List.of("Spam"), vorlagen.vorschlaege(senderMitRecht("punish.mute"),
                new String[]{"Alex", "Sp"}));
        var sync = new BridgeBefehlWeiterleitung(kanal, "chatfilter", "punish.chatfilter", false, config);
        var spieler = mock(org.bukkit.entity.Player.class);
        when(spieler.hasPermission("punish.chatfilter.sync")).thenReturn(true);
        when(spieler.getUniqueId()).thenReturn(UUID.randomUUID());
        assertEquals(List.of("sync"), sync.vorschlaege(spieler, new String[]{""}));
        sync.fuehreAus(spieler, new String[]{"off"});
        sync.fuehreAus(spieler, new String[]{"sync", "off"});
        org.mockito.Mockito.verifyNoInteractions(kanal);
        sync.fuehreAus(spieler, new String[]{"sync"});
        org.mockito.Mockito.verify(kanal).sendeBefehl(spieler.getUniqueId(), "chatfilter sync");
    }

    @Test
    void backendKonsoleErhaeltDirektEinenHinweis() {
        var kanal = mock(KanalClient.class);
        var konsole = senderMitRecht("punish.mute");
        new BridgeBefehlWeiterleitung(kanal, "mute", "punish.mute", true, null)
                .fuehreAus(konsole, new String[]{"Alex", "2h"});
        new ReportWeiterleitung(kanal, "report").fuehreAus(konsole, new String[]{"Alex", "Test"});
        org.mockito.Mockito.verifyNoInteractions(kanal);
        org.mockito.Mockito.verify(konsole, org.mockito.Mockito.times(2)).sendMessage(
                org.mockito.ArgumentMatchers.any(net.kyori.adventure.text.Component.class));
    }

    @Test
    void zuLangerBefehlWirdLokalMitHinweisAbgewiesen() {
        var kanal = mock(KanalClient.class);
        var spieler = mock(org.bukkit.entity.Player.class);
        when(spieler.hasPermission("punish.mute")).thenReturn(true);
        new BridgeBefehlWeiterleitung(kanal, "mute", "punish.mute", true)
                .fuehreAus(spieler, new String[]{"Alex", "2h", "a".repeat(500)});
        org.mockito.Mockito.verifyNoInteractions(kanal);
        org.mockito.Mockito.verify(spieler).sendMessage(
                org.mockito.ArgumentMatchers.any(net.kyori.adventure.text.Component.class));
    }

    @Test
    void pardonFindetAktivenNamenHinterDemLimit() {
        long jetzt = System.currentTimeMillis();
        List<Protokoll.BanEintrag> eintraege = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            eintraege.add(new Protokoll.BanEintrag(UUID.randomUUID(), "Andere" + i, "Grund",
                    "Mod", jetzt, Long.MAX_VALUE, "global"));
        }
        eintraege.add(new Protokoll.BanEintrag(UUID.randomUUID(), "Ziel", "Grund",
                "Mod", jetzt, Long.MAX_VALUE, "global"));
        BanCache banns = mock(BanCache.class);
        when(banns.alle()).thenReturn(eintraege);

        var weiter = new BridgeBefehlWeiterleitung(mock(KanalClient.class), "pardon",
                "punish.pardon", false, null);
        weiter.mitStrafCaches(banns, null, null, null);

        assertEquals(List.of("Ziel"), weiter.vorschlaege(senderMitRecht("punish.pardon"),
                new String[]{"Zi"}));
    }

    @Test
    void unmuteIpFindetAktiveIpHinterDemLimit() {
        long jetzt = System.currentTimeMillis();
        List<Protokoll.IpMuteEintrag> eintraege = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            eintraege.add(new Protokoll.IpMuteEintrag("10.0.0." + i, "Grund", "Mod",
                    jetzt, Long.MAX_VALUE, "global"));
        }
        eintraege.add(new Protokoll.IpMuteEintrag("192.168.1.77", "Grund", "Mod",
                jetzt, Long.MAX_VALUE, "global"));
        IpMuteCache ips = mock(IpMuteCache.class);
        when(ips.alle()).thenReturn(eintraege);

        var weiter = new BridgeBefehlWeiterleitung(mock(KanalClient.class), "unmute-ip",
                "punish.unmuteip", false, null);
        weiter.mitStrafCaches(null, null, null, ips);

        assertEquals(List.of("192.168.1.77"), weiter.vorschlaege(
                senderMitRecht("punish.unmuteip"), new String[]{"192."}));
    }
}
